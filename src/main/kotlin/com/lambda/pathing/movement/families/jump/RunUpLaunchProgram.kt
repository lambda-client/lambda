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

package com.lambda.pathing.movement.families.jump

import com.lambda.pathing.movement.ControlProgram

import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.alongEdge
import com.lambda.pathing.movement.launch.LaunchSolution
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.movement.control.Turning
import com.lambda.pathing.movement.control.airborneStrafe
import com.lambda.pathing.movement.control.reachesLip
import com.lambda.pathing.movement.control.rotationToward

internal class RunUpLaunchProgram(
	private val takeoff: HorizontalPoint,
	private val aim: HorizontalPoint,
	private val solution: LaunchSolution,
	private val retreatAlong: Double,
	hopAlong: Double?,
	private val hopHoldDelay: Int,
	private val edgeAlong: Double?,
	private val turning: Turning,
) : ControlProgram {
	private val jumpTargets = ArrayDeque(listOfNotNull(hopAlong, solution.launchOffset))

	private var retreatDone = false
	private var launched = false
	private var landedAfterLaunch = false
	private var hopFrame: Int? = null
	private var launchedFrom: HorizontalPoint? = null

	override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput {
		val along = alongEdge(takeoff, aim, observed.position.x, observed.position.z)
		if (launched && observed.onGround && along > solution.launchOffset) landedAfterLaunch = true

		val rotation = rotationToward(aim, observed, turning)

		if (landedAfterLaunch) return MovementSimulationInput(rotation = rotation)
		if (launched && !observed.onGround) {
			return MovementSimulationInput(
				forward = if (solution.holdForward) 1.0 else 0.0,
				strafe = airborneStrafe(launchedFrom ?: takeoff, aim, observed),
				sprint = solution.sprint && solution.holdForward,
				rotation = rotation,
			)
		}

		if (!retreatDone) {
			if (along > retreatAlong && observed.onGround) {
				return MovementSimulationInput(forward = -1.0, rotation = rotation)
			}
			retreatDone = true
		}

		val velocityAlong = alongEdge(takeoff, aim, observed.position.x + observed.velocity.x, observed.position.z + observed.velocity.z) - along
		var jump = false
		if (observed.onGround && jumpTargets.isNotEmpty()) {
			val launching = jumpTargets.size == 1
			val due = when {
				launching && edgeAlong != null -> along > edgeAlong
				launching || hopHoldDelay == 0 -> reachesLip(takeoff, aim, observed, along, jumpTargets.first())
				else -> velocityAlong >= 0.0 && reachesLip(takeoff, aim, observed, along, jumpTargets.first())
			}
			if (due) {
				jump = true
				if (launching) {
					launched = true
					if (edgeAlong != null) launchedFrom = takeoff.copy(x = observed.position.x, z = observed.position.z)
				} else hopFrame = frame
				jumpTargets.removeFirst()
			}
		}
		val holding = hopFrame?.let { frame - it >= hopHoldDelay } ?: true
		return MovementSimulationInput(
			forward = if (holding) 1.0 else 0.0,
			sprint = solution.sprint,
			jump = jump,
			rotation = rotation,
		)
	}
}
