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
import net.minecraft.util.math.BlockPos
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

internal class AirField private constructor(revision: Any, journal: TerrainJournal?) {
	private val revision = WeakReference(revision)
	private val tiles = ConcurrentHashMap<Long, LongArray>()
	private val asked = ConcurrentHashMap<Long, Int>()

	@Volatile
	private var version = journal?.version ?: 0L

	fun reaches(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean? {
		view.journal?.let(::follow)
		val tileX = x shr TILE_BITS
		val tileY = y shr TILE_BITS
		val tileZ = z shr TILE_BITS
		val key = BlockPos.asLong(tileX, tileY, tileZ)
		val bits = tiles[key] ?: run {
			if (asked.merge(key, 1, Int::plus)!! < BUILD_AFTER) return null
			build(view, tileX, tileY, tileZ, key)
		}
		val index = ((y and TILE_MASK) shl (2 * TILE_BITS)) or ((z and TILE_MASK) shl TILE_BITS) or (x and TILE_MASK)
		return bits[index ushr 6] and (1L shl index) != 0L
	}

	private fun build(view: CoarseVoxelView, tileX: Int, tileY: Int, tileZ: Int, key: Long): LongArray {
		val started = version
		val bits = FLOODS.get().run(view, tileX shl TILE_BITS, tileY shl TILE_BITS, tileZ shl TILE_BITS)
		synchronized(this) {
			if (version == started) {
				if (tiles.size >= MAX_TILES) trim(tileX, tileY, tileZ)
				tiles[key] = bits
				asked.remove(key)
			}
		}
		return bits
	}

	private fun trim(tileX: Int, tileY: Int, tileZ: Int) {
		tiles.keys.removeIf { key ->
			maxOf(kotlin.math.abs(BlockPos.unpackLongX(key) - tileX), kotlin.math.abs(BlockPos.unpackLongY(key) - tileY), kotlin.math.abs(BlockPos.unpackLongZ(key) - tileZ)) > KEEP_TILES
		}
		if (tiles.size >= MAX_TILES) tiles.clear()
		asked.clear()
	}

	private fun follow(journal: TerrainJournal) {
		if (journal.version == version) return
		synchronized(this) {
			val to = journal.version
			if (to == version) return
			val changed = journal.since(version, to)
			version = to
			if (changed == null) tiles.clear() else for (box in changed) forget(box)
		}
	}

	private fun forget(box: CellBox) {
		if (tiles.isEmpty()) return
		val lowX = (box.xs.first - HALO) shr TILE_BITS
		val highX = (box.xs.last + HALO) shr TILE_BITS
		val lowY = (box.ys.first - HALO) shr TILE_BITS
		val highY = (box.ys.last + HALO) shr TILE_BITS
		val lowZ = (box.zs.first - HALO) shr TILE_BITS
		val highZ = (box.zs.last + HALO) shr TILE_BITS
		val count = (highX.toLong() - lowX + 1) * (highY.toLong() - lowY + 1) * (highZ.toLong() - lowZ + 1)
		if (count <= tiles.size) {
			for (x in lowX..highX) for (y in lowY..highY) for (z in lowZ..highZ) tiles.remove(BlockPos.asLong(x, y, z))
		} else tiles.keys.removeIf { key ->
			BlockPos.unpackLongX(key) in lowX..highX && BlockPos.unpackLongY(key) in lowY..highY && BlockPos.unpackLongZ(key) in lowZ..highZ
		}
	}

	private class Flood {
		private val water = LongArray(WORDS)
		private val reached = LongArray(WORDS)
		private val bubbly = BooleanArray(SECTIONS * SECTIONS * SECTIONS)
		private var frontier = IntArray(1 shl 14)
		private var next = IntArray(1 shl 14)

		fun run(view: CoarseVoxelView, baseX: Int, baseY: Int, baseZ: Int): LongArray {
			val minX = baseX - REACH
			val minY = baseY - REACH
			val minZ = baseZ - REACH
			if (!mark(view, minX, minY, minZ)) return EMPTY
			var size = sources(view, minX, minY, minZ)
			if (size == 0) return EMPTY
			repeat(REACH) {
				var grown = 0
				for (i in 0 until size) {
					val index = frontier[i]
					val x = index % SPAN
					val z = index / SPAN % SPAN
					val y = index / (SPAN * SPAN)
					if (x > 0) grown = spread(index - 1, grown)
					if (x < SPAN - 1) grown = spread(index + 1, grown)
					if (z > 0) grown = spread(index - SPAN, grown)
					if (z < SPAN - 1) grown = spread(index + SPAN, grown)
					if (y > 0) grown = spread(index - SPAN * SPAN, grown)
					if (y < SPAN - 1) grown = spread(index + SPAN * SPAN, grown)
				}
				val swap = frontier
				frontier = next
				next = swap
				size = grown
				if (size == 0) return core()
			}
			return core()
		}

		private fun mark(view: CoarseVoxelView, minX: Int, minY: Int, minZ: Int): Boolean {
			water.fill(0L)
			reached.fill(0L)
			bubbly.fill(false)
			var any = false
			val maxX = minX + SPAN - 1
			val maxY = minY + SPAN - 1
			val maxZ = minZ + SPAN - 1
			for (sectionY in (minY shr 4)..(maxY shr 4)) for (sectionZ in (minZ shr 4)..(maxZ shr 4)) for (sectionX in (minX shr 4)..(maxX shr 4)) {
				val lowX = maxOf(sectionX shl 4, minX)
				val lowY = maxOf(sectionY shl 4, minY)
				val lowZ = maxOf(sectionZ shl 4, minZ)
				val highX = minOf((sectionX shl 4) + 15, maxX)
				val highY = minOf((sectionY shl 4) + 15, maxY)
				val highZ = minOf((sectionZ shl 4) + 15, maxZ)
				if (!view.mayContainWaterWithin(lowX, lowY, lowZ, highX, highY, highZ)) continue
				bubbly[section(lowX - minX, lowY - minY, lowZ - minZ)] = view.mayBubbleWithin(lowX, lowY, lowZ, highX, highY, highZ)
				for (y in lowY..highY) for (z in lowZ..highZ) {
					val row = ((y - minY) * SPAN + (z - minZ)) * SPAN - minX
					for (x in lowX..highX) if (view.medium(x, y, z) == Medium.WATER) {
						val index = row + x
						water[index ushr 6] = water[index ushr 6] or (1L shl index)
						any = true
					}
				}
			}
			return any
		}

		private fun sources(view: CoarseVoxelView, minX: Int, minY: Int, minZ: Int): Int {
			var size = 0
			for (word in water.indices) {
				var bits = water[word]
				while (bits != 0L) {
					val index = (word shl 6) + java.lang.Long.numberOfTrailingZeros(bits)
					bits = bits and (bits - 1)
					val x = index % SPAN
					val z = index / SPAN % SPAN
					val y = index / (SPAN * SPAN)
					val enclosed = x > 0 && x < SPAN - 1 && z > 0 && z < SPAN - 1 && y < SPAN - 1 &&
							wet(index - 1) && wet(index + 1) && wet(index - SPAN) && wet(index + SPAN) && wet(index + SPAN * SPAN)
					if (enclosed && !bubbly[section(x, y, z)]) continue
					if (!WaterCells.airSource(view, minX + x, minY + y, minZ + z)) continue
					reached[word] = reached[word] or (1L shl index)
					if (size == frontier.size) frontier = frontier.copyOf(size * 2)
					frontier[size++] = index
				}
			}
			return size
		}

		private fun spread(index: Int, grown: Int): Int {
			val word = index ushr 6
			val mask = 1L shl index
			if (water[word] and mask == 0L || reached[word] and mask != 0L) return grown
			reached[word] = reached[word] or mask
			if (grown == next.size) next = next.copyOf(grown * 2)
			next[grown] = index
			return grown + 1
		}

		private fun core(): LongArray {
			val bits = LongArray(TILE * TILE * TILE / 64)
			for (y in 0 until TILE) for (z in 0 until TILE) {
				val from = ((y + REACH) * SPAN + z + REACH) * SPAN + REACH
				val to = ((y shl TILE_BITS) or z) shl TILE_BITS
				for (x in 0 until TILE) {
					val index = from + x
					if (reached[index ushr 6] and (1L shl index) != 0L) bits[(to + x) ushr 6] = bits[(to + x) ushr 6] or (1L shl (to + x))
				}
			}
			return bits
		}

		private fun wet(index: Int): Boolean = water[index ushr 6] and (1L shl index) != 0L

		private fun section(x: Int, y: Int, z: Int): Int = ((y shr 4) * SECTIONS + (z shr 4)) * SECTIONS + (x shr 4)
	}

	companion object {
		const val REACH = WaterCells.AIR_REACH_BLOCKS
		private const val TILE_BITS = 6
		private const val TILE = 1 shl TILE_BITS
		private const val TILE_MASK = TILE - 1
		private const val SPAN = TILE + 2 * REACH
		private const val WORDS = (SPAN * SPAN * SPAN + 63) / 64
		private const val SECTIONS = SPAN / 16 + 2
		private const val HALO = REACH + 2
		private const val BUILD_AFTER = 4
		private const val FIELDS = 4
		private const val MAX_TILES = 512
		private const val KEEP_TILES = 4

		private val EMPTY = LongArray(TILE * TILE * TILE / 64)

		private val FLOODS: ThreadLocal<Flood> = ThreadLocal.withInitial(::Flood)

		@Volatile
		private var fields = arrayOfNulls<AirField>(0)

		fun of(view: CoarseVoxelView): AirField? {
			val revision = view.revision ?: return null
			for (field in fields) if (field != null && field.revision.get() === revision) return field
			synchronized(this) {
				for (field in fields) if (field != null && field.revision.get() === revision) return field
				val created = AirField(revision, view.journal)
				fields = (listOf(created) + fields.filter { it?.revision?.get() != null }).take(FIELDS).toTypedArray()
				return created
			}
		}
	}
}
