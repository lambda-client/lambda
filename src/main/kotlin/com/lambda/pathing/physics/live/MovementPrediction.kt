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

package com.lambda.pathing.physics.live

import com.lambda.context.SafeContext
import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.MovementSimulator
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.util.player.MovementUtils.forward
import com.lambda.util.player.MovementUtils.jumping
import com.lambda.util.player.MovementUtils.movePitch
import com.lambda.util.player.MovementUtils.moveYaw
import com.lambda.util.player.MovementUtils.sneaking
import com.lambda.util.player.MovementUtils.strafe

fun SafeContext.predictPlayerUntil(ticks: Int, until: (MovementSimulationState) -> Boolean): MovementSimulationState {
	val simulator = MovementSimulator(
		profile = PlayerPhysicsProfile.capture(player),
		environment = LiveSimulationEnvironment(player.entityWorld, player),
		initialState = MovementSimulationState.from(player),
	)
	val input = MovementSimulationInput(
		forward = player.input.forward.toDouble(),
		strafe = player.input.strafe.toDouble(),
		jump = player.input.jumping,
		sneak = player.input.sneaking,
		sprint = player.isSprinting,
		useItemSlowdown = player.isUsingItem,
		rotation = Rotation(player.moveYaw, player.movePitch),
	)
	repeat(ticks) {
		val state = simulator.tickMovement(input)
		if (until(state)) return state
	}
	return simulator.state
}
