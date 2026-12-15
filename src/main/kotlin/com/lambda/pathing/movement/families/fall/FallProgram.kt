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

package com.lambda.pathing.movement.families.fall

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.alongEdge
import com.lambda.pathing.core.center
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.control.reachesLip
import com.lambda.pathing.movement.control.rotationToward
import com.lambda.pathing.movement.launch.AirPlan
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState

internal class FallProgram(decision: FallDecision, context: ProgramContext) : ControlProgram {
	private val swimOn = decision.swimOn
	private val solution = decision.solution
	private val origin = context.body.stance.center()
	private val aim = decision.step.center()
	private val turning = context.constraints.turning
	private val airPlan = AirPlan.toward(context.body.stance, decision.step, solution, 0.0)

	private var airborne = false
	private var airborneTicks = 0
	private var heldYaw = Double.NaN

	override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput {
		if (!observed.onGround) airborne = true
		if (airborne && observed.touchingWater) {
			if (heldYaw.isNaN()) heldYaw = observed.rotation.yaw
			return MovementSimulationInput(forward = if (swimOn) 1.0 else 0.0, jump = true, rotation = turning.turn(observed, Rotation(heldYaw, observed.rotation.pitch)))
		}

		val rotation = rotationToward(aim, observed, turning)
		if (airborne && !observed.onGround) {
			airborneTicks++
			val steered = airPlan?.steer(observed, rotation.yaw, airborneTicks)
			val forward = steered?.forward ?: if (airborneTicks <= solution.heldForwardTicks) 1.0 else 0.0
			return MovementSimulationInput(
				forward = forward,
				strafe = steered?.strafe ?: 0.0,
				sprint = solution.sprint && forward > 0.0,
				rotation = rotation,
			)
		}

		val along = alongEdge(origin, aim, observed.position.x, observed.position.z)
		val jump = solution.jumps && !airborne && if (solution.edgeLaunch) along > solution.supportAlong else reachesLip(origin, aim, observed, along, solution.launchOffset)
		return MovementSimulationInput(
			forward = if (airborne) 0.0 else 1.0,
			sprint = solution.sprint && !airborne,
			jump = jump,
			rotation = rotation,
		)
	}
}
