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

package com.lambda.pathing.coarse.edges

import com.lambda.pathing.core.CellBox
import net.minecraft.util.math.BlockPos
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

internal class SharedRowStore {
	private class Change(val epoch: Long, val boxes: List<CellBox>)

	private val rows = ConcurrentHashMap<Long, RowEdges>()
	private val changes = ConcurrentLinkedQueue<Change>()
	private val epoch = AtomicLong()

	val stamp: Long get() = epoch.get()

	fun get(key: Long): RowEdges? = rows[key]?.copy()

	fun publish(key: Long, row: RowEdges, since: Long) {
		if (rows.size >= MAX_ROWS || stale(key, since)) return
		rows.putIfAbsent(key, row.copy())
		if (stale(key, since)) rows.remove(key)
	}

	fun invalidate(origins: List<CellBox>) {
		if (origins.isEmpty()) return
		val now = epoch.incrementAndGet()
		changes.add(Change(now, origins))
		while (changes.size > CHANGE_LOG) changes.poll()
		rows.keys.removeIf { covers(origins, it) }
	}

	private fun stale(key: Long, since: Long): Boolean {
		if (epoch.get() == since) return false
		for (change in changes) if (change.epoch > since && covers(change.boxes, key)) return true
		return changes.peek()?.let { it.epoch > since + 1 } ?: false
	}

	private fun covers(boxes: List<CellBox>, key: Long): Boolean {
		val minX = BlockPos.unpackLongX(key) shl 6
		val y = BlockPos.unpackLongY(key)
		val z = BlockPos.unpackLongZ(key)
		return boxes.any { it.overlaps(minX, y, z, minX + 63, y, z) }
	}

	private companion object {
		const val MAX_ROWS = 1_000_000
		const val CHANGE_LOG = 256
	}
}
