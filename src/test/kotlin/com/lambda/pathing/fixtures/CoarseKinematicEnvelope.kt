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

package com.lambda.pathing.fixtures

import com.lambda.pathing.movement.CoarseMoveCosts
import kotlin.math.hypot

internal class CoarseKinematicEnvelope(
	private val maxHorizontalBlocksPerTick: Double,
	private val maxAscentBlocksPerTick: Double,
	private val maxDescentBlocksPerTick: Double,
	private val minimumTransitionTicks: Double = 1.0,
) {
	fun lowerBoundTicks(dx: Int, dy: Int, dz: Int): Double =
		lowerBoundTicks(hypot(dx.toDouble(), dz.toDouble()), dy)

	fun lowerBoundTicks(horizontalDistance: Double, dy: Int): Double {
		val horizontal = horizontalDistance / maxHorizontalBlocksPerTick
		val vertical = when {
			dy > 0 -> dy / maxAscentBlocksPerTick
			dy < 0 -> -dy / maxDescentBlocksPerTick
			else -> 0.0
		}
		return maxOf(minimumTransitionTicks, horizontal, vertical)
	}

	fun moveCosts(): CoarseMoveCosts = CoarseMoveCosts(
		cardinalWalk = lowerBoundTicks(1, 0, 0),
		diagonalWalk = lowerBoundTicks(1, 0, 1),
		stepUp = lowerBoundTicks(1, 1, 0),
		walkOff = { depth -> lowerBoundTicks(1, -depth, 0) },
		jumpCandidate = { distance, verticalOffset -> lowerBoundTicks(distance, verticalOffset) },
		drop = { distance, depth -> lowerBoundTicks(distance, -depth) },
	)
}
