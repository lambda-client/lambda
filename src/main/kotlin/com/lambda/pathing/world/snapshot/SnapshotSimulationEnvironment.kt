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

import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.physics.FallRule
import com.lambda.pathing.physics.SimulationSnapshotOutOfBoundsException
import com.lambda.pathing.physics.SnapshotSectionUnavailableException
import com.lambda.pathing.physics.UnsupportedBlockPhysicsException
import com.lambda.pathing.physics.UnsupportedPhysics
import com.lambda.pathing.physics.UnsupportedPhysicsKind
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.physics.WaterPhysics
import com.lambda.pathing.physics.collision.VanillaBlockCollisionResolver
import com.lambda.pathing.physics.collisionCandidateRange
import com.lambda.pathing.physics.forEachCollisionCandidate
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.block.BlockPhysicsTable
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import it.unimi.dsi.fastutil.longs.Long2ObjectMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.function.BooleanBiFunction
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.ChunkSectionPos
import net.minecraft.util.math.MathHelper
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShape
import net.minecraft.util.shape.VoxelShapes
import java.util.*
import java.util.concurrent.ConcurrentHashMap

class SnapshotSimulationEnvironment internal constructor(
	bounds: SimulationSnapshotBounds,
	storeRef: StoreRef,
	defaultBlock: SnapshotBlockPhysics?,
	private val onExactMiss: ((Long) -> Unit)? = null,
	private val onRead: ((BlockPos) -> Unit)? = null,
	private val entityRef: EntityCellsRef = EntityCellsRef(),
) : SectionVoxelView(bounds, storeRef, defaultBlock), EditableEnvironment {
	internal constructor(
		bounds: SimulationSnapshotBounds,
		sections: Map<Long, ImmutableSnapshotSection>,
		defaultBlock: SnapshotBlockPhysics?,
	) : this(bounds, StoreRef(SectionStore.of(sections)), defaultBlock)

	internal class EntityCellsRef(@Volatile var cells: LongOpenHashSet = LongOpenHashSet())

	internal fun entityCells(cells: LongArray) {
		entityRef.cells = LongOpenHashSet(cells)
	}

	override fun entityAt(x: Int, y: Int, z: Int): Boolean = entityRef.cells.contains(BlockPos.asLong(x, y, z))

	internal fun ignoringEntities(): SnapshotSimulationEnvironment =
		SnapshotSimulationEnvironment(bounds, storeRef, defaultBlock, onExactMiss, onRead)

	override fun readBlock(x: Int, y: Int, z: Int): SnapshotBlockPhysics? {
		onRead?.invoke(BlockPos(x, y, z))
		return block(x, y, z)
	}

	override fun edited(edits: Collection<CellEdit>): SnapshotSimulationEnvironment {
		if (edits.isEmpty()) return this
		val base = store
		val patches = Long2ObjectOpenHashMap<ImmutableSnapshotSection>()
		for (edit in edits) {
			val key = ChunkSectionPos.asLong(edit.x shr 4, edit.y shr 4, edit.z shr 4)
			val section = patches[key] ?: base[key] ?: defaultBlock?.let(ImmutableSnapshotSection::uniform) ?: continue
			patches[key] = section.with(edit.x, edit.y, edit.z, edit.physics)
		}
		return SnapshotSimulationEnvironment(bounds, StoreRef(EditedSections(base, patches)), defaultBlock, onExactMiss, onRead, entityRef)
	}

	override fun sectionAt(key: Long): ImmutableSnapshotSection? = store[key]

	internal fun install(key: Long, section: ImmutableSnapshotSection) = synchronized(storeRef) {
		storeRef.source = (storeRef.source as SectionStore).with(key, section)
	}

	internal fun install(sections: Long2ObjectMap<ImmutableSnapshotSection>) = synchronized(storeRef) {
		storeRef.source = (storeRef.source as SectionStore).with(sections)
	}

	internal fun removeSections(keys: LongArrayList) = synchronized(storeRef) {
		storeRef.source = (storeRef.source as SectionStore).without(keys)
	}

	internal val sectionCount: Int get() = store.size

	internal fun forEachInstalledBlock(action: (Long, SnapshotBlockPhysics) -> Unit) {
		store.forEachSection { key, section ->
			val sectionX = ChunkSectionPos.unpackX(key)
			val sectionY = ChunkSectionPos.unpackY(key)
			val sectionZ = ChunkSectionPos.unpackZ(key)
			for (localY in 0..15) for (localZ in 0..15) for (localX in 0..15) {
				val x = (sectionX shl 4) + localX
				val y = (sectionY shl 4) + localY
				val z = (sectionZ shl 4) + localZ
				if (bounds.contains(x, y, z)) action(BlockPos.asLong(x, y, z), section[x, y, z])
			}
		}
	}

	override val revision: Any get() = store.revision

	internal fun remembering(remembered: (Long) -> ImmutableSnapshotSection?, loaded: (Int, Int) -> Boolean): RememberingView =
		RememberingView(this, remembered, loaded)

	override fun forEachKnownSection(action: (Long) -> Unit) = store.forEachKnownKey(action)

	override fun slipperiness(pos: BlockPos): Double = blockAt(pos).slipperiness

	override fun velocityMultiplier(pos: BlockPos): Double = blockAt(pos).velocityMultiplier

	override fun jumpVelocityMultiplier(pos: BlockPos): Double = blockAt(pos).jumpVelocityMultiplier

	override fun bounceFactor(pos: BlockPos): Double = blockAt(pos).bounceFactor

	override fun dampensSteppingSpeed(pos: BlockPos): Boolean = blockAt(pos).dampensSteppingSpeed

	override fun honey(pos: BlockPos): Boolean = blockAt(pos).honey

	override fun mayContainHoney(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		super<SectionVoxelView>.mayContainHoney(minX, minY, minZ, maxX, maxY, maxZ)

	override fun hotFloor(pos: BlockPos): Boolean = blockAt(pos).hotFloor

	override fun fallRule(pos: BlockPos): FallRule = blockAt(pos).fallRule

	override fun mayContainHotFloor(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		store.anyWithin(BlockPhysicsTable.HOT, minX, minY, minZ, maxX, maxY, maxZ)

	override fun isFenceLike(pos: BlockPos): Boolean = blockAt(pos).fenceLike

	override fun water(pos: BlockPos): WaterPhysics? = blockAt(pos).water

	override fun mayContainWater(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		store.anyWithin(BlockPhysicsTable.WATER, minX, minY, minZ, maxX, maxY, maxZ)

	override fun mayContainBubbles(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		store.anyWithin(BlockPhysicsTable.BUBBLES, minX, minY, minZ, maxX, maxY, maxZ)

	override fun containsFluid(box: Box): Boolean {
		val cell = BlockPos.Mutable()
		for (x in MathHelper.floor(box.minX) until MathHelper.ceil(box.maxX)) {
			for (y in MathHelper.floor(box.minY) until MathHelper.ceil(box.maxY)) {
				for (z in MathHelper.floor(box.minZ) until MathHelper.ceil(box.maxZ)) {
					val block = blockAt(cell.set(x, y, z))
					if (block.water != null || block.unsupportedPhysics?.kind == UnsupportedPhysicsKind.FLUID) return true
				}
			}
		}
		return false
	}

	override fun lavaWithin(box: Box): Boolean {
		val cell = BlockPos.Mutable()
		for (x in MathHelper.floor(box.minX) until MathHelper.ceil(box.maxX)) {
			for (y in MathHelper.floor(box.minY) until MathHelper.ceil(box.maxY)) {
				for (z in MathHelper.floor(box.minZ) until MathHelper.ceil(box.maxZ)) {
					if (!bounds.contains(x, y, z)) continue
					val section = store[ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4)] ?: continue
					onRead?.invoke(cell.set(x, y, z))
					if (!section.unsupported) continue
					val unsupported = section[x, y, z].unsupportedPhysics ?: continue
					if (unsupported.kind == UnsupportedPhysicsKind.FLUID && unsupported.blockId == LAVA_ID) return true
				}
			}
		}
		return false
	}

	override fun isClimbable(pos: BlockPos): Boolean {
		onRead?.invoke(pos)
		return block(pos.x, pos.y, pos.z)?.coarseVoxel?.medium == Medium.CLIMBABLE
	}

	override fun adjustMovementForCollisions(
		movement: Vec3d,
		boundingBox: Box,
		onGround: Boolean,
		stepHeight: Double,
	): Vec3d = VanillaBlockCollisionResolver.adjust(movement, boundingBox, onGround, stepHeight) { query, collisions ->
		forEachCollisionShape(query) { pos, shape -> collisions.add(pos.x, pos.y, pos.z, shape) }
	}.also { moved -> rejectUnsupportedContact(boundingBox, moved) }

	override fun findSupportingBlockPos(box: Box, entityPos: Vec3d): BlockPos? {
		var best: BlockPos? = null
		var bestDistance = Double.MAX_VALUE
		forEachNearBlock(box, maxMargins = 3) { pos, _, block ->
			if (!block.collides || !block.intersectsCollisionBox(box, pos.x, pos.y, pos.z)) return@forEachNearBlock
			val candidate = pos.toImmutable()
			val distance = candidate.getSquaredDistance(entityPos)
			if (distance < bestDistance || (distance == bestDistance && (best == null || best < candidate))) {
				best = candidate
				bestDistance = distance
			}
		}
		return best
	}

	override fun isSpaceEmpty(box: Box): Boolean {
		val query = VoxelShapes.cuboid(box)
		val shapes = ArrayList<VoxelShape>()
		forEachCollisionShape(box) { pos, shape ->
			shapes += shape.offset(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
		}
		return shapes.none { shape -> VoxelShapes.matchesAnywhere(shape, query, BooleanBiFunction.AND) }
	}

	fun trackingView(): TrackedSnapshotSimulationEnvironment = TrackedSnapshotSimulationEnvironment(this)

	private fun observedBy(onRead: (BlockPos) -> Unit) =
		SnapshotSimulationEnvironment(bounds, storeRef, defaultBlock, onExactMiss, onRead, entityRef)

	private inline fun forEachCollisionShape(query: Box, action: (BlockPos, VoxelShape) -> Unit) =
		forEachNearBlock(query, maxMargins = 1) { pos, margins, block ->
			if (!block.collides || margins == 1 && !block.exceedsCube) return@forEachNearBlock
			if (block.intersectsCollisionBox(query, pos.x, pos.y, pos.z)) action(pos, block.collisionShape)
		}

	private inline fun forEachNearBlock(query: Box, maxMargins: Int, action: (BlockPos, Int, SnapshotBlockPhysics) -> Unit) {
		val sections = PinnedSections(store)
		val minX = MathHelper.floor(query.minX - Vanilla.COLLISION_EPSILON)
		val maxX = MathHelper.floor(query.maxX + Vanilla.COLLISION_EPSILON)
		val minY = MathHelper.floor(query.minY - Vanilla.COLLISION_EPSILON)
		val maxY = MathHelper.floor(query.maxY + Vanilla.COLLISION_EPSILON)
		val minZ = MathHelper.floor(query.minZ - Vanilla.COLLISION_EPSILON)
		val maxZ = MathHelper.floor(query.maxZ + Vanilla.COLLISION_EPSILON)
		val pos = BlockPos.Mutable()
		val reach = if (onRead == null && cubesOnly(minX - 1, minY - 1, minZ - 1, maxX + 1, maxY + 1, maxZ + 1, sections)) 0 else 1
		for (y in minY - reach..maxY + reach) {
			val marginY = if (y < minY || y > maxY) 1 else 0
			for (z in minZ - reach..maxZ + reach) {
				val marginYZ = marginY + if (z < minZ || z > maxZ) 1 else 0
				if (marginYZ > maxMargins) continue
				for (x in minX - reach..maxX + reach) {
					val margins = marginYZ + if (x < minX || x > maxX) 1 else 0
					if (margins > maxMargins) continue
					pos.set(x, y, z)
					if (margins > 0 && onRead == null && pos in bounds &&
						sections.at(ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4))?.exceeding == false
					) continue
					onRead?.invoke(pos)
					action(pos, margins, exactBlock(pos, sections::at))
				}
			}
		}
	}

	private fun cubesOnly(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int, sections: PinnedSections): Boolean {
		if (!bounds.contains(minX, minY, minZ) || !bounds.contains(maxX, maxY, maxZ)) return false
		for (y in (minY shr 4)..(maxY shr 4)) for (z in (minZ shr 4)..(maxZ shr 4)) for (x in (minX shr 4)..(maxX shr 4)) {
			if (sections.at(ChunkSectionPos.asLong(x, y, z))?.exceeding != false) return false
		}
		return true
	}

	private fun blockAt(pos: BlockPos): SnapshotBlockPhysics {
		onRead?.invoke(pos)
		return exactBlock(pos) { store[it] }
	}

	private fun rejectUnsupportedContact(start: Box, moved: Vec3d) {
		val box = start.stretch(moved)
		val pinned = store
		val entities = entityRef.cells
		if (onRead == null && clearOfUnsupported(box, pinned) && (entities.isEmpty() || clearOfEntities(box, entities))) return
		val sections = PinnedSections(pinned)
		val end = start.offset(moved)
		forEachCollisionCandidate(box) { pos ->
			if (!box.intersectsUnitBlock(pos.x, pos.y, pos.z)) return@forEachCollisionCandidate
			onRead?.invoke(pos)
			val unsupported = exactBlock(pos, sections::at).unsupportedPhysics
				?: ENTITY.takeIf { entities.contains(BlockPos.asLong(pos.x, pos.y, pos.z)) }
				?: return@forEachCollisionCandidate
			if (unsupported.kind == UnsupportedPhysicsKind.POWDER_SNOW && start.intersectsUnitBlock(pos.x, pos.y, pos.z) && !standsIn(start, pos) && !standsIn(end, pos)) {
				return@forEachCollisionCandidate
			}
			throw UnsupportedBlockPhysicsException(pos.toImmutable(), unsupported)
		}
		rejectRestingOnPowderSnow(end, sections)
	}

	private fun rejectRestingOnPowderSnow(end: Box, sections: PinnedSections) {
		val y = Math.round(end.minY).toInt()
		if (kotlin.math.abs(end.minY - y) > Vanilla.COLLISION_EPSILON) return
		val cell = BlockPos.Mutable()
		var powder: BlockPos? = null
		var physics: UnsupportedPhysics? = null
		for (x in MathHelper.floor(end.minX) until MathHelper.ceil(end.maxX)) for (z in MathHelper.floor(end.minZ) until MathHelper.ceil(end.maxZ)) {
			cell.set(x, y - 1, z)
			onRead?.invoke(cell)
			val below = exactBlock(cell, sections::at)
			val unsupported = below.unsupportedPhysics
			if (unsupported?.kind == UnsupportedPhysicsKind.POWDER_SNOW) {
				powder = cell.toImmutable()
				physics = unsupported
			} else if (!below.collisionShape.isEmpty) {
				return
			}
		}
		if (powder != null && physics != null) throw UnsupportedBlockPhysicsException(powder, physics)
	}

	private fun standsIn(box: Box, pos: BlockPos): Boolean =
		MathHelper.floor((box.minX + box.maxX) * 0.5) == pos.x && MathHelper.floor(box.minY) == pos.y && MathHelper.floor((box.minZ + box.maxZ) * 0.5) == pos.z

	private fun clearOfEntities(box: Box, entities: LongOpenHashSet): Boolean {
		for (x in MathHelper.floor(box.minX)..MathHelper.floor(box.maxX)) {
			for (y in MathHelper.floor(box.minY)..MathHelper.floor(box.maxY)) {
				for (z in MathHelper.floor(box.minZ)..MathHelper.floor(box.maxZ)) {
					if (entities.contains(BlockPos.asLong(x, y, z)) && box.intersectsUnitBlock(x, y, z)) return false
				}
			}
		}
		return true
	}

	private fun clearOfUnsupported(box: Box, pinned: SectionSource): Boolean = collisionCandidateRange(box) { minX, minY, minZ, maxX, maxY, maxZ ->
		if (!bounds.contains(minX, minY, minZ) || !bounds.contains(maxX, maxY, maxZ)) return false
		for (sectionX in (minX shr 4)..(maxX shr 4)) for (sectionY in (minY shr 4)..(maxY shr 4)) for (sectionZ in (minZ shr 4)..(maxZ shr 4)) {
			val section = pinned[ChunkSectionPos.asLong(sectionX, sectionY, sectionZ)] ?: return false
			if (section.unsupported) return false
		}
		true
	}

	private inline fun exactBlock(pos: BlockPos, sectionAt: (Long) -> ImmutableSnapshotSection?): SnapshotBlockPhysics {
		if (pos !in bounds) throw SimulationSnapshotOutOfBoundsException(pos.toImmutable())
		val key = ChunkSectionPos.asLong(pos.x shr 4, pos.y shr 4, pos.z shr 4)
		return sectionAt(key)?.get(pos.x, pos.y, pos.z) ?: defaultBlock ?: missingExact(pos, key)
	}

	private fun missingExact(pos: BlockPos, key: Long): Nothing {
		onExactMiss?.invoke(key)
		throw SnapshotSectionUnavailableException(pos.x shr 4, pos.y shr 4, pos.z shr 4)
	}

	private fun Box.intersectsUnitBlock(x: Int, y: Int, z: Int): Boolean =
		maxX > x && minX < x + 1.0 &&
				maxY > y && minY < y + 1.0 &&
				maxZ > z && minZ < z + 1.0


	private class PinnedSections(private val store: SectionSource) {
		private var resolved = false
		private var key = 0L
		private var section: ImmutableSnapshotSection? = null

		fun at(key: Long): ImmutableSnapshotSection? {
			if (!resolved || key != this.key) {
				this.key = key
				section = store[key]
				resolved = true
			}
			return section
		}
	}

	class TrackedSnapshotSimulationEnvironment private constructor(
		private val frameReads: HashSet<VoxelPos>,
		snapshot: SnapshotSimulationEnvironment,
	) : EditableEnvironment by snapshot.observedBy({ pos -> frameReads += VoxelPos(pos.x, pos.y, pos.z) }) {
		internal constructor(snapshot: SnapshotSimulationEnvironment) : this(HashSet(), snapshot)

		fun takeFrameDependencies(): Set<VoxelPos> =
			Collections.unmodifiableSet(HashSet(frameReads)).also { frameReads.clear() }
	}

	companion object {
		private val ENTITY = UnsupportedPhysics(UnsupportedPhysicsKind.ENTITY, "entity")

		private const val LAVA_ID = "minecraft:lava"

		internal fun live(
			bounds: SimulationSnapshotBounds,
			source: SectionSource,
			onExactMiss: (Long) -> Unit,
		): SnapshotSimulationEnvironment =
			SnapshotSimulationEnvironment(bounds, StoreRef(source), defaultBlock = null, onExactMiss = onExactMiss)

		internal fun streaming(
			bounds: SimulationSnapshotBounds,
			onExactMiss: (Long) -> Unit,
		): SnapshotSimulationEnvironment =
			SnapshotSimulationEnvironment(bounds, StoreRef(SectionStore.EMPTY), defaultBlock = null, onExactMiss = onExactMiss)

		fun synthetic(
			bounds: SimulationSnapshotBounds,
			blocks: Map<BlockPos, SnapshotBlockPhysics>,
		): SnapshotSimulationEnvironment {
			blocks.keys.forEach { pos -> require(pos in bounds) { "Synthetic block $pos lies outside $bounds" } }
			return SnapshotSimulationEnvironment(bounds, ImmutableSnapshotSection.sectionsOf(blocks), SnapshotBlockPhysics.AIR)
		}
	}
}
