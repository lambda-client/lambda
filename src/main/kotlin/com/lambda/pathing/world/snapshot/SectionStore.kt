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

import com.lambda.pathing.world.TerrainJournal
import it.unimi.dsi.fastutil.longs.Long2ObjectMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongCollection
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.ChunkSectionPos

internal class SectionStore private constructor(
	private val regions: Long2ObjectOpenHashMap<Array<ImmutableSnapshotSection?>>,
	override val size: Int,
	private val flagged: IntArray,
) : SectionSource {
	override operator fun get(key: Long): ImmutableSnapshotSection? = regions.get(regionOf(key))?.get(slotOf(key))

	override fun isKnown(key: Long): Boolean = get(key) != null

	override val revision: Any get() = this

	override val journal: TerrainJournal? get() = null

	override val flags: Int = flagged.indices.fold(0) { flags, bit -> if (flagged[bit] > 0) flags or (1 shl bit) else flags }

	override val mayToggle: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
		var toggling = false
		forEach { _, section -> if (section.toggling) toggling = true }
		toggling
	}

	override fun forEachKnownKey(action: (Long) -> Unit) = forEach { key, _ -> action(key) }

	override fun forEachSection(action: (Long, ImmutableSnapshotSection) -> Unit) = forEach(action)

	override fun anyWithin(mask: Int, minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean {
		if (flags and mask == 0) return false
		for (x in (minX shr 4)..(maxX shr 4)) for (z in (minZ shr 4)..(maxZ shr 4)) for (y in (minY shr 4)..(maxY shr 4)) {
			val section = get(ChunkSectionPos.asLong(x, y, z)) ?: continue
			if (section.flags and mask != 0) return true
		}
		return false
	}

	fun with(key: Long, section: ImmutableSnapshotSection): SectionStore =
		with(Long2ObjectOpenHashMap<ImmutableSnapshotSection>(1).apply { put(key, section) })

	fun with(sections: Long2ObjectMap<ImmutableSnapshotSection>): SectionStore {
		if (sections.isEmpty()) return this
		val copy = regions.clone()
		val copied = LongOpenHashSet()
		var size = size
		val flagged = flagged.copyOf()
		val iterator = sections.long2ObjectEntrySet().iterator()
		while (iterator.hasNext()) {
			val entry = iterator.next()
			val regionKey = regionOf(entry.longKey)
			val region = if (copied.add(regionKey)) {
				(copy.get(regionKey)?.copyOf() ?: arrayOfNulls<ImmutableSnapshotSection>(REGION_SLOTS)).also { copy.put(regionKey, it) }
			} else copy.get(regionKey)!!
			val slot = slotOf(entry.longKey)
			val replaced = region[slot]
			region[slot] = entry.value
			if (replaced == null) size++ else count(flagged, replaced, -1)
			count(flagged, entry.value, 1)
		}
		return SectionStore(copy, size, flagged)
	}

	fun without(keys: LongCollection): SectionStore {
		if (keys.isEmpty()) return this
		val copy = regions.clone()
		val copied = LongOpenHashSet()
		var size = size
		val flagged = flagged.copyOf()
		val iterator = keys.iterator()
		while (iterator.hasNext()) {
			val key = iterator.nextLong()
			val regionKey = regionOf(key)
			val existing = copy.get(regionKey) ?: continue
			val region = if (copied.add(regionKey)) existing.copyOf().also { copy.put(regionKey, it) } else existing
			val slot = slotOf(key)
			val removed = region[slot] ?: continue
			region[slot] = null
			size--
			count(flagged, removed, -1)
		}
		val emptied = copied.iterator()
		while (emptied.hasNext()) {
			val regionKey = emptied.nextLong()
			if (copy.get(regionKey)?.all { it == null } == true) copy.remove(regionKey)
		}
		return SectionStore(copy, size, flagged)
	}

	inline fun forEach(action: (key: Long, section: ImmutableSnapshotSection) -> Unit) {
		val iterator = regionEntries().fastIterator()
		while (iterator.hasNext()) {
			val entry = iterator.next()
			val region = entry.value
			for (slot in region.indices) {
				val section = region[slot] ?: continue
				action(keyOf(entry.longKey, slot), section)
			}
		}
	}

	@PublishedApi
	internal fun regionEntries() = regions.long2ObjectEntrySet()

	companion object {
		private const val X_SHIFT = 42

		private const val Z_SHIFT = 20

		const val REGION_SLOTS = 128

		private const val REGION_MASK = ((3L shl X_SHIFT) or (3L shl Z_SHIFT) or 7L).inv()

		val EMPTY = SectionStore(Long2ObjectOpenHashMap(), 0, IntArray(Int.SIZE_BITS))

		fun of(sections: Map<Long, ImmutableSnapshotSection>): SectionStore =
			EMPTY.with(Long2ObjectOpenHashMap<ImmutableSnapshotSection>(sections.size).also { it.putAll(sections) })

		fun regionOf(key: Long): Long = key and REGION_MASK

		fun slotOf(key: Long): Int = (((key ushr X_SHIFT) and 3L) or (((key ushr Z_SHIFT) and 3L) shl 2) or ((key and 7L) shl 4)).toInt()

		@PublishedApi
		internal fun keyOf(region: Long, slot: Int): Long =
			region or ((slot and 3).toLong() shl X_SHIFT) or (((slot ushr 2) and 3).toLong() shl Z_SHIFT) or (slot ushr 4).toLong()

		private fun count(flagged: IntArray, section: ImmutableSnapshotSection, change: Int) {
			var remaining = section.flags
			while (remaining != 0) {
				flagged[Integer.numberOfTrailingZeros(remaining)] += change
				remaining = remaining and remaining - 1
			}
		}
	}
}
