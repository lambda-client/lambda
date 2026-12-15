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
import com.lambda.pathing.coarse.edges.SharedRowStore
import com.lambda.pathing.core.CellBox
import com.lambda.pathing.core.PlannerThreads
import com.lambda.pathing.core.Stance
import com.lambda.pathing.world.CoarseVoxelView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport

internal class PredecessorPrefetch(
	private val view: CoarseVoxelView,
	private val moves: SimpleMoveLibrary,
	private val goals: List<Stance>,
	workers: Int,
) : AutoCloseable {
	private class Change(val epoch: Long, val boxes: List<CellBox>)

	private class Request(val node: Long, val ticket: Long, val urgent: Boolean)

	private class Result(val ticket: Long, val tape: PredecessorTape)

	private val tickets = ConcurrentHashMap<Long, Long>()
	private val results = ConcurrentHashMap<Long, Result>()
	private val inFlight: MutableSet<Long> = ConcurrentHashMap.newKeySet()
	private val queues = Array(workers) { ConcurrentLinkedDeque<Request>() }
	private val invalidations = Array(workers) { ConcurrentLinkedQueue<List<CellBox>>() }
	private val changes = ConcurrentLinkedQueue<Change>()
	private val stored = AtomicInteger()
	private val epoch = AtomicLong()
	private var nextTicket = 0L
	private var evictedAt = 0L
	private var span = INITIAL_WINDOW

	val rows = SharedRowStore()

	@Volatile
	private var closed = false

	var dispatched = 0L
		private set

	private val threads by lazy { List(workers) { index -> PlannerThreads.thread("NeoLambda-PathPlanner-edges-$index") { work(index) }.apply { start() } } }

	fun window(): Double {
		val outstanding = tickets.size
		if (outstanding < MIN_OUTSTANDING) span = minOf(span * GROW, MAX_WINDOW)
		else if (outstanding > MAX_OUTSTANDING) span = maxOf(span * SHRINK, MIN_WINDOW)
		return span
	}

	fun dispatch(node: Long) {
		if (closed || tickets.containsKey(node)) return
		if (stored.get() >= MAX_STORED && nextTicket - evictedAt >= EVICT_EVERY) evictOldest()
		val ticket = ++nextTicket
		tickets[node] = ticket
		dispatched++
		threads
		queues[affinity(node)].addLast(Request(node, ticket, urgent = false))
	}

	private fun evictOldest() {
		evictedAt = nextTicket
		val cutoff = nextTicket - KEPT_TICKETS
		val pending = tickets.entries.iterator()
		while (pending.hasNext()) {
			val entry = pending.next()
			if (entry.value <= cutoff) tickets.remove(entry.key, entry.value)
		}
		val done = results.entries.iterator()
		while (done.hasNext()) {
			val entry = done.next()
			if (entry.value.ticket <= cutoff && results.remove(entry.key, entry.value)) stored.decrementAndGet()
		}
	}

	fun dropped(node: Long) {
		tickets.remove(node) ?: return
		if (results.remove(node) != null) stored.decrementAndGet()
	}

	fun take(node: Long): PredecessorTape? {
		val ticket = tickets.remove(node) ?: return null
		var result = claim(node, ticket)
		if (result == null) {
			tickets[node] = ticket
			if (node !in inFlight) queues[affinity(node)].addFirst(Request(node, ticket, urgent = true))
			val until = System.nanoTime() + WAIT_NANOS
			var spins = 0
			while (result == null && System.nanoTime() < until) {
				if (++spins < SPINS) Thread.onSpinWait() else LockSupport.parkNanos(MIN_IDLE_NANOS)
				result = claim(node, ticket)
			}
			tickets.remove(node)
		}
		return result?.tape
	}

	private fun claim(node: Long, ticket: Long): Result? {
		val result = results[node] ?: return null
		if (result.ticket != ticket || !results.remove(node, result)) return null
		stored.decrementAndGet()
		return result
	}

	fun invalidate(changed: List<CellBox>) {
		if (changed.isEmpty()) return
		val now = epoch.incrementAndGet()
		changes.add(Change(now, changed))
		while (changes.size > CHANGE_LOG) changes.poll()
		for (queue in invalidations) queue.add(changed)
		val iterator = tickets.keys.iterator()
		while (iterator.hasNext()) {
			val node = iterator.next()
			if (!touches(changed, node)) continue
			iterator.remove()
			if (results.remove(node) != null) stored.decrementAndGet()
		}
	}

	private fun affinity(node: Long): Int {
		val x = PackedStance.unpackX(node) shr TILE_SHIFT
		val z = PackedStance.unpackZ(node) shr TILE_SHIFT
		return Math.floorMod((x * 73856093) xor (z * 19349663), queues.size)
	}

	private fun work(index: Int) {
		val local = view.cursor()
		val cache = CoarseEdgeCache(local, moves, goals, WORKER_ROW_BUDGET_BYTES).also { it.sharedRows = rows }
		val rules = MomentumRules(moves.templates, moves.catalog.options.allowSprint)
		val queue = queues[index]
		val pending = invalidations[index]
		var idle = MIN_IDLE_NANOS
		while (!closed) {
			while (true) cache.invalidate(pending.poll() ?: break)
			val request = queue.peekFirst()?.takeIf { it.urgent || stored.get() < MAX_STORED }?.let { queue.pollFirst() }
			if (request == null) {
				LockSupport.parkNanos(idle)
				idle = minOf(idle * 2, MAX_IDLE_NANOS)
				continue
			}
			idle = MIN_IDLE_NANOS
			val node = request.node
			if (tickets[node] != request.ticket || results[node]?.ticket == request.ticket || !inFlight.add(node)) continue
			try {
				val began = epoch.get()
				val tape = PredecessorTape()
				rules.recordPredecessors(cache, node, tape)
				if (closed || tickets[node] != request.ticket || stale(node, began)) continue
				if (results.put(node, Result(request.ticket, tape)) == null) stored.incrementAndGet()
			} finally {
				inFlight.remove(node)
			}
		}
	}

	private fun stale(node: Long, since: Long): Boolean {
		if (epoch.get() == since) return false
		for (change in changes) if (change.epoch > since && touches(change.boxes, node)) return true
		return changes.peek()?.let { it.epoch > since + 1 } ?: false
	}

	private fun touches(boxes: List<CellBox>, node: Long): Boolean {
		val x = PackedStance.unpackX(node)
		val z = PackedStance.unpackZ(node)
		return boxes.any { x >= it.xs.first - READ_REACH && x <= it.xs.last + READ_REACH && z >= it.zs.first - READ_REACH && z <= it.zs.last + READ_REACH }
	}

	override fun close() {
		closed = true
		results.clear()
		tickets.clear()
	}

	private companion object {
		const val INITIAL_WINDOW = 8.0
		const val MIN_WINDOW = 0.5
		const val MAX_WINDOW = 4_000.0
		const val GROW = 1.25
		const val SHRINK = 0.8
		const val MIN_OUTSTANDING = 1_024
		const val MAX_OUTSTANDING = 8_192
		const val READ_REACH = 40
		const val TILE_SHIFT = 5
		const val MAX_STORED = 60_000
		const val KEPT_TICKETS = 30_000L
		const val EVICT_EVERY = 15_000L
		const val CHANGE_LOG = 256
		const val MIN_IDLE_NANOS = 20_000L
		const val MAX_IDLE_NANOS = 2_000_000L
		const val WORKER_ROW_BUDGET_BYTES = 24L shl 20
		const val WAIT_NANOS = 50_000_000L
		const val SPINS = 2_000
	}
}
