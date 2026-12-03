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

package com.lambda.pathing.movement.control

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState

internal class HeadingFollowerProgram(private val decision: TrajectoryDecision.Heading, context: ProgramContext) : ControlProgram {
	private val turning = context.constraints.turning
	private val launch = context.launch
	private var pivoting = decision.pivot

	override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput {
		val rotation = turning.yawTo(observed, decision.yaw, decision.turnRate)
		if (pivoting && !turning.reached(rotation, Rotation(decision.yaw, rotation.pitch))) return MovementSimulationInput(rotation = rotation)
		pivoting = false
		val held = if (observed.onGround) decision.keys else decision.airborneKeys
		return MovementSimulationInput(
			forward = held.forward,
			strafe = held.strafe,
			sprint = decision.sprint,
			jump = launch?.press(observed) == true,
			rotation = rotation,
		)
	}
}
