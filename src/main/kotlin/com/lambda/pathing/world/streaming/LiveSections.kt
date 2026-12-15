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

package com.lambda.pathing.world.streaming

import com.lambda.Lambda
import com.lambda.pathing.core.PathingChunk
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.world.PinnedChanges
import com.lambda.pathing.world.TerrainChanges
import com.lambda.pathing.world.TerrainJournal
import com.lambda.pathing.world.block.BlockPhysicsTable
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import com.lambda.pathing.world.snapshot.SectionSource
import com.lambda.pathing.world.snapshot.SectionStore
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.ChunkSectionPos
import org.apache.logging.log4j.LogManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReferenceArray

private val LOG = LogManager.getLogger(Lambda.SYMBOL)

internal class LiveSections(
	private val source: TerrainSource,
	private val table: BlockPhysicsTable,
	bounds: SimulationSnapshotBounds,
	private val onDerived: (Long) -> Unit = {},
) : SectionSource {
	private class Region {
		val slots = AtomicReferenceArray<Any?>(SectionStore.REGION_SLOTS)
		val epochs = AtomicIntegerArray(SectionStore.REGION_SLOTS)
	}

	class ChunkReload(val cells: List<VoxelPos>, val whole: Boolean)

	@Volatile
	private var regions = Long2ObjectOpenHashMap<Region>()
	private val derivedSections = AtomicInteger()
	private val deriveNanos = AtomicLong()
	private val failedDerivations = AtomicLong()
	private val seenFlags = AtomicInteger()

	@Volatile
	private var flagsScanned = false

	private val minSectionY = bounds.minY shr 4
	private val maxSectionY = bounds.maxY shr 4

	override val journal = TerrainJournal()

	override val revision: Any = Any()

	override val size: Int get() = derivedSections.get()

	val deriveMillis: Long get() = deriveNanos.get() / 1_000_000L

	val failures: Long get() = failedDerivations.get()

	override operator fun get(key: Long): ImmutableSnapshotSection? {
		val region = regions.get(SectionStore.regionOf(key))
		if (region != null) {
			val slot = region.slots.get(SectionStore.slotOf(key))
			if (slot is ImmutableSnapshotSection) return slot
			if (slot === MISSING) return null
		}
		return derive(key)
	}

	override fun isKnown(key: Long): Boolean {
		val region = regions.get(SectionStore.regionOf(key))
		if (region != null) {
			val slot = region.slots.get(SectionStore.slotOf(key))
			if (slot is ImmutableSnapshotSection) return true
			if (slot === MISSING) return false
		}
		return source.isReadable(ChunkSectionPos.unpackX(key), ChunkSectionPos.unpackZ(key))
	}

	fun isDerived(key: Long): Boolean = regions.get(SectionStore.regionOf(key))?.slots?.get(SectionStore.slotOf(key)) is ImmutableSnapshotSection

	private fun derive(key: Long): ImmutableSnapshotSection? {
		val region = region(key)
		val slot = SectionStore.slotOf(key)
		repeat(DERIVE_ATTEMPTS) {
			val epoch = region.epochs.get(slot)
			val started = System.nanoTime()
			val fresh = try {
				source.derive(key, table)
			} catch (failure: RuntimeException) {
				if (failedDerivations.incrementAndGet() <= LOGGED_FAILURES) {
					LOG.warn("Reading section ({}, {}, {}) failed; retrying", ChunkSectionPos.unpackX(key), ChunkSectionPos.unpackY(key), ChunkSectionPos.unpackZ(key), failure)
				}
				return@repeat
			}
			val installed = synchronized(region) {
				val current = region.slots.get(slot)
				when {
					current is ImmutableSnapshotSection -> return current
					region.epochs.get(slot) != epoch -> false
					fresh == null -> {
						region.slots.set(slot, MISSING)
						return null
					}
					else -> {
						region.slots.set(slot, fresh)
						true
					}
				}
			}
			if (installed) {
				derivedSections.incrementAndGet()
				deriveNanos.addAndGet(System.nanoTime() - started)
				onDerived(key)
				return fresh
			}
		}
		return null
	}

	private fun region(key: Long): Region {
		val regionKey = SectionStore.regionOf(key)
		regions.get(regionKey)?.let { return it }
		synchronized(this) {
			regions.get(regionKey)?.let { return it }
			val created = Region()
			regions = regions.clone().apply { put(regionKey, created) }
			return created
		}
	}

	fun cellChanged(x: Int, y: Int, z: Int, waterOnly: Boolean = false): Boolean {
		val key = ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4)
		val region = regions.get(SectionStore.regionOf(key)) ?: return false
		val slot = SectionStore.slotOf(key)
		val section = synchronized(region) {
			region.epochs.incrementAndGet(slot)
			region.slots.get(slot) as? ImmutableSnapshotSection
		} ?: return false
		if (waterOnly && section[x, y, z].water == null) return false
		val physics = source.physicsAt(x, y, z, table) ?: return false
		if (section[x, y, z] == physics) return false
		synchronized(region) {
			region.slots.set(slot, section.with(x, y, z, physics))
			region.epochs.incrementAndGet(slot)
		}
		mark(BlockPhysicsTable.flagsOf(physics))
		journal.record(x, y, z, x, y, z)
		onDerived(key)
		return true
	}

	fun chunkLoaded(chunkX: Int, chunkZ: Int, known: Boolean): ChunkReload {
		val cells = ArrayList<VoxelPos>()
		var whole = false
		for (sectionY in minSectionY..maxSectionY) {
			val key = ChunkSectionPos.asLong(chunkX, sectionY, chunkZ)
			val region = regions.get(SectionStore.regionOf(key)) ?: continue
			val slot = SectionStore.slotOf(key)
			val old = synchronized(region) {
				region.epochs.incrementAndGet(slot)
				val current = region.slots.get(slot)
				if (current === MISSING) region.slots.set(slot, null)
				current as? ImmutableSnapshotSection
			} ?: continue
			val fresh = source.derive(key, table) ?: continue
			val changed = IntArrayList()
			old.forEachDifference(fresh) { changed.add(it) }
			if (changed.isEmpty) continue
			synchronized(region) {
				region.slots.set(slot, fresh)
				region.epochs.incrementAndGet(slot)
			}
			journal.record(chunkX shl 4, sectionY shl 4, chunkZ shl 4, (chunkX shl 4) + 15, (sectionY shl 4) + 15, (chunkZ shl 4) + 15)
			onDerived(key)
			if (whole || changed.size > MAX_RELOAD_CELLS) {
				whole = true
				continue
			}
			for (index in 0 until changed.size) {
				val cell = changed.getInt(index)
				cells += VoxelPos((chunkX shl 4) + (cell and 15), (sectionY shl 4) + (cell ushr 8), (chunkZ shl 4) + ((cell ushr 4) and 15))
			}
		}
		if (!known) journal.record(chunkX shl 4, minSectionY shl 4, chunkZ shl 4, (chunkX shl 4) + 15, (maxSectionY shl 4) + 15, (chunkZ shl 4) + 15)
		mark(source.chunkFlags(chunkX, chunkZ, table))
		return ChunkReload(cells, whole)
	}

	fun borderRefreshed(chunkX: Int, chunkZ: Int, towardX: Int, towardZ: Int): List<VoxelPos> {
		val cells = ArrayList<VoxelPos>()
		if (!source.isReadable(chunkX, chunkZ)) return cells
		val baseX = chunkX shl 4
		val baseZ = chunkZ shl 4
		val lowX = if (towardX > 0) baseX + 15 else baseX
		val highX = if (towardX < 0) baseX else baseX + 15
		val lowZ = if (towardZ > 0) baseZ + 15 else baseZ
		val highZ = if (towardZ < 0) baseZ else baseZ + 15
		val read = source.physicsReader(table)
		for (sectionY in minSectionY..maxSectionY) {
			val key = ChunkSectionPos.asLong(chunkX, sectionY, chunkZ)
			val region = regions.get(SectionStore.regionOf(key)) ?: continue
			val slot = SectionStore.slotOf(key)
			val old = synchronized(region) {
				region.epochs.incrementAndGet(slot)
				region.slots.get(slot) as? ImmutableSnapshotSection
			} ?: continue
			if (old.flags and BlockPhysicsTable.WATER == 0) continue
			val baseY = sectionY shl 4
			var fresh = old
			for (y in baseY..baseY + 15) for (z in lowZ..highZ) for (x in lowX..highX) {
				val baked = old[x, y, z]
				if (baked.water == null) continue
				val physics = read(x, y, z) ?: continue
				if (physics == baked) continue
				fresh = fresh.with(x, y, z, physics)
				cells += VoxelPos(x, y, z)
			}
			if (fresh === old) continue
			synchronized(region) {
				region.slots.set(slot, fresh)
				region.epochs.incrementAndGet(slot)
			}
			journal.record(lowX, baseY, lowZ, highX, baseY + 15, highZ)
			onDerived(key)
		}
		return cells
	}

	fun chunkForgotten(chunkX: Int, chunkZ: Int) {
		for (sectionY in minSectionY..maxSectionY) {
			val key = ChunkSectionPos.asLong(chunkX, sectionY, chunkZ)
			val region = regions.get(SectionStore.regionOf(key)) ?: continue
			synchronized(region) { region.epochs.incrementAndGet(SectionStore.slotOf(key)) }
		}
		journal.record(chunkX shl 4, minSectionY shl 4, chunkZ shl 4, (chunkX shl 4) + 15, (maxSectionY shl 4) + 15, (chunkZ shl 4) + 15)
	}

	fun chunkDropped(chunkX: Int, chunkZ: Int) {
		for (sectionY in minSectionY..maxSectionY) {
			val key = ChunkSectionPos.asLong(chunkX, sectionY, chunkZ)
			val region = regions.get(SectionStore.regionOf(key)) ?: continue
			val slot = SectionStore.slotOf(key)
			synchronized(region) {
				region.epochs.incrementAndGet(slot)
				if (region.slots.getAndSet(slot, null) is ImmutableSnapshotSection) derivedSections.decrementAndGet()
			}
		}
		journal.record(chunkX shl 4, minSectionY shl 4, chunkZ shl 4, (chunkX shl 4) + 15, (maxSectionY shl 4) + 15, (chunkZ shl 4) + 15)
	}

	fun rescanFlags() = synchronized(this) {
		seenFlags.set(0)
		flagsScanned = false
	}

	private fun mark(found: Int) {
		if (found and seenFlags.get().inv() != 0) seenFlags.getAndUpdate { it or found }
	}

	private fun scannedFlags(): Int {
		if (!flagsScanned) synchronized(this) {
			if (!flagsScanned) {
				source.forEachReadableChunk { chunkX, chunkZ -> mark(source.chunkFlags(chunkX, chunkZ, table)) }
				forEachSection { _, section -> mark(section.flags) }
				flagsScanned = true
			}
		}
		return seenFlags.get()
	}

	override val flags: Int get() = scannedFlags()

	override val mayToggle: Boolean get() = table.hazards.openDoors

	override fun anyWithin(mask: Int, minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean {
		if (scannedFlags() and mask == 0) return false
		val lowY = maxOf(minY shr 4, minSectionY)
		val highY = minOf(maxY shr 4, maxSectionY)
		for (x in (minX shr 4)..(maxX shr 4)) for (z in (minZ shr 4)..(maxZ shr 4)) for (y in lowY..highY) {
			val section = get(ChunkSectionPos.asLong(x, y, z)) ?: continue
			if (section.flags and mask != 0) return true
		}
		return false
	}


	override fun forEachKnownKey(action: (Long) -> Unit) {
		val seen = LongOpenHashSet()
		forEachSection { key, _ ->
			seen.add(key)
			action(key)
		}
		source.forEachReadableChunk { chunkX, chunkZ ->
			for (sectionY in minSectionY..maxSectionY) {
				val key = ChunkSectionPos.asLong(chunkX, sectionY, chunkZ)
				if (seen.add(key)) action(key)
			}
		}
	}

	override fun forEachSection(action: (Long, ImmutableSnapshotSection) -> Unit) {
		val entries = regions.long2ObjectEntrySet().fastIterator()
		while (entries.hasNext()) {
			val entry = entries.next()
			val slots = entry.value.slots
			for (slot in 0 until slots.length()) {
				val section = slots.get(slot) as? ImmutableSnapshotSection ?: continue
				action(SectionStore.keyOf(entry.longKey, slot), section)
			}
		}
	}

	fun pinned(): Pinned = Pinned()

	inner class Pinned internal constructor() : SectionSource {
		private inner class Frozen {
			val version = this@LiveSections.journal.version
			val readable = LongOpenHashSet().also { chunks -> source.forEachReadableChunk { chunkX, chunkZ -> chunks.add(PathingChunk.key(chunkX, chunkZ)) } }
			val regions = Long2ObjectOpenHashMap<AtomicReferenceArray<Any?>>(this@LiveSections.regions.size).also { copy ->
				val entries = this@LiveSections.regions.long2ObjectEntrySet().fastIterator()
				while (entries.hasNext()) {
					val entry = entries.next()
					val slots = entry.value.slots
					copy.put(entry.longKey, AtomicReferenceArray<Any?>(slots.length()).also { frozen -> for (slot in 0 until slots.length()) frozen.set(slot, slots.get(slot)) })
				}
				val chunks = readable.iterator()
				while (chunks.hasNext()) {
					val chunk = chunks.nextLong()
					for (sectionY in minSectionY..maxSectionY) {
						val region = SectionStore.regionOf(ChunkSectionPos.asLong(chunk.toInt(), sectionY, (chunk ushr 32).toInt()))
						if (!copy.containsKey(region)) copy.put(region, AtomicReferenceArray<Any?>(SectionStore.REGION_SLOTS))
					}
				}
			}
			val adopted = ConcurrentHashMap<Long, ImmutableSnapshotSection>()
			val flags = scannedFlags()

			fun slot(key: Long): Any? {
				val slots = regions.get(SectionStore.regionOf(key)) ?: return adopted[key]
				return slots.get(SectionStore.slotOf(key))
			}

			fun adopt(key: Long, section: ImmutableSnapshotSection): ImmutableSnapshotSection {
				val slots = regions.get(SectionStore.regionOf(key)) ?: return adopted.putIfAbsent(key, section) ?: section
				val slot = SectionStore.slotOf(key)
				return if (slots.compareAndSet(slot, null, section)) section else slots.get(slot) as? ImmutableSnapshotSection ?: section
			}

			fun readable(key: Long): Boolean = readable.contains(PathingChunk.key(ChunkSectionPos.unpackX(key), ChunkSectionPos.unpackZ(key)))
		}

		@Volatile
		private var frozen = Frozen()

		@Volatile
		private var epoch: Any = this@LiveSections.revision

		private val changes = PinnedChanges(this@LiveSections.journal, frozen.version)

		fun advance() {
			if (this@LiveSections.journal.version == frozen.version) return
			val fresh = Frozen()
			frozen = fresh
			if (!changes.pinAt(fresh.version)) epoch = Any()
		}

		override fun get(key: Long): ImmutableSnapshotSection? {
			val pinned = frozen
			val slot = pinned.slot(key)
			if (slot is ImmutableSnapshotSection) return slot
			if (slot === MISSING || !pinned.readable(key)) return null
			return this@LiveSections[key]?.let { pinned.adopt(key, it) }
		}

		override fun isKnown(key: Long): Boolean {
			val pinned = frozen
			val slot = pinned.slot(key)
			if (slot is ImmutableSnapshotSection) return true
			if (slot === MISSING) return false
			return pinned.readable(key)
		}

		override val revision: Any get() = epoch

		override val journal: TerrainChanges get() = changes

		override val size: Int get() = this@LiveSections.size

		override val flags: Int get() = frozen.flags

		override val mayToggle: Boolean get() = this@LiveSections.mayToggle

		override fun anyWithin(mask: Int, minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean {
			if (frozen.flags and mask == 0) return false
			val lowY = maxOf(minY shr 4, minSectionY)
			val highY = minOf(maxY shr 4, maxSectionY)
			for (x in (minX shr 4)..(maxX shr 4)) for (z in (minZ shr 4)..(maxZ shr 4)) for (y in lowY..highY) {
				val section = get(ChunkSectionPos.asLong(x, y, z)) ?: continue
				if (section.flags and mask != 0) return true
			}
			return false
		}

		override fun forEachKnownKey(action: (Long) -> Unit) {
			val pinned = frozen
			val seen = LongOpenHashSet()
			forEachSection { key, _ ->
				seen.add(key)
				action(key)
			}
			val chunks = pinned.readable.iterator()
			while (chunks.hasNext()) {
				val chunk = chunks.nextLong()
				for (sectionY in minSectionY..maxSectionY) {
					val key = ChunkSectionPos.asLong(chunk.toInt(), sectionY, (chunk ushr 32).toInt())
					if (seen.add(key)) action(key)
				}
			}
		}

		override fun forEachSection(action: (Long, ImmutableSnapshotSection) -> Unit) {
			val pinned = frozen
			val entries = pinned.regions.long2ObjectEntrySet().fastIterator()
			while (entries.hasNext()) {
				val entry = entries.next()
				val slots = entry.value
				for (slot in 0 until slots.length()) {
					val section = slots.get(slot) as? ImmutableSnapshotSection ?: continue
					action(SectionStore.keyOf(entry.longKey, slot), section)
				}
			}
			for ((key, section) in pinned.adopted) action(key, section)
		}
	}

	private companion object {
		val MISSING = Any()
		const val DERIVE_ATTEMPTS = 4
		const val LOGGED_FAILURES = 8
		const val MAX_RELOAD_CELLS = 256
	}
}
