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

package com.lambda.pathing.search.plan

import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.MotionConstraints
import kotlin.math.hypot

data class PublishedPath(
	val route: CoarseRoutePlan,
	val plan: TrajectoryPlan,
	val safeAnchorStance: Stance,
	val safeAnchorFrame: Int,
	val attempts: Int,
	val planMillis: Long,
	val finalGoal: Stance,
	val partial: Boolean,
	val publicationSequence: Int,
	val legTouches: List<LegTouch> = emptyList(),
) {
	val controlSegments: Int get() = plan.segments.size

	val spliceFrames: List<Int> by lazy { plan.segments.map { it.endFrame }.filter { it in 1 until plan.tape.frameCount } }

	val excessRatio: Double
		get() = (route.lowerBoundTicks + TERMINAL_STOP_TICKS).let {
			if (it > 0.0) plan.tape.frameCount / it else Double.NaN
		}

	private companion object {

		const val TERMINAL_STOP_TICKS = 16.0

		const val MIN_STANDING_RUN = 4
	}

	fun approachProfile(): String {
		val gx = finalGoal.x + 0.5
		val gz = finalGoal.z + 0.5
		val distances = plan.frames.map { hypot(it.state.position.x - gx, it.state.position.z - gz) }
		val near = distances.indexOfFirst { it <= 1.0 }
		if (near < 0) return "approach: never within a block of the goal (final %.2f)".format(distances.lastOrNull() ?: Double.NaN)
		val tail = distances.subList(near, distances.size)
		var left = false
		var loops = 0
		tail.forEach { d ->
			if (d > 1.5) left = true
			if (left && d <= 1.0) {
				loops++; left = false
			}
		}
		return "approach: near@%d tail=%d stray=%.2f loops=%d final=%.2f".format(near, tail.size, tail.max(), loops, distances.last())
	}

	fun movementProfile(): String = plan.segments
		.groupBy { it.movement }
		.mapValues { (_, parts) -> parts.sumOf { it.frameCount } to parts.size }
		.entries.sortedByDescending { it.value.first }
		.joinToString(" ") { (movement, cost) -> "$movement=${cost.first}/${cost.second}" }

	private val standingRunLengths: List<Int> by lazy {
		val still = plan.frames.map { it.state.velocity.horizontalLength() <= MotionConstraints.STOPPED_SPEED }
		val runs = ArrayList<Int>()
		var index = 0
		while (index < still.size) {
			if (!still[index]) {
				index++; continue
			}
			var end = index
			while (end < still.size && still[end]) end++
			if (end - index >= MIN_STANDING_RUN && end < still.size) runs += end - index
			index = end
		}
		runs
	}

	fun standingFrames(): Int = standingRunLengths.sum()

	fun standingRuns(): Int = standingRunLengths.size

	fun standingPercent(): Int {
		val total = plan.tape.frameCount
		return if (total <= 0) 0 else standingFrames() * 100 / total
	}
}
