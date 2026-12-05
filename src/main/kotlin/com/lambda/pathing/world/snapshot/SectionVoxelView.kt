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

import com.lambda.pathing.physics.FallRule
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.CellClass
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.CollisionClass
import com.lambda.pathing.world.TerrainJournal
import com.lambda.pathing.world.block.BlockPhysicsTable
import com.lambda.pathing.world.block.DoorToggle
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import net.minecraft.util.math.ChunkSectionPos
import net.minecraft.util.shape.VoxelShape
import net.minecraft.util.shape.VoxelShapes



internal class StoreRef(@Volatile var source: SectionSource)

abstract class SectionVoxelView internal constructor(
	val bounds: SimulationSnapshotBounds,
	internal val storeRef: StoreRef,
	internal val defaultBlock: SnapshotBlockPhysics?,
) : CoarseVoxelView {
	internal val store: SectionSource get() = storeRef.source

	internal abstract fun sectionAt(key: Long): ImmutableSnapshotSection?

	internal open fun knows(key: Long): Boolean = store.isKnown(key)

	internal fun block(x: Int, y: Int, z: Int): SnapshotBlockPhysics? =
		sectionAt(ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4))?.get(x, y, z) ?: defaultBlock

	override val simulableStanceY: IntRange = bounds.simulableStanceY

	override val journal: TerrainJournal? get() = store.journal

	override val mayBounce: Boolean get() = store.flags and BlockPhysicsTable.BOUNCY != 0

	override val maySoftLand: Boolean get() = store.flags and BlockPhysicsTable.SOFT != 0

	override fun mayBounceWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		store.anyWithin(BlockPhysicsTable.BOUNCY, minX, minY, minZ, maxX, maxY, maxZ)

	override fun maySoftLandWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		store.anyWithin(BlockPhysicsTable.SOFT, minX, minY, minZ, maxX, maxY, maxZ)

	override fun mayContainWaterWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		defaultBlock?.water != null || store.anyWithin(BlockPhysicsTable.WATER, minX, minY, minZ, maxX, maxY, maxZ)

	override fun mayBubbleWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		defaultBlock?.water?.bubbles != null || store.anyWithin(BlockPhysicsTable.BUBBLES, minX, minY, minZ, maxX, maxY, maxZ)

	override fun mayContainHoney(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean =
		store.anyWithin(BlockPhysicsTable.HONEY, minX, minY, minZ, maxX, maxY, maxZ)

	override fun cursor(): CoarseVoxelView = SectionCursor(this)

	override fun isKnown(x: Int, y: Int, z: Int): Boolean =
		bounds.contains(x, y, z) && (defaultBlock != null || knows(ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4)))

	override fun isUnknown(x: Int, y: Int, z: Int): Boolean =
		bounds.contains(x, y, z) && defaultBlock == null && !knows(ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4))

	override fun voxel(x: Int, y: Int, z: Int): CoarseVoxel {
		if (!bounds.contains(x, y, z)) return CoarseVoxel.UNKNOWN
		val block = block(x, y, z) ?: return CoarseVoxel.UNKNOWN
		return if (block.unsupportedPhysics == null) block.coarseVoxel else CoarseVoxel.HAZARD
	}

	override fun waterTop(x: Int, y: Int, z: Int): Int {
		var top = y
		while (bounds.contains(x, top, z)) {
			val section = sectionAt(ChunkSectionPos.asLong(x shr 4, top shr 4, z shr 4))
			val ceiling = (top or 15) + 1
			if (section == null) {
				val block = defaultBlock ?: return top
				if (block.unsupportedPhysics != null || block.coarseVoxel.medium != Medium.WATER) return top
				top = ceiling
				continue
			}
			while (top < ceiling) {
				val block = section.get(x, top, z) ?: defaultBlock ?: return top
				if (block.unsupportedPhysics != null || block.coarseVoxel.medium != Medium.WATER) return top
				top++
			}
		}
		return top
	}

	override fun collisionShape(x: Int, y: Int, z: Int): VoxelShape {
		if (!bounds.contains(x, y, z)) return VoxelShapes.fullCube()
		return block(x, y, z)?.coarseShape ?: VoxelShapes.empty()
	}

	override fun collisionBoxes(x: Int, y: Int, z: Int): DoubleArray {
		if (!bounds.contains(x, y, z)) return SnapshotBlockPhysics.FULL_CUBE.coarseBoxes
		return block(x, y, z)?.coarseBoxes ?: SnapshotBlockPhysics.AIR.coarseBoxes
	}

	override fun collisionClass(x: Int, y: Int, z: Int): CollisionClass {
		if (!bounds.contains(x, y, z)) return CollisionClass.FULL
		return block(x, y, z)?.collisionClass ?: CollisionClass.EMPTY
	}

	override fun fallRule(x: Int, y: Int, z: Int): FallRule {
		if (!bounds.contains(x, y, z)) return FallRule.NORMAL
		return block(x, y, z)?.fallRule ?: FallRule.NORMAL
	}

	override fun bubbles(x: Int, y: Int, z: Int): Boolean = bounds.contains(x, y, z) && block(x, y, z)?.water?.bubbles != null

	override fun honey(x: Int, y: Int, z: Int): Boolean = bounds.contains(x, y, z) && block(x, y, z)?.honey == true

	override fun toggleAt(x: Int, y: Int, z: Int): DoorToggle? = if (bounds.contains(x, y, z)) block(x, y, z)?.toggle else null

	override fun mayToggleWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean {
		if (!store.mayToggle) return false
		for (sectionX in (minX shr 4)..(maxX shr 4)) for (sectionY in (minY shr 4)..(maxY shr 4)) for (sectionZ in (minZ shr 4)..(maxZ shr 4)) {
			if (sectionAt(ChunkSectionPos.asLong(sectionX, sectionY, sectionZ))?.toggling == true) return true
		}
		return false
	}

	override fun classifySection(sectionX: Int, sectionY: Int, sectionZ: Int, planes: Array<LongArray>) {
		val minX = sectionX shl 4
		val minY = sectionY shl 4
		val minZ = sectionZ shl 4
		if (!bounds.contains(minX, minY, minZ) || !bounds.contains(minX + 15, minY + 15, minZ + 15)) {
			return super.classifySection(sectionX, sectionY, sectionZ, planes)
		}
		val section = sectionAt(ChunkSectionPos.asLong(sectionX, sectionY, sectionZ))
		if (section != null) section.classify(planes)
		else (defaultBlock?.cellClass ?: CellClass.SPECIAL).fill(planes)
	}
}
