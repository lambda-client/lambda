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

package com.lambda.pathing.search.refine

import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.InputTape
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.MovementCatalog
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.rollout.TrajectoryRolloutEngine
import com.lambda.pathing.search.AttemptAccumulator
import com.lambda.pathing.search.SearchConfig
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.expansion.ActionSet
import com.lambda.pathing.search.expansion.AnchorRollout
import com.lambda.pathing.search.expansion.Outcome
import com.lambda.pathing.search.expansion.RolloutGate
import com.lambda.pathing.search.expansion.RoutePoints
import com.lambda.pathing.search.expansion.RouteState
import com.lambda.pathing.search.expansion.Widening
import com.lambda.pathing.search.expansion.collisionEvents
import com.lambda.pathing.search.expansion.heldStanceOf
import com.lambda.pathing.search.expansion.inputSwitches
import com.lambda.pathing.search.plan.PlanLeg
import com.lambda.pathing.search.publication.Finisher
import com.lambda.pathing.search.tree.ExpansionBudget
import com.lambda.pathing.search.tree.Solution
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment

internal class GraftContext(
	val step: (ValueAnchor, TrajectoryDecision, List<Stance>?) -> Outcome,
	val replay: (ValueAnchor, List<MovementSimulationInput>) -> ValueAnchor?,
	val alternative: (ValueAnchor) -> TrajectoryDecision?,
	val finish: ((ValueAnchor) -> Solution?)?,
)

internal class GraftContexts(
	private val legs: List<PlanLeg>,
	private val catalog: MovementCatalog,
	private val config: MotionConstraints,
	private val searchConfig: SearchConfig,
	private val environment: SnapshotSimulationEnvironment,
	private val profile: PlayerPhysicsProfile,
	private val attempts: AttemptAccumulator,
	private val probe: SearchProbe,
	private val routePoints: RoutePoints,
	private val budget: ExpansionBudget,
) {
	private val contexts = HashMap<Int, GraftContext>()

	fun of(leg: Int): GraftContext = contexts.getOrPut(leg) {
		val plan = legs[leg]
		val legRoute = RouteState(plan.route, environment)
		val legRollouts = AnchorRollout(catalog, plan.field, config, environment, profile, legRoute, attempts, probe, routePoints, visits = null) { config.touchArrival || leg < legs.lastIndex }
		val legActions = ActionSet(catalog, plan.field, config, searchConfig.exploration) { leg == legs.lastIndex }
		val legFinisher = if (leg == legs.lastIndex) Finisher(plan.field, environment, config, RolloutGate(profile, environment, config, legRoute), attempts, legRoute, routePoints) else null
		GraftContext(
			step = { anchor, decision, chain ->
				budget.spend()
				legRollouts.transition(anchor, decision, chain)
			},
			replay = { anchor, inputs -> replayInputs(anchor, inputs, plan.field) },
			alternative = { anchor -> legActions.next(anchor, searchConfig.maxTemperature, Widening.NONE, epoch = 0) },
			finish = legFinisher?.let { finish -> { anchor: ValueAnchor -> finish.finishFrom(anchor) } },
		)
	}

	private fun replayInputs(anchor: ValueAnchor, inputs: List<MovementSimulationInput>, legField: ValueField): ValueAnchor? {
		if (inputs.isEmpty()) return anchor
		val rollout = TrajectoryRolloutEngine.rollout(
			initialState = anchor.state,
			profile = profile,
			environment = anchor.worldOver(environment),
			program = InputTape(inputs),
			frameCount = inputs.size,
		)
		if (!rollout.completed || rollout.frames.size != inputs.size) return null
		val state = rollout.frames.last().state
		return ValueAnchor(
			state = state,
			stance = heldStanceOf(legField.view, state),
			elapsed = anchor.elapsed + inputs.size,
			collisionEvents = anchor.collisionEvents + collisionEvents(anchor.state, rollout.frames),
			inputSwitches = anchor.inputSwitches + inputSwitches(anchor.inputs.lastOrNull(), rollout.frames),
			parent = anchor,
			inputs = inputs,
			edits = rollout.editsBefore(inputs.size).takeIf { it.isNotEmpty() }?.let { anchor.edits + it } ?: anchor.edits,
			foodCost = anchor.foodAfter(rollout.frames),
		)
	}
}
