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

package com.lambda.pathing.coarse.field

import com.lambda.pathing.coarse.MomentumRules
import com.lambda.pathing.coarse.PackedStance
import com.lambda.pathing.coarse.SimpleMoveLibrary
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.coarse.edges.CoarseEdgeCache
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.core.headingAlignment
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.movement.MotionTemplateId
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.WaterCells
import com.lambda.pathing.world.streaming.WorldEventBatch
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap
import kotlin.math.floor

class CoarseValueField(
	override val view: CoarseVoxelView,
	private val moves: SimpleMoveLibrary,
	val goal: Stance,
	private val labelAt: (Stance, SpeedClass) -> Double,
	private val edgeProvider: (Stance) -> List<CoarseEdge>,
	private val labelRevision: () -> Long,
) : ValueField {
	private val chains = HashMap<ChainKey, List<Stance>>()
	private var chainsRevision = labelRevision()

	private class Options(val edges: List<CoarseEdge>, val costs: DoubleArray)

	private val options = HashMap<Stance, Options>()
	private var optionsRevision = labelRevision()

	private val replans = HashMap<ReplanKey, Replanned>()
	private var replansRevision = labelRevision()

	@Volatile
	private var detours: Detours? = null
	private val detourEdges = HashMap<Stance, List<CoarseEdge>>()

	override fun invalidate() {
		chains.clear()
		options.clear()
		replans.clear()
		detourEdges.clear()
	}

	override fun obstruct(cells: LongArray) {
		detours = Detours.of(cells, { minOf(labelAt(it, SpeedClass.MOVING), labelAt(it, SpeedClass.STOPPED)) }) { stance ->
			detourEdges.getOrPut(stance) { edgesFrom(stance) }
		}
		chains.clear()
		options.clear()
	}

	override fun lowerBound(stance: Stance): Double = moves.heuristic(stance, goal)

	override fun guide(stance: Stance): Double =
		guideVia(stance) { minOf(labelAt(it, SpeedClass.MOVING), labelAt(it, SpeedClass.STOPPED)) }

	override fun guide(stance: Stance, speed: SpeedClass): Double = guideVia(stance) { labelAt(it, speed) }

	private inline fun guideVia(stance: Stance, labelOf: (Stance) -> Double): Double {
		val detours = detours
		val direct = labelOf(stance)
		if (direct.isFinite()) return if (detours == null) direct else direct + detours.penalty(stance)
		var best = Double.POSITIVE_INFINITY
		for ((_, _, to, _, lowerBoundTicks) in edgesFrom(stance)) {
			val neighbour = labelOf(to)
			if (neighbour.isFinite()) best = minOf(best, lowerBoundTicks + neighbour + (detours?.penalty(to) ?: 0.0))
		}
		return best
	}

	override fun isMapped(stance: Stance): Boolean = guide(stance).isFinite()

	fun edgesFrom(stance: Stance): List<CoarseEdge> = edgeProvider(stance)

	override fun isStance(stance: Stance): Boolean =
		moves.isStance(view, stance) || WaterCells.inOpenColumn(view, goal, stance) || WaterCells.openWater(view, stance.x, stance.y, stance.z)

	override fun steps(stance: Stance, count: Int, marginTicks: Double): List<CoarseEdge> {
		val options = optionsFrom(stance)
		if (options.edges.isEmpty()) return emptyList()
		val reference = towardGoal(stance)
		val ranked = ArrayList<RankedStep>(options.edges.size)
		for (index in options.edges.indices) {
			val edge = options.edges[index]
			val to = edge.to
			if (view.entityAt(to.x, to.y, to.z) || view.entityAt(to.x, to.y + 1, to.z)) continue
			val cost = options.costs[index]
			ranked += RankedStep(edge, cost, floor(cost / TIE_TICKS), alignment(stance, to, reference))
		}
		if (ranked.isEmpty()) return emptyList()
		val best = ranked.minOf { it.cost }
		val ordered = if (count == 1) listOfNotNull(ranked.minOrNull()) else ranked.sorted()
		return ordered.asSequence().takeWhile { it.cost <= best + marginTicks }.take(count).map { it.edge }.toList()
	}

	override fun edge(from: Stance, to: Stance): CoarseEdge? = optionsFrom(from).edges.firstOrNull { it.to == to }

	override fun sweep(edge: CoarseEdge): List<VoxelPos> =
		moves.templates.getOrNull(edge.template.value)?.takeIf { it.id == edge.template }?.sweep(edge.from) ?: emptyList()

	override fun replanned(edge: CoarseEdge, view: CoarseVoxelView, touched: Set<VoxelPos>): CoarseEdge? {
		val template = moves.templates.getOrNull(edge.template.value)?.takeIf { it.id == edge.template } ?: return edge
		val swept = template.swept(edge.from, touched).map { it to view.toggleAt(it.x, it.y, it.z)?.open }
		if (swept.none { (cell, open) -> cell !in edge.flips && this.view.toggleAt(cell.x, cell.y, cell.z)?.open != open }) return edge
		val revision = labelRevision()
		if (revision != replansRevision || replans.size >= MAX_OPTIONS) {
			replans.clear()
			replansRevision = revision
		}
		return replans.getOrPut(ReplanKey(edge.template, edge.from, swept)) { Replanned(template.edge(view, edge.from)?.takeIf { it.to == edge.to }) }.edge
	}

	private fun optionsFrom(stance: Stance): Options {
		val revision = labelRevision()
		if (revision != optionsRevision) {
			options.clear()
			optionsRevision = revision
		}
		options[stance]?.let { return it }
		val byDestination = HashMap<Stance, Pair<CoarseEdge, Double>>()
		for (edge in edgesFrom(stance)) {
			val guide = guide(edge.to, MomentumRules.arrival(edge, view))
			if (!guide.isFinite()) continue
			val cost = edge.lowerBoundTicks + guide
			val incumbent = byDestination[edge.to]
			if (incumbent == null || cost < incumbent.second) byDestination[edge.to] = edge to cost
		}
		val edges = ArrayList<CoarseEdge>(byDestination.size)
		val costs = DoubleArray(byDestination.size)
		for ((edge, cost) in byDestination.values) {
			costs[edges.size] = cost
			edges += edge
		}
		if (options.size >= MAX_OPTIONS) options.clear()
		return Options(edges, costs).also { options[stance] = it }
	}

	private class RankedStep(val edge: CoarseEdge, val cost: Double, val tier: Double, val alignment: Double) :
		Comparable<RankedStep> {
		override fun compareTo(other: RankedStep): Int {
			val byTier = tier.compareTo(other.tier)
			if (byTier != 0) return byTier
			return compareDirections(alignment, edge.to, other.alignment, other.edge.to)
		}
	}

	override fun chain(stance: Stance, firstStep: Stance?, length: Int): List<Stance> {
		require(length > 0) { "A steering chain needs at least one node" }
		val revision = labelRevision()
		if (revision != chainsRevision) {
			chains.clear()
			chainsRevision = revision
		}
		val key = ChainKey(stance, firstStep, length)
		chains[key]?.let { return it }
		val chain = ArrayList<Stance>(length + 1)
		chain += stance
		val visited = HashSet<Stance>()
		visited += stance

		firstStep?.let {
			chain += it
			visited += it
		}

		while (chain.size <= length && chain.last() != goal) {
			val next = descend(chain.last(), visited) ?: break
			chain += next
			visited += next
		}
		if (chains.size >= MAX_CHAINS) chains.clear()
		chains[key] = chain
		return chain
	}

	private data class ChainKey(val stance: Stance, val firstStep: Stance?, val length: Int)

	private data class ReplanKey(val template: MotionTemplateId, val from: Stance, val states: List<Pair<VoxelPos, Boolean?>>)

	private class Replanned(val edge: CoarseEdge?)

	private fun descend(from: Stance, visited: Set<Stance>): Stance? {
		val options = optionsFrom(from)
		val edges = options.edges
		var best = Double.NaN
		for (index in edges.indices) {
			if (edges[index].to in visited) continue
			val cost = options.costs[index]
			best = if (best.isNaN()) cost else minOf(best, cost)
		}
		if (best.isNaN()) return null

		val reference = towardGoal(from)
		var chosen: Stance? = null
		var chosenAlignment = 0.0
		for (index in edges.indices) {
			val to = edges[index].to
			if (to in visited || !(options.costs[index] <= best + TIE_TICKS)) continue
			val alignment = alignment(from, to, reference)
			if (chosen == null || compareDirections(alignment, to, chosenAlignment, chosen) < 0) {
				chosen = to
				chosenAlignment = alignment
			}
		}
		return chosen
	}

	private fun towardGoal(from: Stance): Pair<Double, Double> = Pair((goal.x - from.x).toDouble(), (goal.z - from.z).toDouble())

	private fun alignment(from: Stance, to: Stance, reference: Pair<Double, Double>): Double =
		headingAlignment(reference.first, reference.second, (to.x - from.x).toDouble(), (to.z - from.z).toDouble())

	override fun reachesGoal(chain: List<Stance>): Boolean = chain.lastOrNull() == goal

	private companion object {
		fun compareDirections(alignment: Double, to: Stance, otherAlignment: Double, other: Stance): Int {
			val byAlignment = otherAlignment.compareTo(alignment)
			if (byAlignment != 0) return byAlignment
			if (to.y != other.y) return to.y.compareTo(other.y)
			if (to.x != other.x) return to.x.compareTo(other.x)
			return to.z.compareTo(other.z)
		}

		const val TIE_TICKS = 0.5
		const val MAX_CHAINS = 4096
		const val MAX_OPTIONS = 16384
	}
}

