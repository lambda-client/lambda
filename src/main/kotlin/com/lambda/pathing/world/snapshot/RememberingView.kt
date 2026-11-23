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

package com.lambda.pathing.world.snapshot

import com.lambda.pathing.core.CellBox
import com.lambda.pathing.core.Stance
import com.lambda.pathing.world.RememberedTerrain
import com.lambda.pathing.world.SECTION_CELL_COUNT
import net.minecraft.util.math.ChunkSectionPos
import java.util.concurrent.ConcurrentHashMap

internal class RememberingView(
	environment: SectionVoxelView,
	private val remembered: (Long) -> ImmutableSnapshotSection?,
	private val loaded: (Int, Int) -> Boolean,
) : SectionVoxelView(environment.bounds, environment.storeRef, environment.defaultBlock), RememberedTerrain {
	@Volatile
	private var forgotten = false

	private val recalled = ConcurrentHashMap.newKeySet<Long>()

	@Volatile
	private var epoch = Any()

	@Volatile
	private var epochRevision: Pair<Any, Any>? = null

	override val revision: Any
		get() {
			val current = store.revision
			val stamp = epoch
			epochRevision?.takeIf { it.first === current && it.second === stamp }?.let { return it }
			return (current to stamp).also { epochRevision = it }
		}

	override fun differences(arrived: CellBox): List<CellBox> {
		if (forgotten || recalled.isEmpty()) return emptyList()
		val changes = ArrayList<CellBox>()
		for (sx in (arrived.xs.first shr 4)..(arrived.xs.last shr 4)) for (sz in (arrived.zs.first shr 4)..(arrived.zs.last shr 4)) {
			for (sy in (maxOf(arrived.ys.first, bounds.minY) shr 4)..(minOf(arrived.ys.last, bounds.maxY) shr 4)) {
				val key = ChunkSectionPos.asLong(sx, sy, sz)
				if (key !in recalled) continue
				val memory = remembered(key) ?: continue
				val real = store[key] ?: continue
				var low = SECTION_CELL_COUNT
				var minX = 15
				var minZ = 15
				var maxX = 0
				var maxZ = 0
				var high = -1
				memory.forEachDifference(real) { index ->
					if (low == SECTION_CELL_COUNT) low = index
					high = index
					minX = minOf(minX, index and 15)
					maxX = maxOf(maxX, index and 15)
					minZ = minOf(minZ, (index ushr 4) and 15)
					maxZ = maxOf(maxZ, (index ushr 4) and 15)
				}
				if (high < 0) continue
				changes += CellBox(
					(sx shl 4) + minX..(sx shl 4) + maxX,
					(sy shl 4) + (low ushr 8)..(sy shl 4) + (high ushr 8),
					(sz shl 4) + minZ..(sz shl 4) + maxZ,
				)
			}
		}
		return changes
	}

	override fun recall(around: Stance): List<CellBox> {
		if (forgotten) return emptyList()
		val boxes = ArrayList<CellBox>()
		for (sx in (around.x shr 4) - RECALL_CHUNKS..(around.x shr 4) + RECALL_CHUNKS) {
			for (sz in (around.z shr 4) - RECALL_CHUNKS..(around.z shr 4) + RECALL_CHUNKS) {
				if (loaded(sx, sz)) continue
				for (sy in (around.y shr 4) - 1..(around.y shr 4) + 1) {
					val key = ChunkSectionPos.asLong(sx, sy, sz)
					if (store.isKnown(key) || key in recalled || remembered(key) == null || !recalled.add(key)) continue
					boxes += CellBox((sx shl 4)..(sx shl 4) + 15, (sy shl 4)..(sy shl 4) + 15, (sz shl 4)..(sz shl 4) + 15)
				}
			}
		}
		val journal = store.journal
		if (journal == null) {
			if (boxes.isNotEmpty()) epoch = Any()
		} else for (box in boxes) journal.record(box)
		return boxes
	}

	override fun forget(): Boolean {
		if (forgotten || recalled.all(store::isKnown)) return false
		forgotten = true
		val journal = store.journal
		if (journal == null) epoch = Any() else for (key in recalled) {
			if (store.isKnown(key)) continue
			val x = ChunkSectionPos.unpackX(key) shl 4
			val y = ChunkSectionPos.unpackY(key) shl 4
			val z = ChunkSectionPos.unpackZ(key) shl 4
			journal.record(x, y, z, x + 15, y + 15, z + 15)
		}
		return true
	}

	override fun forEachKnownSection(action: (Long) -> Unit) {
		store.forEachKnownKey(action)
		if (!forgotten) recalled.forEach { key -> if (!store.isKnown(key)) action(key) }
	}

	override fun knows(key: Long): Boolean = store.isKnown(key) || !forgotten && key in recalled

	override fun sectionAt(key: Long): ImmutableSnapshotSection? = store[key] ?: if (forgotten || key !in recalled) null else remembered(key)

	private companion object {
		const val RECALL_CHUNKS = 2
	}
}
