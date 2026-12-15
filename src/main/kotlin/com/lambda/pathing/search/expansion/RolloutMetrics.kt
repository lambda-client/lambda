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

import com.lambda.pathing.physics.Exhaustion
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.rollout.SimulatedTrajectoryFrame
import com.lambda.pathing.rollout.TrajectoryDiagnostic

internal fun collisionEvents(
	entry: MovementSimulationState,
	frames: List<SimulatedTrajectoryFrame>,
): Int {
	var previous = entry.horizontalCollision
	var events = 0
	for ((_, _, state) in frames) {
		if (state.horizontalCollision && !previous) events++
		previous = state.horizontalCollision
	}
	return events
}

internal fun groundJumps(
	entry: MovementSimulationState,
	frames: List<SimulatedTrajectoryFrame>,
): Int {
	var previous = entry
	var jumps = 0
	for ((_, input, state) in frames) {
		if (input.jump && previous.onGround && !previous.touchingWater && !state.onGround && state.velocity.y > 0.0) jumps++
		previous = state
	}
	return jumps
}

internal fun inputSwitches(
	entryInput: MovementSimulationInput?,
	frames: List<SimulatedTrajectoryFrame>,
): Int {
	var previous = entryInput
	var switches = 0
	for ((_, input) in frames) {
		if (previous != null && previous != input) switches++
		previous = input
	}
	return switches
}

internal fun launchSeedFrame(diagnostic: TrajectoryDiagnostic): Int? = when (diagnostic) {
	is TrajectoryDiagnostic.FellBelowRoute,
	is TrajectoryDiagnostic.HorizontalCollision,
	is TrajectoryDiagnostic.UnsupportedPhysics -> diagnostic.frame

	else -> null
}

internal fun exhaustion(
	entry: MovementSimulationState,
	frames: List<SimulatedTrajectoryFrame>,
): Double {
	var previous = entry
	var spent = 0.0
	for (frame in frames) {
		spent += Exhaustion.step(previous, frame.state)
		previous = frame.state
	}
	return spent
}
