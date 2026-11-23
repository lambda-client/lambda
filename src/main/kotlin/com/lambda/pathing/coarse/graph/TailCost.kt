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

package com.lambda.pathing.coarse.graph

import it.unimi.dsi.fastutil.longs.LongArrayList

sealed interface TailCost {
	val lowerBound: Double

	data class Exact(val ticks: Double) : TailCost {
		override val lowerBound: Double get() = ticks
	}

	data class Bounds(
		override val lowerBound: Double,
		val upperBound: Double?,
	) : TailCost

	data object Unreachable : TailCost {
		override val lowerBound: Double = Double.POSITIVE_INFINITY
	}
}

data class CoarseRouteCandidate<N>(
	val nodes: List<N>,
	val ticks: Double,
	val exactFromStart: Boolean,
)

data class LongRouteCandidate(
	val nodes: LongArrayList,
	val ticks: Double,
	val exactFromStart: Boolean,
)
