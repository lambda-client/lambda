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
import com.lambda.pathing.core.PathingChunk
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.ChunkPos
import net.minecraft.util.math.ChunkSectionPos

internal class ColumnOccupancy(private val view: CoarseVoxelView) {
	private val sections = Long2ObjectLinkedOpenHashMap<ShortArray>()
	private val unknown = LongOpenHashSet()
	private val tops = Long2ObjectOpenHashMap<IntArray>()
	private val scratch = Array(CellClass.PLANES) { LongArray(SECTION_WORDS) }
	private val watch = TerrainWatch(view)
	private var lastKey = 0L
	private var last: ShortArray? = null
	private val empties = Long2LongOpenHashMap()
	private var emptyChunk = NO_CHUNK
	private var emptyBits = 0L

	private val minY = view.simulableStanceY.first.let { if (it == Int.MIN_VALUE) DEFAULT_MIN_Y else it - FLOOR_MARGIN }
	private val maxY = view.simulableStanceY.last.let { if (it == Int.MAX_VALUE) DEFAULT_MAX_Y else it + CEILING_MARGIN }
	private val lowestSection = minY shr 4
	private val tracksEmpties = (maxY shr 4) - lowestSection < Long.SIZE_BITS

	private fun empty(x: Int, y: Int, z: Int): Boolean {
		if (!tracksEmpties) return false
		val chunk = PathingChunk.key(x shr 4, z shr 4)
		if (chunk != emptyChunk) {
			emptyChunk = chunk
			emptyBits = empties.get(chunk)
		}
		return emptyBits ushr ((y shr 4) - lowestSection) and 1L != 0L
	}

	private fun markEmpty(key: Long) {
		val sectionY = ChunkSectionPos.unpackY(key)
		if (!tracksEmpties || sectionY < lowestSection || sectionY > maxY shr 4) return
		val chunk = PathingChunk.key(ChunkSectionPos.unpackX(key), ChunkSectionPos.unpackZ(key))
		val bits = empties.get(chunk) or (1L shl (sectionY - lowestSection))
		empties.put(chunk, bits)
		if (chunk == emptyChunk) emptyBits = bits
	}

	fun synchronize(): Boolean {
		var forgot = false
		watch.poll({
			clear()
			forgot = true
		}) { box -> if (forget(box)) forgot = true }
		return forgot
	}

	private fun forget(box: CellBox): Boolean {
		var forgot = false
		val lowY = maxOf(box.ys.first, minY) shr 4
		val highY = minOf(box.ys.last, maxY) shr 4
		val chunks = ((box.xs.last shr 4) - (box.xs.first shr 4) + 1).toLong() * ((box.zs.last shr 4) - (box.zs.first shr 4) + 1)
		if (highY >= lowY && chunks * (highY - lowY + 1) <= sections.size) {
			for (sectionX in (box.xs.first shr 4)..(box.xs.last shr 4)) for (sectionZ in (box.zs.first shr 4)..(box.zs.last shr 4)) {
				for (sectionY in lowY..highY) {
					val key = ChunkSectionPos.asLong(sectionX, sectionY, sectionZ)
					unknown.remove(key)
					if (sections.remove(key) != null) forgot = true
				}
				empties.remove(PathingChunk.key(sectionX, sectionZ))
			}
		} else {
			empties.clear()
			val keys = sections.keys.iterator()
			while (keys.hasNext()) {
				val key = keys.nextLong()
				val minX = ChunkSectionPos.unpackX(key) shl 4
				val minY = ChunkSectionPos.unpackY(key) shl 4
				val minZ = ChunkSectionPos.unpackZ(key) shl 4
				if (!box.overlaps(minX, minY, minZ, minX + 15, minY + 15, minZ + 15)) continue
				keys.remove()
				unknown.remove(key)
				forgot = true
			}
		}
		if (chunks <= tops.size) {
			for (chunkX in (box.xs.first shr 4)..(box.xs.last shr 4)) for (chunkZ in (box.zs.first shr 4)..(box.zs.last shr 4)) {
				if (tops.remove(ChunkPos.toLong(chunkX, chunkZ)) != null) forgot = true
			}
		} else {
			val columns = tops.keys.iterator()
			while (columns.hasNext()) {
				val key = columns.nextLong()
				val minX = ChunkPos.getPackedX(key) shl 4
				val minZ = ChunkPos.getPackedZ(key) shl 4
				if (!box.overlaps(minX, box.ys.first, minZ, minX + 15, box.ys.last, minZ + 15)) continue
				columns.remove()
				forgot = true
			}
		}
		last = null
		emptyChunk = NO_CHUNK
		return forgot
	}

	fun clear() {
		sections.clear()
		unknown.clear()
		tops.clear()
		empties.clear()
		last = null
		emptyChunk = NO_CHUNK
	}

	fun occupied(x: Int, y: Int, z: Int): Boolean =
		y !in minY..maxY || column(x, y, z).toInt() and (1 shl (y and 15)) != 0

