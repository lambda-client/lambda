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

package com.lambda.pathing.search

import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.rollout.TrajectoryDiagnostic
import com.lambda.pathing.rollout.TrajectoryRollout
import kotlin.math.hypot

data class PlanAttempt(
	val simulatedFrames: Int,
	val finalGoalError: Double,
	val diagnostic: TrajectoryDiagnostic?,
)

internal class AttemptAccumulator(private val probe: SearchProbe) {
	var count: Int = 0
		private set
	var nearest: PlanAttempt? = null
		private set

	private var nearestSquared = Double.POSITIVE_INFINITY

	fun record(rollout: TrajectoryRollout, stopped: Boolean, goal: HorizontalPoint, diagnostic: TrajectoryDiagnostic?) {
		probe.attempt(rollout, stopped, diagnostic)
		count++
		val final = rollout.finalState.position
		val dx = final.x - goal.x
		val dz = final.z - goal.z
		val squared = dx * dx + dz * dz
		if (nearest != null && squared >= nearestSquared) return
		nearestSquared = squared
		nearest = PlanAttempt(rollout.frames.size, hypot(dx, dz), diagnostic)
	}
}
