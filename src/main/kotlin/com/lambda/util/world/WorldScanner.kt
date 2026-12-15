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

package com.lambda.util.world

import com.lambda.Lambda.mc
import com.lambda.context.SafeContext
import com.lambda.event.Muteable
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listenConcurrently
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import net.minecraft.block.BlockState
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkPos
import net.minecraft.util.math.ChunkSectionPos
import net.minecraft.util.math.Direction
import net.minecraft.world.chunk.WorldChunk
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val DEFAULT_SCANS_PER_TICK = 256
private const val SECTION_SIZE = 16

class WorldScanner<T : Any>(
	private val unit: ScanUnit = ScanUnit.Section,
	private val neighborUpdates: Boolean = false,
	private val neighborLoads: Boolean = false,
	private val scansPerTick: () -> Int = { DEFAULT_SCANS_PER_TICK },
	private val muted: () -> Boolean = { false },
	private val isRelevant: (oldState: BlockState, newState: BlockState) -> Boolean = { _, _ -> true },
	private val onUpdate: (key: Long, result: T) -> Unit = { _, _ -> },
	private val onRemove: (key: Long, result: T) -> Unit = { _, _ -> },
	private val scan: SafeContext.(ScanRegion) -> T?
) : Muteable {
	private val storedResults = ConcurrentHashMap<Long, T>()
	private val dirtyKeys = ConcurrentHashMap.newKeySet<Long>()
	private val activeKeys = ConcurrentHashMap.newKeySet<Long>()
	private val generation = AtomicInteger()

	private var wasMuted = false

	override val isMuted get() = muted()

	val results: Map<Long, T> get() = storedResults

	init {
		listenUnsafe<WorldEvent.BlockUpdate.Client>(alwaysListen = true) { event ->
			if (!isRelevant(event.oldState, event.newState)) return@listenUnsafe
			markDirty(event.pos)
			if (neighborUpdates) Direction.entries.forEach { markDirty(event.pos.offset(it)) }
		}

		listenUnsafe<WorldEvent.ChunkEvent.Load>(alwaysListen = true) { event ->
			markDirty(event.chunk)
			if (neighborLoads) Direction.Type.HORIZONTAL.forEach {
				markDirty(event.chunk.pos.x + it.offsetX, event.chunk.pos.z + it.offsetZ)
			}
		}

		listenUnsafe<WorldEvent.ChunkEvent.Unload>(alwaysListen = true) { event ->
			keysOf(event.chunk).forEach { key ->
				dirtyKeys.remove(key)
				remove(key)
			}
		}

		listenUnsafe<WorldEvent.Leave>(alwaysListen = true) { clear() }

		listenUnsafe<WorldEvent.Respawn>(alwaysListen = true) {
			clear()
			rescan()
		}

		listenUnsafe<TickEvent.Pre>(alwaysListen = true) {
			if (isMuted && !wasMuted) release()
			wasMuted = isMuted
		}

		listenConcurrently<TickEvent.Pre> {
			if (dirtyKeys.isEmpty()) return@listenConcurrently
			val origin = player.blockPos
			val sectionX = ChunkSectionPos.getSectionCoord(origin.x)
			val sectionY = ChunkSectionPos.getSectionCoord(origin.y)
			val sectionZ = ChunkSectionPos.getSectionCoord(origin.z)

			dirtyKeys
				.sortedBy { key -> unit.distance(key, sectionX, sectionY, sectionZ) }
				.take(scansPerTick())
				.forEach { key ->
					if (!activeKeys.add(key)) return@forEach
					try {
						if (dirtyKeys.remove(key)) scanKey(key)
					} finally {
						activeKeys.remove(key)
					}
				}
		}
	}

	operator fun get(key: Long) = storedResults[key]

	operator fun get(
		sectionX: Int,
		sectionY: Int,
		sectionZ: Int
	) = storedResults[unit.key(sectionX, sectionY, sectionZ)]

	fun keyOf(pos: BlockPos) =
		unit.key(
			ChunkSectionPos.getSectionCoord(pos.x),
			ChunkSectionPos.getSectionCoord(pos.y),
			ChunkSectionPos.getSectionCoord(pos.z)
		)

	fun markDirty(pos: BlockPos) {
		dirtyKeys.add(keyOf(pos))
	}

	fun markDirty(chunk: WorldChunk) {
		dirtyKeys.addAll(keysOf(chunk))
	}

	fun markDirty(chunkX: Int, chunkZ: Int) {
		mc.world?.chunkManager?.getWorldChunk(chunkX, chunkZ)?.let { markDirty(it) }
	}

	fun rescan() {
		val chunks = mc.world?.chunkManager?.chunks?.chunks ?: return
		(0 until chunks.length()).forEach { index ->
			chunks.get(index)?.let { markDirty(it) }
		}
	}

	fun clear() {
		generation.incrementAndGet()
		dirtyKeys.clear()
		storedResults.keys.toList().forEach { remove(it) }
	}

	private fun release() {
		generation.incrementAndGet()
		val keys = storedResults.keys.toList()
		dirtyKeys.addAll(keys)
		keys.forEach { remove(it) }
	}

	private fun keysOf(chunk: WorldChunk) =
		when (unit) {
			ScanUnit.Chunk -> listOf(unit.key(chunk.pos.x, 0, chunk.pos.z))
			ScanUnit.Section -> {
				chunk.sectionArray.indices.map {
					unit.key(
						chunk.pos.x,
						chunk.sectionIndexToCoord(it),
						chunk.pos.z
					)
				}
			}
		}

	private fun remove(key: Long) {
		storedResults.remove(key)?.let { onRemove(key, it) }
	}

	private fun SafeContext.regionOf(key: Long): ScanRegion? {
		val chunk = world.chunkManager.getWorldChunk(unit.chunkX(key), unit.chunkZ(key)) ?: return null
		return when (unit) {
			ScanUnit.Chunk -> ScanRegion(key, chunk, chunk.bottomY, chunk.bottomY + chunk.height - 1)
			ScanUnit.Section -> {
				val sectionY = ChunkSectionPos.unpackY(key)
				if (chunk.sectionCoordToIndex(sectionY) !in chunk.sectionArray.indices) return null
				ScanRegion(key, chunk, sectionY shl 4, (sectionY shl 4) + SECTION_SIZE - 1)
			}
		}
	}

	private fun SafeContext.scanKey(key: Long) {
		val startGeneration = generation.get()
		val region = regionOf(key) ?: return
		val result = scan(region)

		if (startGeneration != generation.get()) {
			dirtyKeys.add(key)
			return
		}
		if (world.chunkManager.getWorldChunk(unit.chunkX(key), unit.chunkZ(key)) !== region.chunk) return
		if (result == null) return remove(key)

		storedResults[key] = result
		onUpdate(key, result)
	}
}


