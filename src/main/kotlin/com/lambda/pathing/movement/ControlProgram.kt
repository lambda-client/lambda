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

package com.lambda.pathing.movement

import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState

fun interface ControlProgram {
	fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput

	fun defersStop(frame: Int): Boolean = false
}

class InputTape(inputs: Iterable<MovementSimulationInput>) : ControlProgram {
	private val inputs = inputs.toList()

	val frameCount: Int get() = inputs.size

	override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput =
		inputs[frame]

	operator fun get(frame: Int): MovementSimulationInput = inputs[frame]

	fun asList(): List<MovementSimulationInput> = inputs
}

class LaunchTrigger(private val delayFrames: Int) {
	private var groundedTicks = 0

	var hasFired = false
		private set

	fun press(observed: MovementSimulationState): Boolean {
		if (hasFired || !observed.onGround) return false
		if (groundedTicks++ < delayFrames) return false
		hasFired = true
		return true
	}
}
