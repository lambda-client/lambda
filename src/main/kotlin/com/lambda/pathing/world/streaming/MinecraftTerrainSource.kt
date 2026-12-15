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

import com.lambda.pathing.physics.EntityBodies
import com.lambda.pathing.physics.live.pushingEntities
import com.lambda.pathing.core.PathingChunk
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.world.block.BlockPhysicsTable
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import com.lambda.pathing.world.snapshot.SectionDerivation
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet
import net.minecraft.block.Block
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.block.entity.BlockEntity
import net.minecraft.client.MinecraftClient
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.client.world.ClientWorld
import net.minecraft.fluid.FluidState
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkSectionPos
import net.minecraft.world.BlockView
import net.minecraft.world.chunk.ChunkSection
import net.minecraft.world.chunk.ChunkStatus
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

internal class MinecraftTerrainSource(
	private val world: ClientWorld,
	private val player: ClientPlayerEntity,
	private val detachedCapacity: Int = DETACHED_CHUNKS,
	private val searchDistance: Int = Int.MAX_VALUE,
	startDistance: Int = searchDistance,
) : TerrainSource {
	@Volatile
	private var radius = startDistance.coerceIn(1, searchDistance)

	private val chunkManager = world.chunkManager
	private val bottomSection = world.bottomSectionCoord
	private var bodies = EntityBodies.NONE

	@Volatile
	private var detached = Long2ObjectOpenHashMap<Array<ChunkSection>>()
	private val detachOrder = LongLinkedOpenHashSet()
	private val admitted: MutableSet<Long> = ConcurrentHashMap.newKeySet()
	private val fingerprints = Long2LongOpenHashMap()
	private var admittedX = Int.MIN_VALUE
	private var admittedZ = Int.MIN_VALUE
	private var admittedRadius = Int.MIN_VALUE

	init {
		forEachLiveChunk { chunkX, chunkZ -> if (mayLoad(chunkX, chunkZ)) admitted.add(PathingChunk.key(chunkX, chunkZ)) }
	}

	private fun sections(chunkX: Int, chunkZ: Int): Array<ChunkSection>? {
		val key = PathingChunk.key(chunkX, chunkZ)
		if (key in admitted) chunkManager.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)?.sectionArray?.let { return it }
		return detached.get(key)
	}

	override fun isReadable(chunkX: Int, chunkZ: Int): Boolean = sections(chunkX, chunkZ) != null

	override fun growAdmission(): Boolean {
		if (admissionComplete) return false
		radius = minOf(radius * 2, searchDistance)
		return true
	}

	override fun restartAdmission(radius: Int) {
		this.radius = radius.coerceIn(1, searchDistance)
		admittedRadius = Int.MIN_VALUE
	}

	override val admissionComplete: Boolean get() = radius >= minOf(searchDistance, viewDistance)

	override fun mayLoad(chunkX: Int, chunkZ: Int): Boolean {
		val radius = minOf(radius, viewDistance)
		val dx = maxOf(0, abs(chunkX - playerChunkX) - Vanilla.CHUNK_FILTER_EDGE_MARGIN).toLong()
		val dz = maxOf(0, abs(chunkZ - playerChunkZ) - Vanilla.CHUNK_FILTER_EDGE_MARGIN).toLong()
		return dx * dx + dz * dz < radius.toLong() * radius
	}

	override fun admits(chunkX: Int, chunkZ: Int): Boolean = PathingChunk.key(chunkX, chunkZ) in admitted || mayLoad(chunkX, chunkZ)

	override fun forgetBeyondLive(): LongArray {
		val forgotten = LongArrayList()
		val keys = detached.keys.iterator()
		while (keys.hasNext()) forgotten.add(keys.nextLong())
		detached = Long2ObjectOpenHashMap()
		detachOrder.clear()
		for (key in admitted.toList()) if (!mayLoad(key.toInt(), (key ushr 32).toInt())) {
			admitted.remove(key)
			forgotten.add(key)
		}
		for (index in 0 until forgotten.size) fingerprints.remove(forgotten.getLong(index))
		admittedRadius = Int.MIN_VALUE
		return forgotten.toLongArray()
	}

	override fun admissions(admit: (chunkX: Int, chunkZ: Int) -> Unit) {
		val radius = minOf(radius, viewDistance)
		val centerX = playerChunkX
		val centerZ = playerChunkZ
		if (centerX == admittedX && centerZ == admittedZ && radius == admittedRadius) return
		admittedX = centerX
		admittedZ = centerZ
		admittedRadius = radius
		val reach = radius + Vanilla.CHUNK_FILTER_EDGE_MARGIN
		for (chunkX in centerX - reach..centerX + reach) for (chunkZ in centerZ - reach..centerZ + reach) {
			if (PathingChunk.key(chunkX, chunkZ) in admitted || !mayLoad(chunkX, chunkZ)) continue
			if (chunkManager.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) != null) admit(chunkX, chunkZ)
		}
	}

	override fun derive(sectionKey: Long, table: BlockPhysicsTable): ImmutableSnapshotSection? {
		val chunkX = ChunkSectionPos.unpackX(sectionKey)
		val chunkZ = ChunkSectionPos.unpackZ(sectionKey)
		val sections = sections(chunkX, chunkZ) ?: return null
		val sectionY = ChunkSectionPos.unpackY(sectionKey)
		val section = sections.getOrNull(sectionY - bottomSection) ?: return VOID
		return SectionDerivation.derive(section.blockStateContainer, table, chunkX shl 4, sectionY shl 4, chunkZ shl 4, LiveBlockView())
	}

	override fun physicsAt(x: Int, y: Int, z: Int, table: BlockPhysicsTable): SnapshotBlockPhysics? = physicsReader(table)(x, y, z)

	override fun physicsReader(table: BlockPhysicsTable): (Int, Int, Int) -> SnapshotBlockPhysics? {
		val view = LiveBlockView()
		val pos = BlockPos.Mutable()
		return { x, y, z ->
			if (view.chunk(x shr 4, z shr 4) == null) null
			else table.physics(view.getBlockState(pos.set(x, y, z)), view, pos.toImmutable())
		}
	}

	override fun chunkFlags(chunkX: Int, chunkZ: Int, table: BlockPhysicsTable): Int {
		val sections = sections(chunkX, chunkZ) ?: return 0
		var flags = 0
		try {
			for (section in sections) {
				val palette = section.blockStateContainer.data.palette()
				if (palette.size > PALETTE_SCAN_LIMIT) return BlockPhysicsTable.ALL
				for (id in 0 until palette.size) flags = flags or table.entry(palette.get(id)).flags
			}
		} catch (_: RuntimeException) {
			return BlockPhysicsTable.ALL
		}
		return flags
	}

	override fun forEachReadableChunk(action: (chunkX: Int, chunkZ: Int) -> Unit) {
		forEachLiveChunk { chunkX, chunkZ -> if (PathingChunk.key(chunkX, chunkZ) in admitted) action(chunkX, chunkZ) }
		val keys = detached.keys.iterator()
		while (keys.hasNext()) {
			val key = keys.nextLong()
			action(key.toInt(), (key ushr 32).toInt())
		}
	}

	private inline fun forEachLiveChunk(action: (chunkX: Int, chunkZ: Int) -> Unit) {
		val live = chunkManager.chunks.chunks
		for (index in 0 until live.length()) live.get(index)?.pos?.let { action(it.x, it.z) }
	}

	override fun reloadUnchanged(chunkX: Int, chunkZ: Int): Boolean {
		val key = PathingChunk.key(chunkX, chunkZ)
		val sections = chunkManager.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)?.sectionArray
		if (sections == null) {
			fingerprints.remove(key)
			return false
		}
		val print = fingerprint(sections)
		val known = fingerprints.containsKey(key)
		return fingerprints.put(key, print) == print && known
	}

	override fun forgetFingerprint(chunkX: Int, chunkZ: Int) {
		fingerprints.remove(PathingChunk.key(chunkX, chunkZ))
	}

	private fun fingerprint(sections: Array<ChunkSection>): Long {
		var hash = FINGERPRINT_SEED
		for (section in sections) {
			val data = section.blockStateContainer.data
			val palette = data.palette()
			hash = mix(hash, palette.size.toLong())
			if (palette.size <= PALETTE_SCAN_LIMIT) for (id in 0 until palette.size) hash = mix(hash, Block.getRawIdFromState(palette.get(id)).toLong())
			for (word in data.storage().data) hash = mix(hash, word)
		}
		return hash
	}

	private fun mix(hash: Long, value: Long): Long = java.lang.Long.rotateLeft(hash xor value * FINGERPRINT_SPREAD, 31) * FINGERPRINT_MIX

	override fun attach(chunkX: Int, chunkZ: Int): Boolean {
		val key = PathingChunk.key(chunkX, chunkZ)
		if (!admitted.add(key)) return true
		if (!detachOrder.remove(key)) return false
		detached = detached.clone().apply { remove(key) }
		return true
	}

	override fun detach(chunkX: Int, chunkZ: Int, sections: Array<ChunkSection>?): LongArray {
		val key = PathingChunk.key(chunkX, chunkZ)
		if (!admitted.remove(key)) return LongArray(0)
		if (sections == null) {
			fingerprints.remove(key)
			return longArrayOf(key)
		}
		val next = detached.clone()
		next.put(key, sections)
		detachOrder.addAndMoveToLast(key)
		val evicted = LongArrayList()
		while (detachOrder.size > detachedCapacity) {
			val oldest = detachOrder.removeFirstLong()
			next.remove(oldest)
			fingerprints.remove(oldest)
			evicted.add(oldest)
		}
		detached = next
		return evicted.toLongArray()
	}

	override val playerChunkX: Int get() = player.chunkPos.x

	override val playerChunkZ: Int get() = player.chunkPos.z

	override val viewDistance: Int get() = MinecraftClient.getInstance().options.clampedViewDistance

	override fun isOnClientThread(): Boolean = MinecraftClient.getInstance().isOnThread

	override fun trackBodies(): EntityBodies {
		val seen = pushingEntities(world, player)
		if (!bodies.holds(seen)) bodies = if (seen.isEmpty()) EntityBodies.NONE else EntityBodies(seen)
		return bodies
	}

	private inner class LiveBlockView : BlockView {
		private var memoX = 0
		private var memoZ = 0
		private var memoValid = false
		private var memo: Array<ChunkSection>? = null
		private var priorX = 0
		private var priorZ = 0
		private var priorValid = false
		private var prior: Array<ChunkSection>? = null

		fun chunk(chunkX: Int, chunkZ: Int): Array<ChunkSection>? {
			if (memoValid && chunkX == memoX && chunkZ == memoZ) return memo
			if (priorValid && chunkX == priorX && chunkZ == priorZ) {
				val hit = prior
				prior = memo
				priorX = memoX
				priorZ = memoZ
				priorValid = memoValid
				memo = hit
				memoX = chunkX
				memoZ = chunkZ
				return hit
			}
			prior = memo
			priorX = memoX
			priorZ = memoZ
			priorValid = memoValid
			memo = sections(chunkX, chunkZ)
			memoX = chunkX
			memoZ = chunkZ
			memoValid = true
			return memo
		}

		override fun getBlockState(pos: BlockPos): BlockState {
			val sections = chunk(pos.x shr 4, pos.z shr 4) ?: return Blocks.AIR.defaultState
			val section = sections.getOrNull((pos.y shr 4) - bottomSection) ?: return Blocks.VOID_AIR.defaultState
			return section.getBlockState(pos.x and 15, pos.y and 15, pos.z and 15)
		}

		override fun getFluidState(pos: BlockPos): FluidState = getBlockState(pos).fluidState

		override fun getBlockEntity(pos: BlockPos): BlockEntity? = try {
			chunkManager.getChunk(pos.x shr 4, pos.z shr 4, ChunkStatus.FULL, false)?.blockEntities?.get(pos)
		} catch (_: RuntimeException) {
			null
		}

		override fun getHeight(): Int = world.height

		override fun getBottomY(): Int = world.bottomY
	}

	companion object {
		const val DETACHED_CHUNKS = 1024
		private const val PALETTE_SCAN_LIMIT = 256
		private const val FINGERPRINT_SEED = 0x2545F4914F6CDD1DL
		private const val FINGERPRINT_SPREAD = -0x61c8864680b583ebL
		private const val FINGERPRINT_MIX = -0x3d4d51c2d82b14b1L
		private val VOID = ImmutableSnapshotSection.uniform(SnapshotBlockPhysics.AIR)
	}
}