enum class ScanUnit {
	Chunk {
		override fun key(sectionX: Int, sectionY: Int, sectionZ: Int) = ChunkPos.toLong(sectionX, sectionZ)
		override fun chunkX(key: Long) = ChunkPos.getPackedX(key)
		override fun chunkZ(key: Long) = ChunkPos.getPackedZ(key)
		override fun distance(key: Long, sectionX: Int, sectionY: Int, sectionZ: Int): Int {
			val x = chunkX(key) - sectionX
			val z = chunkZ(key) - sectionZ
			return (x * x) + (z * z)
		}
	},
	Section {
		override fun key(sectionX: Int, sectionY: Int, sectionZ: Int) = ChunkSectionPos.asLong(sectionX, sectionY, sectionZ)
		override fun chunkX(key: Long) = ChunkSectionPos.unpackX(key)
		override fun chunkZ(key: Long) = ChunkSectionPos.unpackZ(key)
		override fun distance(key: Long, sectionX: Int, sectionY: Int, sectionZ: Int): Int {
			val x = chunkX(key) - sectionX
			val y = ChunkSectionPos.unpackY(key) - sectionY
			val z = chunkZ(key) - sectionZ
			return (x * x) + (y * y) + (z * z)
		}
	};

	abstract fun key(sectionX: Int, sectionY: Int, sectionZ: Int): Long
	abstract fun chunkX(key: Long): Int
	abstract fun chunkZ(key: Long): Int
	abstract fun distance(key: Long, sectionX: Int, sectionY: Int, sectionZ: Int): Int
}

class ScanRegion(val key: Long, val chunk: WorldChunk, val minY: Int, val maxY: Int) {
	val minX get() = chunk.pos.startX
	val minZ get() = chunk.pos.startZ

	inline fun forEachPos(action: (x: Int, y: Int, z: Int) -> Unit) {
		(minX until minX + 16).forEach { x ->
			(minZ until minZ + 16).forEach { z ->
				(minY..maxY).forEach { y -> action(x, y, z) }
			}
		}
	}

	inline fun forEachState(action: (x: Int, y: Int, z: Int, state: BlockState) -> Unit) {
		(chunk.getSectionIndex(minY)..chunk.getSectionIndex(maxY)).forEach { index ->
			val section = chunk.sectionArray[index]
			if (section.isEmpty) return@forEach
			val sectionMinY = chunk.sectionIndexToCoord(index) shl 4

			(maxOf(minY, sectionMinY)..minOf(maxY, sectionMinY + 15)).forEach { y ->
				(0 until 16).forEach { z ->
					(0 until 16).forEach { x ->
						action(minX + x, y, minZ + z, section.getBlockState(x, y and 15, z))
					}
				}
			}
		}
	}
}
