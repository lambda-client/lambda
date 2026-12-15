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

package com.lambda.pathing.world.block

import com.lambda.pathing.physics.FallRule
import com.lambda.pathing.physics.UnsupportedPhysics
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.physics.WaterPhysics
import com.lambda.pathing.world.CellClass
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.CollisionClass
import com.lambda.pathing.world.flatBoxes
import net.minecraft.util.math.Box
import net.minecraft.util.shape.VoxelShape
import net.minecraft.util.shape.VoxelShapes
import java.util.*

data class SnapshotBlockPhysics(
	val collisionShape: VoxelShape,
	val slipperiness: Double = DEFAULT_SLIPPERINESS,
	val velocityMultiplier: Double = 1.0,
	val jumpVelocityMultiplier: Double = 1.0,
	val unsupportedPhysics: UnsupportedPhysics? = null,
	val coarseVoxel: CoarseVoxel = CoarseVoxel.UNKNOWN,
	val fenceLike: Boolean = false,
	val bounceFactor: Double = 0.0,
	val dampensSteppingSpeed: Boolean = false,
	val water: WaterPhysics? = null,
	val hotFloor: Boolean = false,
	val fallRule: FallRule = FallRule.NORMAL,
	val honey: Boolean = false,
	val exceedsCube: Boolean = collisionShape.boundingBoxes.any { it.minX < 0.0 || it.minY < 0.0 || it.minZ < 0.0 || it.maxX > 1.0 || it.maxY > 1.0 || it.maxZ > 1.0 },
	val outline: VoxelShape? = null,
	val toggle: DoorToggle? = null,
) {
	val rayShape: VoxelShape get() = outline ?: collisionShape

	private val outlineBoxes = outline?.boundingBoxes

	internal val coarseShape: VoxelShape =
		if (unsupportedPhysics != null || water != null) VoxelShapes.fullCube() else collisionShape

	val collisionClass: CollisionClass = CollisionClass.of(coarseShape)

	internal val coarseBoxes: DoubleArray = coarseShape.flatBoxes()

	val cellClass: CellClass = when {
		unsupportedPhysics != null -> CellClass.HAZARD
		toggle != null -> CellClass.SPECIAL
		else -> CellClass.of(coarseVoxel, collisionClass)
	}

	private val collisionBoxes = collisionShape.boundingBoxes

	internal val collides: Boolean = !collisionShape.isEmpty

	private val hash = Objects.hash(
		collisionBoxes, slipperiness, velocityMultiplier, jumpVelocityMultiplier, unsupportedPhysics,
		coarseVoxel, fenceLike, bounceFactor, dampensSteppingSpeed, water, hotFloor, fallRule, honey, exceedsCube, outlineBoxes, toggle,
	)

	override fun equals(other: Any?): Boolean = this === other || other is SnapshotBlockPhysics && hash == other.hash &&
			collisionBoxes == other.collisionBoxes && slipperiness == other.slipperiness &&
			velocityMultiplier == other.velocityMultiplier && jumpVelocityMultiplier == other.jumpVelocityMultiplier &&
			unsupportedPhysics == other.unsupportedPhysics && coarseVoxel == other.coarseVoxel && fenceLike == other.fenceLike &&
			bounceFactor == other.bounceFactor && dampensSteppingSpeed == other.dampensSteppingSpeed && water == other.water &&
			hotFloor == other.hotFloor && fallRule == other.fallRule && honey == other.honey && exceedsCube == other.exceedsCube &&
			outlineBoxes == other.outlineBoxes && toggle == other.toggle

	override fun hashCode(): Int = hash

	private val boxBounds = DoubleArray(collisionBoxes.size * 6).also { bounds ->
		for ((index, box) in collisionBoxes.withIndex()) {
			val at = index * 6
			bounds[at] = box.minX
			bounds[at + 1] = box.minY
			bounds[at + 2] = box.minZ
			bounds[at + 3] = box.maxX
			bounds[at + 4] = box.maxY
			bounds[at + 5] = box.maxZ
		}
	}

	internal fun intersectsCollisionBox(query: Box, x: Int, y: Int, z: Int): Boolean {
		val bounds = boxBounds
		var at = 0
		while (at < bounds.size) {
			if (query.minX < bounds[at + 3] + x && query.maxX > bounds[at] + x &&
				query.minY < bounds[at + 4] + y && query.maxY > bounds[at + 1] + y &&
				query.minZ < bounds[at + 5] + z && query.maxZ > bounds[at + 2] + z
			) return true
			at += 6
		}
		return false
	}

	companion object {
		const val DEFAULT_SLIPPERINESS = Vanilla.DEFAULT_SLIPPERINESS.toDouble()

		val AIR = SnapshotBlockPhysics(VoxelShapes.empty(), coarseVoxel = CoarseVoxel.AIR)
		val FULL_CUBE = SnapshotBlockPhysics(VoxelShapes.fullCube(), coarseVoxel = CoarseVoxel.FULL_BLOCK)
	}
}
