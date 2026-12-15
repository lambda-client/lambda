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
import com.lambda.pathing.coarse.generators.WaterShafts
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.PathingChunk
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.WaterCells
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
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
	private val heading: Heading? = null,
	edgeWorkers: Int = 0,
) {
	private val goalNode: Long = PackedStance.pack(goalStance, SpeedClass.STOPPED)

	private val alternativeKeys = LongOpenHashSet().apply {
		for (alternative in alternatives) if (alternative != goalStance) add(PackedStance.pack(alternative, SpeedClass.STOPPED))
	}

	private val edgeCache: CoarseEdgeCache = shared?.cache(view, moves)
		?: reuse?.edgeCache?.takeIf { reuse.shared == null && (reuse.goalStance == goalStance || !goalColumn(reuse.goalStance) && !goalColumn(goalStance)) }
		?: CoarseEdgeCache(view.cursor(), moves, listOf(goalStance))

	private fun goalColumn(goal: Stance): Boolean = view.medium(goal.x, goal.y, goal.z) == Medium.WATER

	private val momentum = MomentumRules(moves.templates, moves.catalog.options.allowSprint)

	private val prefetch: PredecessorPrefetch? = shared?.prefetch(view, moves, edgeWorkers)

	private val anchors: FrontierIndex = shared?.let { FrontierIndex(view, moves, goalStance, it.frontier(view, moves), heading = heading) }
		?: FrontierIndex(view, moves, goalStance, reuse?.takeIf { it.shared == null && it.view === view }?.anchors?.cells, maintains = true, heading = heading)

	private var goalKnown = heading == null && FrontierAnchors.goalResolved(view, goalStance)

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
		relevantPredecessorProvider = { node, sink, relevance ->
			val tape = prefetch?.take(node)
			if (tape != null) momentum.replayPredecessors(tape, node, sink, relevance)
			else momentum.predecessors(edgeCache, node, sink, relevance = relevance)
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

	private fun searchFrom(start: Long) = LongDStarLite(
		graph = graph,
		start = start,
		goal = goalNode,
		heuristic = { a, b -> headingBound(a, b) ?: momentum.heuristic(a, b, grounded && b != goalNode) },
		describe = PackedStance::describe,
		prefetch = prefetch?.let { edges ->
			object : LongDStarLite.Prefetch {
				override fun window(): Double = edges.window()

				override fun dispatch(node: Long) = edges.dispatch(node)

				override fun dropped(node: Long) = edges.dropped(node)
			}
		},
	)

	private var search = searchFrom(PackedStance.pack(entry(start), SpeedClass.STOPPED))

	init {
		anchors.reset()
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
		var pocket: ForwardClosure? = null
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
			val enclosed = pocket ?: ForwardClosure(search.start, settle = true).also { pocket = it }
			if (enclosed.size <= POCKET_NODES && enclosed.exhausted(REPAIR_SLICE / FORWARD_SHARE)) {
				unreachableReport = "the start is enclosed: the ${enclosed.stances} positions reachable from it lead neither toward the goal nor to unexplored terrain"
				return result.copy(processedNodes = processed, provenUnreachable = true)
			}
		}
	}

	var unreachableReport: String? = null
		private set

	private inner class ForwardClosure(root: Long, private val settle: Boolean = false) {
		private val seen = LongOpenHashSet().apply { add(root) }

		val stances: Int get() = LongOpenHashSet().also { keys -> seen.forEach { keys.add(PackedStance.stanceKey(it)) } }.size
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
				momentum.reachable(edgeCache, node, scratch, settle)
				anchorSuccessors(node, scratch)
				alternativeSuccessors(node, scratch)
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

	val scannedAnchors: Int get() = anchors.scanned

	val optimisticAnchors: Map<Stance, Double> get() = HashMap<Stance, Double>().also { copy -> anchors.forEach { stance, cost -> copy[stance] = cost } }

	fun isAnchor(stance: Stance): Boolean = stance in anchors

	fun expandField(
		extraTicks: Double,
		timeBudget: Duration = 50.milliseconds,
		maxExpansions: Int = Int.MAX_VALUE,
		cancelled: () -> Boolean = { false },
	): LongDStarLite.ComputeResult = search.expandField(extraTicks, timeBudget, maxExpansions, cancelled)

	fun expandSearchField(timeBudget: Duration = Duration.INFINITE, cancelled: () -> Boolean = { false }) =
		expandField(SEARCH_FIELD_TICKS, timeBudget, SEARCH_FIELD_EXPANSIONS, cancelled)

	fun route(cancelled: () -> Boolean = { false }): CoarseRouteCandidate<Stance>? = descent(cancelled)?.first

	private class Hop(val departing: SpeedClass, val arriving: SpeedClass)

	private fun descent(cancelled: () -> Boolean): Pair<CoarseRouteCandidate<Stance>, List<Hop>>? {
		val candidate = search.computeRouteCandidate(
			maxExpansions = ROUTE_DESCENT_EXPANSIONS,
			cancelled = cancelled,
		) ?: return null

		val nodes = candidate.nodes
		val stances = ArrayList<Stance>(nodes.size)
		val hops = ArrayList<Hop>(nodes.size)
		var previous = 0L
		for (i in nodes.indices) {
			val node = nodes.getLong(i)
			if (i > 0 && !isRealEdge(previous, node)) break
			if (i == 0 || !PackedStance.sameStance(previous, node)) {
				if (i > 0) hops += Hop(PackedStance.speed(previous), PackedStance.speed(node))
				stances += PackedStance.stance(node)
			}
			previous = node
		}
		return CoarseRouteCandidate(
			nodes = stances,
			ticks = candidate.ticks,
			exactFromStart = candidate.exactFromStart,
		) to hops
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
		val (candidate, hops) = descent(cancelled) ?: return null

		val nodes = candidate.nodes
		val edges = List(nodes.size - 1) { liveEdge(nodes[it], nodes[it + 1], hops[it]) ?: return null }
		return CoarseRoutePlan(
			snapshotRevision = snapshotRevision,
			nodes = nodes,
			edges = edges,
			lowerBoundTicks = candidate.ticks,
			dependencies = edges.flatMapTo(HashSet()) { it.readSet },
		)
	}

	private fun liveEdge(from: Stance, to: Stance, hop: Hop): CoarseEdge? {
		val candidates = edgeCache.edgesFrom(from).filter { it.to == to }
		return candidates.filter { MomentumRules.arrival(it, view) == hop.arriving && MomentumRules.departs(it, hop.departing) }
			.minWithOrNull(compareBy({ MomentumRules.price(it, hop.departing) }, { it.template.value }))
			?: candidates.minWithOrNull(compareBy({ it.lowerBoundTicks }, { it.template.value }))
	}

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
			edgeCache.invalidateStances(stale)
			if (shared != null) shared.restart() else restart()
			repair(maxExpansions = maxExpansions, cancelled = cancelled)
			routePlan(snapshotRevision)?.let { return it }
		}
		return null
	}

	private fun headingBound(a: Long, b: Long): Double? {
		val heading = heading ?: return null
		val other = when (goalNode) {
			b -> a
			a -> b
			else -> return null
		}
		return momentum.progress(heading.remaining(PackedStance.unpackX(other), PackedStance.unpackZ(other)))
	}

	fun valueField(): CoarseValueField = CoarseValueField(
		view = view,
		moves = moves,
		goal = goalStance,
		heading = heading,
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

	fun terrainChanged(changed: List<CellBox>) {
		if (changed.isEmpty()) return
		if (shared != null) return shared.terrainChanged(changed)
		edgeCache.invalidate(changed)
		worldChanged(changed)
	}

	internal fun worldChanged(changed: List<CellBox>) {
		goalKnown = heading == null && FrontierAnchors.goalResolved(view, goalStance)
		anchors.refresh(changed)
		restart()
	}

	fun terrainEdited(edited: List<CellBox>) {
		if (edited.isEmpty()) return
		if (shared != null) return shared.terrainEdited(edited)
		val before = anchors.cells.revision
		edgeCache.invalidate(edited)
		worldEdited(edited, frontierMoved = false, anchorsSince = before)
	}

	internal fun worldEdited(edited: List<CellBox>, frontierMoved: Boolean, anchorsSince: Long = anchors.cells.revision) {
		val known = heading == null && FrontierAnchors.goalResolved(view, goalStance)
		val refusing = anchors.refusing
		anchors.refresh(edited)
		val rooted = frontierMoved || known != goalKnown || anchors.cells.revision != anchorsSince || anchors.refusing != refusing ||
				grounded == view.mayBounce || edited.any { view.mayBounceWithin(it.xs.first - PAD_REACH, it.ys.first - PAD_REACH, it.zs.first - PAD_REACH, it.xs.last + PAD_REACH, it.ys.last + PAD_REACH, it.zs.last + PAD_REACH) }
		goalKnown = known
		if (rooted) {
			editRestarts++
			return restart()
		}
		editRepairs++
		search.repairEdges(nodesWithin(edited.flatMap(::originsReading)), nodesWithin(edited.flatMap(::targetsReading)))
	}

	var editRepairs = 0L
		private set

	var editRestarts = 0L
		private set

	private val dives = moves.templates.any { it.movement == MovementId.DIVE }

	private fun originsReading(edited: CellBox): List<CellBox> = buildList {
		add(moves.originsReading(edited, view))
		if (moves.falls) add(CellBox(edited.xs.first - FALL_REACH..edited.xs.last + FALL_REACH, edited.ys.first - FALL_HEADROOM..view.simulableStanceY.last, edited.zs.first - FALL_REACH..edited.zs.last + FALL_REACH))
		if (dives) add(WaterShafts.readers(edited))
	}

	private fun targetsReading(edited: CellBox): List<CellBox> = buildList {
		add(moves.targetsReading(edited, view))
		if (moves.falls) add(CellBox(edited.xs.first - FALL_REACH - 1..edited.xs.last + FALL_REACH + 1, view.simulableStanceY.first..edited.ys.last + FALL_HEADROOM, edited.zs.first - FALL_REACH - 1..edited.zs.last + FALL_REACH + 1))
		if (dives) add(WaterShafts.readers(edited))
	}

	private fun nodesWithin(boxes: List<CellBox>): LongArrayList {
		val found = LongArrayList()
		if (boxes.isEmpty()) return found
		val bounds = CellBox.enclosing(boxes)
		forEachNodeIn(columnsOf(boxes)) { node ->
			val x = PackedStance.unpackX(node)
			val y = PackedStance.unpackY(node)
			val z = PackedStance.unpackZ(node)
			if (bounds.contains(x, y, z) && boxes.any { it.contains(x, y, z) }) found.add(node)
		}
		return found
	}

	internal fun restart() {
		grounded = !view.mayBounce
		search = searchFrom(search.start)
		nodesByColumn.clear()
		indexedNodes = 0
	}

	private companion object {

		const val ROUTE_RESYNCHRONIZATION_ROUNDS = 3

		const val ROUTE_DESCENT_EXPANSIONS = 200_000

		const val SEARCH_FIELD_TICKS = 36.0

		const val SEARCH_FIELD_EXPANSIONS = 20_000

		const val REPAIR_SLICE = 512

		const val FORWARD_SHARE = 2

		const val POCKET_NODES = 8_192

		const val PAD_REACH = 48

		const val FALL_REACH = 18

		const val FALL_HEADROOM = 4
	}
}
