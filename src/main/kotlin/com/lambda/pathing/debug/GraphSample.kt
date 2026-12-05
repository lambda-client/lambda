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

package com.lambda.pathing.debug

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.CellBox
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.world.CoarseVoxelView
import net.minecraft.util.math.Vec3d
import kotlin.math.ceil
import kotlin.math.floor

class GraphNode(
	val pos: Vec3d,
	val cost: Double,
	val frontier: Boolean,
	val anchor: Boolean,
)

class GraphEdge(
	val from: Vec3d,
	val to: Vec3d,
	val cost: Double,
	val policy: Boolean,
	val toCost: Double,
	val movement: MovementId?,
)

class GraphSample(
	val nodes: List<GraphNode>,
	val edges: List<GraphEdge>,
	val cheapest: Double,
	val dearest: Double,
	val total: Int,
	val totalEdges: Int,
	val around: Vec3d,
) {
	companion object {
		fun of(planner: CoarsePlanner, around: Vec3d, limits: GraphViewLimits): GraphSample {
			val goal = planner.goalStance
			val view = planner.view
			val radiusSquared = limits.radius * limits.radius

			val reach = ceil(limits.radius).toInt() + 1
			val bodyX = floor(around.x).toInt()
			val bodyY = floor(around.y).toInt()
			val bodyZ = floor(around.z).toInt()
			val box = CellBox((bodyX - reach)..(bodyX + reach), (bodyY - reach)..(bodyY + reach), (bodyZ - reach)..(bodyZ + reach))
			val within = ArrayList<SampledStance>()
			planner.forEachGraphStanceWithin(box) { x, y, z ->
				val stance = Stance(x, y, z)
				val distance = distanceSquared(stance, around)
				if (distance <= radiusSquared) within += SampledStance(stance, distance, planner.stanceCost(stance))
			}
			within.sortWith(compareBy({ !it.cost.isFinite() }, { it.distance }))
			val picked = within.subList(0, minOf(within.size, limits.cells))
			val stances = picked.map { it.stance }

			val drawn = stances.toHashSet()
			val sampled = picked.map {
				GraphNode(
					pos = center(view, it.stance),
					cost = it.cost,
					frontier = planner.inFrontier(it.stance),
					anchor = planner.isAnchor(it.stance),
				)
			}

			val reals = HashMap<Stance, Map<Stance, Double>>()
			val descent = HashMap<Stance, Stance>()
			stances.forEach { from ->
				val real = planner.knownSuccessorsOf(from).filterKeys { to -> to in drawn && !(to == goal && planner.isAnchor(from)) }
				if (real.isEmpty()) return@forEach
				reals[from] = real
				real.entries.minByOrNull { (to, cost) -> cost + planner.stanceCost(to) }
					?.takeIf { (to, cost) -> (cost + planner.stanceCost(to)).isFinite() }
					?.let { descent[from] = it.key }
			}

			var knownEdges = 0
			val edges = ArrayList<GraphEdge>()
			fun movements(from: Stance): Map<Stance, CoarseEdge> {
				val cheapest = HashMap<Stance, CoarseEdge>()
				planner.knownEdgesOf(from).forEach { edge ->
					val existing = cheapest[edge.to]
					if (existing == null || edge.lowerBoundTicks < existing.lowerBoundTicks) cheapest[edge.to] = edge
				}
				return cheapest
			}
			fun edge(from: Stance, to: Stance, cost: Double, policy: Boolean, movement: MovementId?) = GraphEdge(
				from = center(view, from),
				to = center(view, to),
				cost = cost,
				policy = policy,
				toCost = planner.stanceCost(to),
				movement = movement,
			)
			for (from in stances) {
				if (edges.size >= limits.edges) break
				val best = descent[from] ?: continue
				val cost = reals[from]?.get(best) ?: continue
				edges += edge(from, best, cost, true, movements(from)[best]?.movement)
			}
			stances.forEach { from ->
				val real = reals[from] ?: return@forEach
				knownEdges += real.size
				if (limits.descentOnly || edges.size >= limits.edges) return@forEach
				val best = descent[from]
				val cheapest = movements(from)
				real.forEach { (to, cost) ->
					if (to != best && edges.size < limits.edges) edges += edge(from, to, cost, false, cheapest[to]?.movement)
				}
			}

			val finite = sampled.map { it.cost }.filter { it.isFinite() }
			return GraphSample(
				nodes = sampled,
				edges = edges,
				cheapest = finite.minOrNull() ?: 0.0,
				dearest = finite.maxOrNull() ?: 0.0,
				total = planner.graphSize,
				totalEdges = knownEdges,
				around = around,
			)
		}

		private class SampledStance(val stance: Stance, val distance: Double, val cost: Double)

		private fun center(view: CoarseVoxelView, stance: Stance) = Vec3d(
			stance.x + 0.5,
			stance.y + view.surfaceOffset(stance.x, stance.y - 1, stance.z),
			stance.z + 0.5,
		)

		private fun distanceSquared(stance: Stance, around: Vec3d): Double {
			val dx = stance.x + 0.5 - around.x
			val dy = stance.y - around.y
			val dz = stance.z + 0.5 - around.z
			return dx * dx + dy * dy + dz * dz
		}
	}
}

data class GraphViewLimits(
	val radius: Double = 48.0,
	val cells: Int = 3072,
	val edges: Int = 12_288,
	val descentOnly: Boolean = false,
)
