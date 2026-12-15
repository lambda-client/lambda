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

package com.lambda.pathing.movement.families.water

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.control.PursuitTracker
import com.lambda.pathing.movement.control.yawTowards
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import kotlin.math.atan2
import kotlin.math.hypot

internal class SwimProgram(private val decision: SwimDecision, context: ProgramContext) : ControlProgram {
	private val turning = context.constraints.turning
	private val pursuit = PursuitTracker(context.nodes)
	private val current = CurrentSteering(context.world, context.profile)

	override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput {
		pursuit.advance(observed)
		if (decision.stroke) return MovementSimulationInput(
			forward = 1.0,
			sprint = true,
			sneak = !observed.swimming,
			rotation = turning.turn(observed, Rotation(decision.yaw?.let { current.heading(it, observed) } ?: observed.rotation.yaw, STROKE_PITCH)),
		)
		val yaw = current.heading(decision.yaw ?: yawTowards(pursuit.target(PursuitTracker.DEFAULT_LOOK_AHEAD_NODES), observed), observed)
		if (observed.swimming) {
			val climbing = decision.movement == MovementId.EXIT_WATER && decision.step.y - observed.position.y > EXIT_CLIMB
			return MovementSimulationInput(
				forward = 1.0,
				sprint = decision.sprint,
				jump = climbing,
				rotation = turning.turn(observed, Rotation(yaw, if (climbing) EXIT_PITCH else swimPitch(observed))),
			)
		}
		return MovementSimulationInput(
			forward = 1.0,
			jump = observed.touchingWater,
			sprint = decision.sprint && !observed.eyeInWater,
			rotation = turning.yawTo(observed, yaw),
		)
	}

	private fun swimPitch(observed: MovementSimulationState): Double {
		if (decision.movement != MovementId.EXIT_WATER) return STROKE_PITCH
		val dx = decision.step.x + 0.5 - observed.position.x
		val dz = decision.step.z + 0.5 - observed.position.z
		val dy = decision.step.y - observed.position.y
		return (-Math.toDegrees(atan2(dy, maxOf(hypot(dx, dz), MIN_HORIZONTAL)))).coerceIn(-MAX_PITCH, MAX_PITCH)
	}

	private companion object {
		const val STROKE_PITCH = -30.0
		const val EXIT_PITCH = -60.0
		const val EXIT_CLIMB = 0.2
		const val MAX_PITCH = 75.0
		const val MIN_HORIZONTAL = 0.35
	}
}
