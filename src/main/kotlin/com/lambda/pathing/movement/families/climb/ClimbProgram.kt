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

package com.lambda.pathing.movement.families.climb

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.alongEdge
import com.lambda.pathing.core.center
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.control.CREEP_TAP_SPEED
import com.lambda.pathing.movement.control.GROUND_COAST_PER_SPEED
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.Vanilla
import kotlin.math.abs

internal class ClimbProgram(private val decision: ClimbDecision, context: ProgramContext) : ControlProgram {
	private val turning = context.constraints.turning
	private val takeoff = context.body.stance.center()
	private val aim = decision.step.center()
	private val overLip = decision.holdForward && !decision.holdWhileClimbing && !decision.climbWithJump

	override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput {
		val yawError = decision.yaw?.let { Rotation.wrap(it - observed.rotation.yaw) }
		val aligned = yawError == null || abs(yawError) <= ALIGNMENT_DEGREES

		val forward = if (observed.onGround) {
			if (!aligned) {
				0.0
			} else if (overLip) {
				val along = alongEdge(takeoff, aim, observed.position.x, observed.position.z)
				val speed = observed.velocity.horizontalLength()
				when {
					along + (speed + CREEP_TAP_SPEED) * GROUND_COAST_PER_SPEED < LIP_ALONG -> 1.0
					speed > CREEP_REST_SPEED -> 0.0
					else -> 1.0
				}
			} else if (decision.holdForward) 1.0 else 0.0
		} else if (decision.holdWhileClimbing) {
			1.0
		} else if (overLip && observed.velocity.horizontalLength() > DRIFT_REST_SPEED) {
			-1.0
		} else {
			0.0
		}

		return MovementSimulationInput(
			forward = forward,
			jump = decision.climbWithJump,
			sneak = decision.sneak && !observed.onGround,
			rotation = decision.yaw?.let { turning.yawTo(observed, it) } ?: turning.turn(observed, observed.rotation),
		)
	}

	private companion object {

		const val CREEP_REST_SPEED = 0.03

		const val LIP_ALONG = 0.5 + Vanilla.PLAYER_HALF_WIDTH.toDouble()

		const val DRIFT_REST_SPEED = 0.02

		const val ALIGNMENT_DEGREES = 25.0
	}
}