	fun highestAtOrBelow(x: Int, y: Int, z: Int, lowest: Int): Int {
		var top = minOf(y, maxY)
		val bottom = maxOf(lowest, minY)
		if (y > maxY) return y
		while (top >= bottom) {
			val base = top and 15.inv()
			val mask = if (empty(x, top, z)) 0 else column(x, top, z).toInt() and ((2 shl (top and 15)) - 1)
			if (mask != 0) {
				val found = base + 31 - Integer.numberOfLeadingZeros(mask)
				return if (found >= bottom) found else Int.MIN_VALUE
			}
			top = base - 1
		}
		return if (lowest < minY) minY - 1 else Int.MIN_VALUE
	}

	fun lowestAbove(x: Int, y: Int, z: Int, highest: Int): Int {
		var bottom = maxOf(y + 1, minY)
		val top = minOf(highest, maxY)
		if (y + 1 < minY) return y + 1
		while (bottom <= top) {
			val base = bottom and 15.inv()
			val mask = if (empty(x, bottom, z)) 0 else column(x, bottom, z).toInt() and (0xFFFF shl (bottom and 15)) and 0xFFFF
			if (mask != 0) {
				val found = base + Integer.numberOfTrailingZeros(mask)
				return when {
					found <= top -> found
					highest > maxY -> maxY + 1
					else -> Int.MAX_VALUE
				}
			}
			bottom = base + 16
		}
		return if (highest > maxY) maxY + 1 else Int.MAX_VALUE
	}

	fun highestEmptyAtOrBelow(x: Int, y: Int, z: Int, lowest: Int): Int {
		var top = minOf(y, maxY)
		val bottom = maxOf(lowest, minY)
		if (y > maxY) return y
		while (top >= bottom) {
			val base = top and 15.inv()
			val mask = column(x, top, z).toInt().inv() and ((2 shl (top and 15)) - 1)
			if (mask != 0) {
				val found = base + 31 - Integer.numberOfLeadingZeros(mask)
				return if (found >= bottom) found else Int.MIN_VALUE
			}
			top = base - 1
		}
		return Int.MIN_VALUE
	}

	fun top(x: Int, z: Int): Int {
		val key = ChunkPos.toLong(x shr 4, z shr 4)
		val columns = tops.get(key) ?: knownTops(x shr 4, z shr 4).also { tops.put(key, it) }
		return columns[((z and 15) shl 4) or (x and 15)]
	}

	private fun knownTops(chunkX: Int, chunkZ: Int): IntArray {
		val columns = IntArray(COLUMNS) { Int.MIN_VALUE }
		var unresolved = COLUMNS
		var sectionY = maxY shr 4
		while (sectionY >= minY shr 4 && unresolved > 0) {
			val key = ChunkSectionPos.asLong(chunkX, sectionY, chunkZ)
			val masks = section(key)
			if (key !in unknown) {
				for (column in 0 until COLUMNS) {
					val mask = masks[column].toInt() and 0xFFFF
					if (columns[column] != Int.MIN_VALUE || mask == 0) continue
					columns[column] = (sectionY shl 4) + 31 - Integer.numberOfLeadingZeros(mask)
					unresolved--
				}
			}
			sectionY--
		}
		return columns
	}

	private fun column(x: Int, y: Int, z: Int): Short {
		val key = ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4)
		val masks = if (key == lastKey && last != null) last!! else section(key).also {
			lastKey = key
			last = it
		}
		return masks[((z and 15) shl 4) or (x and 15)]
	}

	private fun section(key: Long): ShortArray {
		sections.getAndMoveToLast(key)?.let {
			if (it === NOTHING) markEmpty(key)
			return it
		}
		for (plane in scratch) plane.fill(0L)
		view.classifySection(ChunkSectionPos.unpackX(key), ChunkSectionPos.unpackY(key), ChunkSectionPos.unpackZ(key), scratch)
		var masks = NOTHING
		for (word in 0 until SECTION_WORDS) {
			var bits = 0L
			for (plane in scratch) bits = bits or plane[word]
			if (bits == 0L) continue
			if (masks === NOTHING) masks = ShortArray(COLUMNS)
			val y = word ushr 2
			val zBase = (word and 3) shl 2
			while (bits != 0L) {
				val bit = java.lang.Long.numberOfTrailingZeros(bits)
				bits = bits and (bits - 1)
				val column = ((zBase + (bit ushr 4)) shl 4) or (bit and 15)
				masks[column] = (masks[column].toInt() or (1 shl y)).toShort()
			}
		}
		val sectionX = ChunkSectionPos.unpackX(key)
		val sectionY = ChunkSectionPos.unpackY(key)
		val sectionZ = ChunkSectionPos.unpackZ(key)
		if (!view.isKnown(sectionX shl 4, sectionY shl 4, sectionZ shl 4)) unknown.add(key) else unknown.remove(key)
		if (sections.size >= CAPACITY) sections.removeFirst()
		sections.putAndMoveToLast(key, masks)
		if (masks === NOTHING) markEmpty(key)
		return masks
	}

	private companion object {
		const val COLUMNS = 256
		const val SECTION_WORDS = SECTION_CELL_COUNT / 64
		const val CAPACITY = 1 shl 16
		const val FLOOR_MARGIN = 2
		const val CEILING_MARGIN = 4
		const val DEFAULT_MIN_Y = -64
		const val DEFAULT_MAX_Y = 319
		const val NO_CHUNK = Long.MIN_VALUE

		val NOTHING = ShortArray(COLUMNS)
	}
}
