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

import com.lambda.pathing.coarse.edges.CoarseEdgeCache
import com.lambda.pathing.coarse.field.CoarseValueField
import com.lambda.pathing.coarse.field.FieldLabels
import com.lambda.pathing.coarse.graph.CoarseRouteCandidate
import com.lambda.pathing.coarse.graph.EdgeList
import com.lambda.pathing.coarse.graph.LongDStarLite
import com.lambda.pathing.coarse.graph.LongGraph
import com.lambda.pathing.core.CellBox
import com.lambda.pathing.core.PathingChunk
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.WaterCells
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.BlockPos
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

class CoarsePlanner(
	val view: CoarseVoxelView,
	val moves: SimpleMoveLibrary,
	start: Stance,
	val goalStance: Stance,
	alternatives: Collection<Stance> = emptyList(),
	reuse: CoarsePlanner? = null,
	private val shared: SharedEdges? = null,
) {
	private val goalNode: Long = PackedStance.pack(goalStance, SpeedClass.STOPPED)

	private val alternativeKeys = LongOpenHashSet().apply {
		for (alternative in alternatives) if (alternative != goalStance) add(PackedStance.pack(alternative, SpeedClass.STOPPED))
	}

	private val edgeCache: CoarseEdgeCache = shared?.cache(view, moves)
		?: reuse?.edgeCache?.takeIf { reuse.shared == null && !goalColumn(reuse.goalStance) && !goalColumn(goalStance) }
		?: CoarseEdgeCache(view.cursor(), moves, listOf(goalStance))

	private fun goalColumn(goal: Stance): Boolean = view.medium(goal.x, goal.y, goal.z) == Medium.WATER

	private val momentum = MomentumRules(moves.templates)

	private val anchors = FrontierIndex(view, moves, goalStance, ::updateAnchorEdges)

	private var goalKnown = FrontierAnchors.goalResolved(view, goalStance)

	private fun anchorSuccessors(node: Long, sink: EdgeList) {
		val cost = anchors.cost(node)
		if (cost.isNaN()) return
		if (!goalKnown) sink.add(goalNode, cost)
		else {
			val from = PackedStance.stanceKey(node)
			anchors.forEachKey { to -> if (to != from) sink.append(PackedStance.withSpeed(to, SpeedClass.MOVING), transitCost(from, to)) }
		}
	}

	private val graph = LongGraph(
		successorProvider = { node, sink ->
			momentum.successors(edgeCache, node, sink)
			anchorSuccessors(node, sink)
			alternativeSuccessors(node, sink)
		},
		reachedSuccessorProvider = { node, sink, value ->
			momentum.successors(edgeCache, node, sink, value = value)
			anchorSuccessors(node, sink)
			alternativeSuccessors(node, sink)
		},
		predecessorProvider = { node, sink ->
			momentum.predecessors(edgeCache, node, sink)
			anchorPredecessors(node, sink)
			alternativePredecessors(node, sink)
		},
		unknownPredecessorProvider = { node, sink, unknown ->
			momentum.predecessors(edgeCache, node, sink, unknown)
			anchorPredecessors(node, sink)
			alternativePredecessors(node, sink)
		},
		relevantPredecessorProvider = { node, sink, relevance ->
			momentum.predecessors(edgeCache, node, sink, relevance = relevance)
			anchorPredecessors(node, sink)
			alternativePredecessors(node, sink)
		},
	)

	private fun alternativeSuccessors(node: Long, sink: EdgeList) {
		if (PackedStance.stanceKey(node) in alternativeKeys) sink.add(goalNode, 0.0)
	}

	private fun alternativePredecessors(node: Long, sink: EdgeList) {
		if (node != goalNode) return
		val keys = alternativeKeys.iterator()
		while (keys.hasNext()) {
			val key = keys.nextLong()
			sink.append(PackedStance.withSpeed(key, SpeedClass.MOVING), 0.0)
			sink.append(key, 0.0)
		}
	}

	private fun anchorPredecessors(node: Long, sink: EdgeList) {
		if (!goalKnown) {
			if (node == goalNode) anchors.forEach { stance, cost ->
				sink.append(PackedStance.pack(stance, SpeedClass.MOVING), cost)
				sink.append(PackedStance.pack(stance, SpeedClass.STOPPED), cost)
			}
		} else if (PackedStance.speed(node) == SpeedClass.MOVING && !anchors.cost(node).isNaN()) {
			val to = PackedStance.stanceKey(node)
			anchors.forEachKey { from ->
				if (from != to) {
					val cost = transitCost(from, to)
					sink.append(PackedStance.withSpeed(from, SpeedClass.MOVING), cost)
					sink.append(from, cost)
				}
			}
		}
	}

	private fun transitCost(from: Long, to: Long): Double =
		anchors.transitCost(from, to, momentum.heuristic(from, to, grounded = true))

	private var grounded = !view.mayBounce

	private val search = LongDStarLite(
		graph = graph,
		start = PackedStance.pack(entry(start), SpeedClass.STOPPED),
		goal = goalNode,
		heuristic = { a, b -> momentum.heuristic(a, b, grounded && b != goalNode) },
		describe = PackedStance::describe,
	)

	init {
		anchors.rebuild()
		shared?.join(this)
	}

	internal val sharedEdges: SharedEdges? get() = shared

	internal fun leaveShared() {
		shared?.leave(this)
	}

	val graphSize: Int get() = search.knownNodeCount

	fun forEachGraphStance(action: (x: Int, y: Int, z: Int) -> Unit) {
		search.forEachKnownNode { node ->
			if (PackedStance.speed(node) != SpeedClass.MOVING || !search.isKnown(PackedStance.withSpeed(node, SpeedClass.STOPPED))) {
				action(PackedStance.unpackX(node), PackedStance.unpackY(node), PackedStance.unpackZ(node))
			}
		}
	}

	fun forEachGraphStanceWithin(box: CellBox, action: (x: Int, y: Int, z: Int) -> Unit) {
		forEachNodeIn(columnsOf(listOf(box))) { node ->
			val x = PackedStance.unpackX(node)
			val y = PackedStance.unpackY(node)
			val z = PackedStance.unpackZ(node)
			if (box.contains(x, y, z) && (PackedStance.speed(node) != SpeedClass.MOVING || !search.isKnown(PackedStance.withSpeed(node, SpeedClass.STOPPED)))) action(x, y, z)
		}
	}

	private fun forEachNodeIn(columns: LongOpenHashSet?, action: (Long) -> Unit) {
		if (columns == null) return search.forEachKnownNode { action(it) }
		indexNodes()
		val iterator = columns.iterator()
		while (iterator.hasNext()) {
			val nodes = nodesByColumn.get(iterator.nextLong()) ?: continue
			for (i in 0 until nodes.size) action(nodes.getLong(i))
		}
	}

	private fun columnsOf(boxes: List<CellBox>): LongOpenHashSet? {
		indexNodes()
		var count = 0L
		for (box in boxes) count += ((box.xs.last shr 4).toLong() - (box.xs.first shr 4) + 1) * ((box.zs.last shr 4).toLong() - (box.zs.first shr 4) + 1)
		if (count > nodesByColumn.size) return null
		val columns = LongOpenHashSet()
		for (box in boxes) for (x in (box.xs.first shr 4)..(box.xs.last shr 4)) for (z in (box.zs.first shr 4)..(box.zs.last shr 4)) columns.add(PathingChunk.key(x, z))
		return columns
	}

	private fun indexNodes() {
		val count = search.knownNodeCount
		while (indexedNodes < count) {
			val node = search.knownNode(indexedNodes++)
			nodesByColumn.computeIfAbsent(PathingChunk.key(PackedStance.unpackX(node) shr 4, PackedStance.unpackZ(node) shr 4)) { LongArrayList() }.add(node)
		}
	}

	private val nodesByColumn = Long2ObjectOpenHashMap<LongArrayList>()

	private var indexedNodes = 0

	fun stanceCost(stance: Stance): Double = minOf(
		search.g(PackedStance.pack(stance, SpeedClass.MOVING)),
		search.g(PackedStance.pack(stance, SpeedClass.STOPPED)),
	)

	fun inFrontier(stance: Stance): Boolean =
		PackedStance.pack(stance, SpeedClass.MOVING) in search.queue ||
				PackedStance.pack(stance, SpeedClass.STOPPED) in search.queue

	fun knownEdgesOf(node: Stance): List<CoarseEdge> = edgeCache.cachedEdgesFrom(node) ?: emptyList()

	val exactEdgeChecks: Long get() = edgeCache.exactChecks

	val arrivalEdgeChecks: Long get() = edgeCache.arrivalChecks

	var syncedStances = 0L
		private set

	fun knownSuccessorsOf(node: Stance): Map<Stance, Double> {
		val merged = HashMap<Stance, Double>()
		for (speed in SpeedClass.entries) {
			val edges = EdgeList().also { momentum.successors(edgeCache, PackedStance.pack(node, speed), it, settledOnly = true) }
			for (i in 0 until edges.size) {
				val successor = edges.node(i)
				val stance = PackedStance.stance(successor)
				if (stance == node) continue
				merged.merge(stance, edges.cost(i), ::minOf)
			}
		}
		return merged
	}

	fun repair(
		maxExpansions: Int = Int.MAX_VALUE,
		cancelled: () -> Boolean = { false },
	): LongDStarLite.ComputeResult {
		unreachableReport = null
		var processed = 0
		var closure: ForwardClosure? = null
		while (true) {
			val slice = minOf(REPAIR_SLICE, maxExpansions - processed)
			val result = search.computeShortestPath(Duration.INFINITE, slice, cancelled)
			processed += result.processedNodes
			if (!result.expansionLimitReached || processed >= maxExpansions) return result.copy(processedNodes = processed)
			val proof = closure ?: ForwardClosure(search.start).also { closure = it }
			if (proof.exhausted(REPAIR_SLICE / FORWARD_SHARE)) {
				unreachableReport = "the start's forward closure of ${proof.size} nodes reaches neither the goal nor the frontier"
				return result.copy(processedNodes = processed, provenUnreachable = true)
			}
		}
	}

	var unreachableReport: String? = null
		private set

	private inner class ForwardClosure(root: Long) {
		private val seen = LongOpenHashSet().apply { add(root) }
		private val open = it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue { a, b ->
			search.heuristicToGoal(a).compareTo(search.heuristicToGoal(b))
		}.apply { enqueue(root) }
		private var reaching = false
		private val scratch = EdgeList()

		val size: Int get() = seen.size

		fun exhausted(budget: Int): Boolean {
			if (reaching) return false
			repeat(budget) {
				if (open.isEmpty) return true
				val node = open.dequeueLong()
				if (search.rhs(node).isFinite()) {
					reaching = true
					return false
				}
				scratch.clear()
				graph.successorsInto(node, scratch)
				for (i in 0 until scratch.size) {
					val next = scratch.node(i)
					if (next == goalNode) {
						reaching = true
						return false
					}
					if (seen.add(next)) open.enqueue(next)
				}
			}
			return false
		}
	}

	fun updateStart(start: Stance, speed: SpeedClass = SpeedClass.STOPPED) = search.updateStart(PackedStance.pack(entry(start), speed))

	private fun entry(start: Stance): Stance {
		if (edgeCache.isStance(start)) return start
		val hanging = view.medium(start.x, start.y, start.z) != Medium.WATER && view.medium(start.x, start.y + 1, start.z) == Medium.WATER
		val lifted = if (hanging) start.offset(0, 1, 0) else start
		return if (lifted != start && edgeCache.isStance(lifted)) lifted else WaterCells.aboveOpenWater(view, lifted)
	}

	val anchorCount: Int get() = anchors.size

	val optimisticAnchors: Map<Stance, Double> get() = HashMap<Stance, Double>().also { copy -> anchors.forEach { stance, cost -> copy[stance] = cost } }

	fun isAnchor(stance: Stance): Boolean = stance in anchors

	private fun updateAnchorEdges(anchor: Stance, added: Boolean) {
		if (!search.hasSettledNodes) return
		val moving = PackedStance.pack(anchor, SpeedClass.MOVING)
		val stopped = PackedStance.pack(anchor, SpeedClass.STOPPED)
		if (goalKnown) {
			anchors.forEachKey { from ->
				if (from == stopped) return@forEachKey
				val cost = transitCost(from, stopped)
				for (source in longArrayOf(PackedStance.withSpeed(from, SpeedClass.MOVING), from)) {
					if (added) search.edgeAdded(source, moving, cost) else search.edgeRemoved(source, moving, cost)
				}
			}
		}
		search.refreshIfReaching(moving)
		search.refreshIfReaching(stopped)
	}

	private fun updateGoalKnowledge() {
		val known = FrontierAnchors.goalResolved(view, goalStance)
		if (known == goalKnown) return
		goalKnown = known
		anchors.forEachKey { key ->
			search.refreshIfReaching(PackedStance.withSpeed(key, SpeedClass.MOVING))
			search.refreshIfReaching(key)
		}
	}

	fun expandField(
		extraTicks: Double,
		timeBudget: Duration = 50.milliseconds,
		maxExpansions: Int = Int.MAX_VALUE,
		cancelled: () -> Boolean = { false },
	): LongDStarLite.ComputeResult = search.expandField(extraTicks, timeBudget, maxExpansions, cancelled)

	fun expandSearchField(timeBudget: Duration = Duration.INFINITE, cancelled: () -> Boolean = { false }) =
		expandField(SEARCH_FIELD_TICKS, timeBudget, SEARCH_FIELD_EXPANSIONS, cancelled)

	fun route(cancelled: () -> Boolean = { false }): CoarseRouteCandidate<Stance>? {
		val candidate = search.computeRouteCandidate(
			maxExpansions = ROUTE_DESCENT_EXPANSIONS,
			cancelled = cancelled,
		) ?: return null

		val nodes = candidate.nodes
		val stances = ArrayList<Stance>(nodes.size)
		var previous = 0L
		for (i in nodes.indices) {
			val node = nodes.getLong(i)
			if (i > 0 && !isRealEdge(previous, node)) break
			if (i == 0 || !PackedStance.sameStance(previous, node)) stances += PackedStance.stance(node)
			previous = node
		}
		return CoarseRouteCandidate(
			nodes = stances,
			ticks = candidate.ticks,
			exactFromStart = candidate.exactFromStart,
		)
	}

	private val realScratch = EdgeList()

	private fun isRealEdge(from: Long, to: Long): Boolean {
		realScratch.clear()
		momentum.successors(edgeCache, from, realScratch)
		return to in realScratch
	}

	fun routePlan(
		snapshotRevision: Long,
		cancelled: () -> Boolean = { false },
	): CoarseRoutePlan? {
		val candidate = route(cancelled) ?: return null

		val nodes = candidate.nodes
		val edges = nodes.zipWithNext { from, to -> liveEdge(from, to) ?: return null }
		return CoarseRoutePlan(
			snapshotRevision = snapshotRevision,
			nodes = nodes,
			edges = edges,
			lowerBoundTicks = candidate.ticks,
			dependencies = edges.flatMapTo(HashSet()) { it.readSet },
		)
	}

	private fun liveEdge(from: Stance, to: Stance): CoarseEdge? =
		edgeCache.edgesFrom(from)
			.asSequence()
			.filter { it.to == to }
			.minWithOrNull(compareBy({ it.lowerBoundTicks }, { it.template.value }))

	fun routeFailureReport(): String = buildString {
		append("start=").append(PackedStance.stance(search.start))
		append(" g=%.1f rhs=%.1f".format(search.g(search.start), search.rhs(search.start)))
		append(" nodes=").append(graphSize)
		append(" queue=").append(search.queue.size())
		append(" descent=").append(search.routeDescentReport())
	}

	fun resynchronizedRoutePlan(
		snapshotRevision: Long,
		cancelled: () -> Boolean = { false },
		maxExpansions: Int = Int.MAX_VALUE,
	): CoarseRoutePlan? {
		repeat(ROUTE_RESYNCHRONIZATION_ROUNDS) {
			if (cancelled()) return null
			val stale = route()?.nodes ?: return null
			if (!synchronizeStances(stale)) return routePlan(snapshotRevision)
			repair(maxExpansions = maxExpansions, cancelled = cancelled)
			routePlan(snapshotRevision)?.let { return it }
		}
		return null
	}

	private fun synchronizeStances(affected: Iterable<Stance>): Boolean {
		edgeCache.invalidateStances(affected)
		shared?.stancesInvalidated(affected, this)
		val lifted = LongArrayList()
		for (stance in affected) {
			lifted.add(PackedStance.pack(stance, SpeedClass.MOVING))
			lifted.add(PackedStance.pack(stance, SpeedClass.STOPPED))
		}
		return search.synchronizeAffected(lifted)
	}

	private enum class SyncMode { CHANGED, LOCAL, ARRIVED }

	private companion object {

		const val ROUTE_RESYNCHRONIZATION_ROUNDS = 64

		const val ROUTE_DESCENT_EXPANSIONS = 200_000

		const val SEARCH_FIELD_TICKS = 36.0

		const val SEARCH_FIELD_EXPANSIONS = 20_000

		const val REPAIR_SLICE = 512

		const val FORWARD_SHARE = 2

		const val LOCAL_CHANGE = 16
	}

	fun valueField(): CoarseValueField = CoarseValueField(
		view = view,
		moves = moves,
		goal = goalStance,
		labelAt = ::nodeLabel,
		edgeProvider = edgeCache::edgesFrom,
		labelRevision = search::revision,
	)

	fun labels(around: Stance, radius: Int, height: Int): FieldLabels = labels(listOf(around), emptyList(), radius, 0, height)

	fun labels(around: List<Stance>, route: List<Stance>, radius: Int, band: Int, height: Int): FieldLabels {
		val cells = LongOpenHashSet()
		var minY = Int.MAX_VALUE
		var maxY = Int.MIN_VALUE
		for (node in route) {
			for (cellX in ((node.x - band) shr 4)..((node.x + band) shr 4)) {
				for (cellZ in ((node.z - band) shr 4)..((node.z + band) shr 4)) cells.add(PathingChunk.key(cellX, cellZ))
			}
			minY = minOf(minY, node.y - height)
			maxY = maxOf(maxY, node.y + height)
		}
		val labels = Long2DoubleOpenHashMap().apply { defaultReturnValue(Double.POSITIVE_INFINITY) }
		val boxes = around.map { CellBox(it.x - radius..it.x + radius, it.y - height..it.y + height, it.z - radius..it.z + radius) }
		val columns = columnsOf(boxes)?.apply { addAll(cells) }
		forEachNodeIn(columns) { node ->
			val x = PackedStance.unpackX(node)
			val y = PackedStance.unpackY(node)
			val z = PackedStance.unpackZ(node)
			if (!around.any { abs(x - it.x) <= radius && abs(z - it.z) <= radius && abs(y - it.y) <= height } &&
				!(y in minY..maxY && cells.contains(PathingChunk.key(x shr 4, z shr 4)))) return@forEachNodeIn
			val label = search.label(node)
			if (label.isFinite()) labels.put(node, label)
		}
		return FieldLabels(labels)
	}

	private fun nodeLabel(stance: Stance, speed: SpeedClass): Double {
		val node = PackedStance.pack(stance, speed)
		return minOf(search.g(node), search.rhs(node))
	}

	fun chunksChanged(chunks: Iterable<PathingChunk>) = terrainChanged(chunks.map(CellBox::column))

	fun terrainChanged(
		changed: List<CellBox>,
		maxStances: Int = Int.MAX_VALUE,
		arrivalsOnly: Boolean = false,
	) {
		if (shared != null) return shared.terrainChanged(changed, maxStances, arrivalsOnly)
		collectChanged(changed, arrivalsOnly)
		edgeCache.invalidate(changed, arrivalsOnly)
		afterChange(maxStances)
	}

	internal fun collectChanged(changed: List<CellBox>, arrivalsOnly: Boolean) {
		updateGoalKnowledge()
		anchors.refresh(changed)
		val origins = changed.map { moves.originsReading(it, view) }
		if (changed.isNotEmpty()) {
			val local = !arrivalsOnly && changed.all(::local)
			val pending = pending[(if (arrivalsOnly) SyncMode.ARRIVED else if (local) SyncMode.LOCAL else SyncMode.CHANGED).ordinal]
			if (local) pendingPullIns += origins
			val shafted = edgeCache.shaftReaders(changed)
			val falling = edgeCache.fallReaders(changed)
			val readers = origins + falling + edgeCache.chainReaders(changed) + shafted
			val bounds = CellBox.enclosing(readers)
			forEachNodeIn(columnsOf(readers)) { node ->
				if (!bounds.contains(PackedStance.unpackX(node), PackedStance.unpackY(node), PackedStance.unpackZ(node))) return@forEachNodeIn
				val key = PackedStance.stanceKey(node)
				if (CoarseEdgeCache.covers(origins, key) && !(arrivalsOnly && edgeCache.isComplete(key)) || edgeCache.fallsRead(falling, key) || edgeCache.chainsRead(changed, key) ||
					CoarseEdgeCache.covers(shafted, key)
				) pending.add(key)
			}
		}
	}

	internal fun afterChange(maxStances: Int) {
		if (grounded == view.mayBounce) {
			grounded = !view.mayBounce
			search.rekey()
		}
		continueSync(maxStances)
	}

	internal fun markForSync(stances: Iterable<Stance>) {
		for (stance in stances) {
			val key = PackedStance.stanceKey(PackedStance.pack(stance, SpeedClass.STOPPED))
			if (search.isKnown(key) || search.isKnown(PackedStance.withSpeed(key, SpeedClass.MOVING))) pending[SyncMode.CHANGED.ordinal].add(key)
		}
	}

	fun continueSync(maxStances: Int = Int.MAX_VALUE, near: Stance? = null): Boolean {
		if (pending.all { it.isEmpty() } && pendingPullIns.isEmpty()) return false
		if (maxStances <= 0) return true
		if (near == null || pending.sumOf { it.size } <= maxStances) {
			var budget = maxStances
			for (mode in SyncMode.entries) budget -= synchronize(mode, budget)
		} else {
			synchronizeNearest(near, maxStances)
		}
		pullInAround()
		return pending.any { it.isNotEmpty() }
	}

	private fun synchronizeNearest(near: Stance, budget: Int) {
		val keys = LongArray(pending.sumOf { it.size })
		val modes = IntArray(keys.size)
		var count = 0
		for (mode in SyncMode.entries) {
			val iterator = pending[mode.ordinal].iterator()
			while (iterator.hasNext()) {
				modes[count] = mode.ordinal
				keys[count++] = iterator.nextLong()
			}
		}
		val order = LongArray(count) { index ->
			val key = keys[index]
			val dx = (PackedStance.unpackX(key) - near.x).toLong()
			val dy = (PackedStance.unpackY(key) - near.y).toLong()
			val dz = (PackedStance.unpackZ(key) - near.z).toLong()
			(minOf(dx * dx + dy * dy + dz * dz, Int.MAX_VALUE.toLong()) shl 32) or index.toLong()
		}
		order.sort()
		val chosen = Array(SyncMode.entries.size) { LongArrayList() }
		for (position in 0 until budget) {
			val index = order[position].toInt()
			chosen[modes[index]].add(keys[index])
		}
		for (mode in SyncMode.entries) synchronize(mode, chosen[mode.ordinal].toLongArray())
	}

	private fun synchronize(mode: SyncMode, budget: Int): Int {
		val keys = pending[mode.ordinal]
		if (keys.isEmpty() || budget <= 0) return 0
		val ordered = keys.toLongArray()
		ordered.sort()
		val count = minOf(budget, ordered.size)
		synchronize(mode, ordered.copyOf(count))
		return count
	}

	private fun synchronize(mode: SyncMode, chosen: LongArray) {
		if (chosen.isEmpty()) return
		chosen.sort()
		syncedStances += chosen.size
		val keys = pending[mode.ordinal]
		val lifted = LongArrayList(chosen.size * 2)
		for (key in chosen) {
			keys.remove(key)
			lifted.add(PackedStance.withSpeed(key, SpeedClass.MOVING))
			lifted.add(key)
		}
		search.synchronizeAffected(lifted, pullIn = mode == SyncMode.CHANGED)
		if (mode == SyncMode.LOCAL) pullInFallers(lifted)
	}

	private fun pullInFallers(synced: LongArrayList) {
		val candidates = LongArrayList()
		for (i in 0 until synced.size) {
			val node = synced.getLong(i)
			if (!search.isConsistent(node)) continue
			pullInScratch.clear()
			momentum.predecessors(edgeCache, node, pullInScratch, templates = false)
			anchorPredecessors(node, pullInScratch)
			alternativePredecessors(node, pullInScratch)
			for (j in 0 until pullInScratch.size) pullInScratch.node(j).let { if (!search.isKnown(it)) candidates.add(it) }
		}
		search.pullIn(candidates)
	}

	private fun pullInAround() {
		if (pendingPullIns.isEmpty()) return
		val rows = Long2LongOpenHashMap()
		val stanceYs = view.simulableStanceY
		for (box in pendingPullIns) {
			for (z in box.zs) for (y in maxOf(box.ys.first, stanceYs.first)..minOf(box.ys.last, stanceYs.last)) {
				for (word in (box.xs.first shr 6)..(box.xs.last shr 6)) {
					val key = BlockPos.asLong(word, y, z)
					rows.put(key, rows.get(key) or lanes(word, box.xs))
				}
			}
		}
		pendingPullIns.clear()
		val keys = rows.keys.toLongArray()
		keys.sort()
		val candidates = LongArrayList()
		for (key in keys) {
			val y = BlockPos.unpackLongY(key)
			val z = BlockPos.unpackLongZ(key)
			edgeCache.forEachStance(BlockPos.unpackLongX(key), y, z, rows.get(key)) { x ->
				for (speed in SpeedClass.entries) PackedStance.pack(x, y, z, speed).let { if (!search.isKnown(it)) candidates.add(it) }
			}
		}
		search.pullIn(candidates)
	}

	private fun local(box: CellBox): Boolean =
		box.xs.last - box.xs.first < LOCAL_CHANGE && box.ys.last - box.ys.first < LOCAL_CHANGE && box.zs.last - box.zs.first < LOCAL_CHANGE

	private fun lanes(word: Int, xs: IntRange): Long {
		val low = maxOf(xs.first - (word shl 6), 0)
		val high = minOf(xs.last - (word shl 6), 63)
		return if (low > high) 0L else (-1L ushr (63 - high)) and (-1L shl low)
	}

	private val pending = Array(SyncMode.entries.size) { LongOpenHashSet() }

	private val pendingPullIns = ArrayList<CellBox>()

	private val pullInScratch = EdgeList()
}
