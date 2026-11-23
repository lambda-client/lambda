/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package com.lambda.pathing.planning

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.search.ExecutionFeedback
import com.lambda.pathing.search.MotionPlanResult
import com.lambda.pathing.search.SearchClock
import com.lambda.pathing.search.SearchConfig
import com.lambda.pathing.search.SearchLoop
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.SearchStats
import com.lambda.pathing.search.SystemSearchClock
import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.plan.LegSource
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.world.snapshot.CellEdit
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment

internal fun walkHorizon(
	route: CoarseRoutePlan,
	planner: CoarsePlanner,
	initial: MovementSimulationState,
	profile: PlayerPhysicsProfile,
	snapshot: SnapshotSimulationEnvironment,
	seedConfig: MotionConstraints,
	execution: ExecutionFeedback = ExecutionFeedback.DETACHED,
	publish: (PublishedPath, Boolean) -> Unit,
	started: Long,
	searchConfig: SearchConfig = SearchConfig.horizon(),
	world: WorldLink? = null,
	clock: SearchClock = SystemSearchClock(),
	cancelled: () -> Boolean = { false },
	finalGoal: Stance = route.goal,
	field: ValueField = planner.valueField(),
	probe: SearchProbe = SearchProbe.NONE,
	onConcluded: ((SearchStats) -> Unit)? = null,
	parallelism: Int = 1,
	legs: LegSource? = null,
	rootEdits: List<CellEdit> = emptyList(),
): PathPlanResult {
	var published = 0
	var lastTape: List<MovementSimulationInput>? = null

	fun stamp(seed: MotionPlanResult.Success, partial: Boolean, sequence: Int): PublishedPath {
		val planMillis = System.currentTimeMillis() - started
		val finalGoal = legs?.finalGoal ?: finalGoal
		return PublishedPath(
			route = seed.sourceRoute,
			plan = seed.plan,
			safeAnchorStance = seed.safeAnchorStance,
			safeAnchorFrame = seed.safeAnchorFrame,
			attempts = seed.attemptCount,
			planMillis = planMillis,
			finalGoal = finalGoal,
			partial = partial || seed.sourceRoute.goal != finalGoal,
			publicationSequence = sequence,
			legTouches = seed.legTouches,
		)
	}

	val result = SearchLoop(
		route, planner.moves.catalog, field, initial, profile, snapshot, seedConfig, searchConfig,
		onPublish = { step, arrives ->
			if (!cancelled()) {
				publish(stamp(step, partial = !arrives, sequence = published + 1), published > 0)
				published++
				lastTape = step.plan.tape.asList()
			}
		},
		execution = execution,
		clock = clock,
		cancelled = cancelled,
		world = world,
		finalGoal = finalGoal,
		probe = probe,
		onConcluded = onConcluded,
		parallelism = parallelism,
		legs = legs,
		rootEdits = rootEdits,
	).run()

	return when (result) {
		MotionPlanResult.Cancelled -> PathPlanResult.Cancelled
		is MotionPlanResult.Success ->
			PathPlanResult.Planned(stamp(result, partial = false, sequence = if (result.plan.tape.asList() == lastTape) published else published + 1))

		else -> PathPlanResult.Failed("the search dead-ended (${describeRefusal(result)})")
	}
}

private fun describeRefusal(result: MotionPlanResult): String = when (result) {
	is MotionPlanResult.NoSafeStop -> buildString {
		append(result.attemptCount).append(" attempts")
		append(", deepest route index ").append(result.exhaustion.deepestRouteIndex)
		result.remainingStart?.let { append(", stalled at ").append(it) }
		result.nearest?.let { nearest ->
			append(
				", nearest miss %.2f blocks after %d frames"
					.format(nearest.finalGoalError, nearest.simulatedFrames),
			)
			nearest.diagnostic?.let { append(" (").append(it).append(")") }
		}
		append("; ").append(result.exhaustion)
	}
	is MotionPlanResult.UnstableReplay -> "unstable replay: ${result.reason}"
	is MotionPlanResult.UnsupportedRoute -> "unsupported movements ${result.movements}"
	else -> result::class.simpleName ?: "unknown"
}

sealed interface PathPlanResult {
	data class Planned(val path: PublishedPath) : PathPlanResult
	data class Failed(val reason: String, val mobs: Boolean = false) : PathPlanResult
	data object Cancelled : PathPlanResult
}
