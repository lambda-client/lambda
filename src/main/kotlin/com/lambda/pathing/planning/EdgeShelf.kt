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

package com.lambda.pathing.planning

import com.lambda.pathing.coarse.SharedEdges
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.streaming.PathingWorld

internal class EdgeShelf(private val world: PathingWorld) {
	class Lease internal constructor(internal val options: SimpleMoveOptions?, val edges: SharedEdges, val events: PathingWorld.WorldEvents) {
		@Volatile
		internal var closing = false
	}

	private class Kept(val edges: SharedEdges, val events: PathingWorld.WorldEvents)

	private val lock = Object()
	private val kept = HashMap<SimpleMoveOptions, Kept>()
	private val holders = HashMap<SimpleMoveOptions, Lease>()
	private var closed = false

	var lends = 0L
		private set

	fun lease(options: SimpleMoveOptions, goals: List<Stance>, view: CoarseVoxelView, waitMillis: Long = LEASE_WAIT_MILLIS): Lease = synchronized(lock) {
		val until = System.nanoTime() + waitMillis * 1_000_000L
		while (!closed) {
			val holder = holders[options] ?: break
			val remaining = (until - System.nanoTime()) / 1_000_000L
			if (!holder.closing || remaining <= 0L) return Lease(null, SharedEdges(goals), world.subscribe())
			lock.wait(remaining)
		}
		if (closed) return Lease(null, SharedEdges(goals), world.subscribe())
		val shelved = kept.remove(options)
		val lease = when {
			shelved == null -> Lease(options, SharedEdges(goals), world.subscribe())
			shelved.edges.lendTo(goals, view) -> Lease(options, shelved.edges, shelved.events).also { lends++ }
			else -> {
				shelved.events.close()
				shelved.edges.close()
				Lease(options, SharedEdges(goals), world.subscribe())
			}
		}
		holders[options] = lease
		lease
	}

	fun closing(lease: Lease) = synchronized(lock) {
		lease.closing = true
		lock.notifyAll()
	}

	fun giveBack(lease: Lease, intact: Boolean) = synchronized(lock) {
		val options = lease.options
		if (options == null || holders[options] !== lease) {
			lease.events.close()
			lease.edges.close()
			return
		}
		holders.remove(options)
		if (closed || !intact) {
			lease.events.close()
			lease.edges.close()
		} else {
			lease.edges.release()
			kept.put(options, Kept(lease.edges, lease.events))?.let {
				it.events.close()
				it.edges.close()
			}
		}
		lock.notifyAll()
	}

	fun close() = synchronized(lock) {
		closed = true
		for (shelved in kept.values) {
			shelved.events.close()
			shelved.edges.close()
		}
		kept.clear()
		lock.notifyAll()
	}

	private companion object {
		const val LEASE_WAIT_MILLIS = 2_000L
	}
}
