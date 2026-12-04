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

package com.lambda.pathing.coarse

import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.CoarseEdge

data class CoarseRoutePlan(
	val snapshotRevision: Long,
	val nodes: List<Stance>,
	val edges: List<CoarseEdge>,
	val lowerBoundTicks: Double,
	val dependencies: Set<VoxelPos>,
) {
	init {
		require(nodes.isNotEmpty()) { "A coarse route must contain its start" }
		require(edges.size == nodes.size - 1) { "Every consecutive node pair must have one edge" }
		require(edges.zip(nodes.zipWithNext()).all { (edge, pair) -> edge.from == pair.first && edge.to == pair.second }) {
			"Coarse route edges must connect consecutive nodes"
		}
	}

	val goal: Stance get() = nodes.last()
}
