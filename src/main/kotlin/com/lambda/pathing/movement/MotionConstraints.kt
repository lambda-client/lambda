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

import com.lambda.interaction.manager.managers.rotating.MouseHand
import com.lambda.interaction.manager.managers.rotating.MouseLook
import com.lambda.pathing.movement.control.Turning
import com.lambda.pathing.physics.FallLimits
import com.lambda.pathing.physics.FallRule

data class MotionConstraints(
	val maxFrames: Int = DEFAULT_MAX_FRAMES,
	val maxYawDegreesPerFrame: Double = 30.0,
	val goalRadius: Double = 0.20,
	val stableStopFrames: Int = 3,
	val brakeDistances: List<Double> = listOf(0.25, 0.35, 0.45, 0.55, 0.70, 0.90, 1.15),
	val sprintModes: List<Boolean> = listOf(true, false),
	val sprintIfNeeded: Boolean = false,
	val touchArrival: Boolean = false,
	val touchRestRadius: Double = DEFAULT_TOUCH_REST_RADIUS,
	val fallLimits: FallLimits = FallLimits(),
	val foodTicks: Double = 0.0,
	val avoidLavaEdges: Boolean = false,
	val airReserve: Int = SimpleMoveOptions.DEFAULT_AIR_RESERVE,
	val look: MouseLook? = null,
	val hand: MouseHand.Limits? = null,
	val openDoors: Boolean = false,
	val closeDoors: Boolean = false,
) {
	val turning: Turning = Turning(maxYawDegreesPerFrame, look, hand)

	val closesDoors: Boolean get() = openDoors && closeDoors

	val waterSprintModes: List<Boolean> get() = if (sprintIfNeeded && true !in sprintModes) listOf(true) + sprintModes else sprintModes

	fun sprints(sprint: Boolean, edge: CoarseEdge): Boolean = sprint in sprintModes || sprint && sprintIfNeeded && edge.launch != null

	init {
		require(maxFrames > 0)
		require(maxYawDegreesPerFrame > 0.0 && maxYawDegreesPerFrame.isFinite())
		require(goalRadius > 0.0 && goalRadius.isFinite())
		require(stableStopFrames > 0)
		require(brakeDistances.isNotEmpty() && brakeDistances.all { it > 0.0 && it.isFinite() })
		require(sprintModes.isNotEmpty())
		require(touchRestRadius > 0.0 && touchRestRadius.isFinite())
		require(airReserve >= 0)
	}

	val maxSafeFallDistance: Double = fallLimits.maxSafeFallDistance

	fun maxFallOnto(rule: FallRule): Double = fallLimits.maxFallOnto(rule)

	companion object {
		const val STOPPED_SPEED = 0.012

		const val DEFAULT_TOUCH_REST_RADIUS = 1.6

		const val DEFAULT_MAX_FRAMES = 160
	}
}

