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

package com.lambda.pathing.search.expansion

import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.control.Toggling
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.physics.besideHoney
import com.lambda.pathing.physics.landingRule
import com.lambda.pathing.rollout.RolloutEvaluator
import com.lambda.pathing.rollout.RolloutVerdict
import com.lambda.pathing.rollout.TrajectoryDiagnostic
import com.lambda.pathing.rollout.TrajectoryRollout
import com.lambda.pathing.rollout.TrajectoryRolloutEngine
import com.lambda.pathing.world.climbableAt
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment

internal class GatedRollout(
	val rollout: TrajectoryRollout,
	val stopFrame: Int?,
	val failed: Boolean,
	val diagnostic: TrajectoryDiagnostic?,
)

internal class RolloutGate(
	val profile: PlayerPhysicsProfile,
	private val environment: SnapshotSimulationEnvironment,
	private val config: MotionConstraints,
	private val route: RouteState,
) {
	fun run(
		from: MovementSimulationState,
		points: List<HorizontalPoint>,
		program: ControlProgram,
		frameCount: Int,
		descentAllowance: Double = 0.0,
		world: SnapshotSimulationEnvironment = environment,
	): GatedRollout {
		val evaluator = RolloutEvaluator(
			from, points, route.goalPoint, config,
			descentAllowance = descentAllowance,
			climbing = { world.climbableAt(it) },
			sliding = { world.besideHoney(it) },
			landingRule = { world.landingRule(it) },
			lava = { world.lavaWithin(it) },
		)
		var stopFrame: Int? = null
		var failure: TrajectoryDiagnostic? = null
		var deferred = -1
		val rollout = TrajectoryRolloutEngine.rollout(
			initialState = from,
			profile = profile,
			environment = world,
			program = program,
			frameCount = frameCount,
		) { frame ->
			when (val verdict = evaluator.observe(frame.index, frame.state)) {
				is RolloutVerdict.Stopped -> {
					if ((program as? Toggling)?.defersStop(verdict.frame) == true) {
						deferred = frame.index
						false
					} else {
						stopFrame = verdict.frame; true
					}
				}
				is RolloutVerdict.Failed -> {
					failure = verdict.diagnostic; true
				}
				is RolloutVerdict.Continue -> false
			}
		}
		if (stopFrame == null && failure == null && deferred >= 0 && deferred == rollout.frames.lastIndex) stopFrame = deferred
		val diagnostic = if (stopFrame != null) null else failure ?: evaluator.terminalDiagnostic(rollout)
		return GatedRollout(rollout, stopFrame, failure != null, diagnostic)
	}
}
