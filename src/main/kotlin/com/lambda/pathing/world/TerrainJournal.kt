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

package com.lambda.pathing.world

import com.lambda.pathing.core.CellBox

interface TerrainChanges {
	val version: Long

	fun since(from: Long, to: Long): List<CellBox>?

	fun record(box: CellBox) = record(box.xs.first, box.ys.first, box.zs.first, box.xs.last, box.ys.last, box.zs.last)

	fun record(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int)
}

class TerrainJournal(private val capacity: Int = DEFAULT_CAPACITY) : TerrainChanges {
	private val boxes = IntArray(capacity * BOX_INTS)

	@Volatile
	override var version = 0L
		private set

	@Synchronized
	override fun record(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) {
		val slot = (version % capacity).toInt() * BOX_INTS
		boxes[slot] = minX
		boxes[slot + 1] = minY
		boxes[slot + 2] = minZ
		boxes[slot + 3] = maxX
		boxes[slot + 4] = maxY
		boxes[slot + 5] = maxZ
		version++
	}

	@Synchronized
	override fun since(from: Long, to: Long): List<CellBox>? {
		if (version - from > capacity) return null
		return (from until to).map { entry ->
			val slot = (entry % capacity).toInt() * BOX_INTS
			CellBox(boxes[slot]..boxes[slot + 3], boxes[slot + 1]..boxes[slot + 4], boxes[slot + 2]..boxes[slot + 5])
		}
	}

	private companion object {
		const val DEFAULT_CAPACITY = 1 shl 16
		const val BOX_INTS = 6
	}
}

class PinnedChanges(private val live: TerrainJournal, private var consumed: Long) : TerrainChanges {
	private val local = TerrainJournal()

	override val version: Long get() = local.version

	override fun since(from: Long, to: Long): List<CellBox>? = local.since(from, to)

	override fun record(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int) = local.record(minX, minY, minZ, maxX, maxY, maxZ)

	fun pinAt(liveVersion: Long): Boolean {
		val boxes = live.since(consumed, liveVersion)
		consumed = liveVersion
		for (box in boxes ?: return false) local.record(box)
		return true
	}
}

class TerrainWatch(private val view: CoarseVoxelView) {
	private var revision: Any? = view.revision
	private var version: Long = view.journal?.version ?: 0L

	inline fun poll(reset: () -> Unit, changed: (CellBox) -> Unit) {
		val boxes = changes() ?: return reset()
		for (box in boxes) changed(box)
	}

	fun changes(): List<CellBox>? {
		val current = view.revision
		val journal = view.journal
		if (current !== revision) {
			revision = current
			version = journal?.version ?: 0L
			return null
		}
		if (journal == null) return NONE
		val to = journal.version
		if (to == version) return NONE
		val boxes = journal.since(version, to)
		version = to
		return boxes
	}

	private companion object {
		val NONE = emptyList<CellBox>()
	}
}