class FieldLabels internal constructor(private val labels: Long2DoubleOpenHashMap) {
	fun label(stance: Stance, speed: SpeedClass): Double = labels.get(PackedStance.pack(stance, speed))

	fun maps(stance: Stance): Boolean = label(stance, SpeedClass.STOPPED).isFinite() || label(stance, SpeedClass.MOVING).isFinite()

	companion object {
		fun union(all: List<FieldLabels>): FieldLabels {
			if (all.size == 1) return all.first()
			val merged = Long2DoubleOpenHashMap(all.maxOf { it.labels.size })
			merged.defaultReturnValue(all.first().labels.defaultReturnValue())
			for (frame in all) merged.putAll(frame.labels)
			return FieldLabels(merged)
		}
	}
}

class FieldEdges(private val view: CoarseVoxelView, private val moves: SimpleMoveLibrary, goals: List<Stance> = emptyList()) {
	private val cache = CoarseEdgeCache(view.cursor(), moves, goals)

	fun field(goal: Stance, labels: FieldLabels, revision: Long): CoarseValueField =
		CoarseValueField(view, moves, goal, labels::label, ::edgesFrom) { revision }

	fun invalidate(batch: WorldEventBatch) {
		cache.invalidate(batch.changed, arrivalsOnly = false)
		cache.invalidate(batch.arrived, arrivalsOnly = true)
	}

	private fun edgesFrom(stance: Stance): List<CoarseEdge> = cache.edgesFrom(stance)
}
