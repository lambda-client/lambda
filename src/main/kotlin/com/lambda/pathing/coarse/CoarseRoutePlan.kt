package com.lambda.pathing.coarse

import com.lambda.pathing.actions.CoarseEdge
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import net.minecraft.util.math.BlockPos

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

	fun passes(cells: LongArray): Boolean {
		for (index in nodes.indices) {
			val from = nodes[index]
			val to = nodes.getOrElse(index + 1) { from }
			val xs = minOf(from.x, to.x) - BODY_REACH..maxOf(from.x, to.x) + BODY_REACH
			val ys = minOf(from.y, to.y)..maxOf(from.y, to.y) + ARC_REACH
			val zs = minOf(from.z, to.z) - BODY_REACH..maxOf(from.z, to.z) + BODY_REACH
			if (cells.any { BlockPos.unpackLongX(it) in xs && BlockPos.unpackLongY(it) in ys && BlockPos.unpackLongZ(it) in zs }) return true
		}
		return false
	}

	private companion object {
		const val BODY_REACH = 1
		const val ARC_REACH = 2
	}
}
