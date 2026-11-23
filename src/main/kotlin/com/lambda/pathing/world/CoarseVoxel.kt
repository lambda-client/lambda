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

import com.lambda.pathing.physics.Vanilla
import net.minecraft.util.shape.VoxelShape
import net.minecraft.util.shape.VoxelShapes

enum class CollisionClass {

	EMPTY,
	FULL,
	PARTIAL,
	UNKNOWN,
	;

	companion object {

		fun of(shape: VoxelShape): CollisionClass = when {
			shape.isEmpty -> EMPTY
			shape === VoxelShapes.fullCube() -> FULL
			isFullCube(shape) -> FULL
			else -> PARTIAL
		}

		private fun isFullCube(shape: VoxelShape): Boolean {
			val boxes = shape.boundingBoxes
			if (boxes.size != 1) return false
			val box = boxes[0]
			return box.minX <= Vanilla.COLLISION_EPSILON && box.minY <= Vanilla.COLLISION_EPSILON && box.minZ <= Vanilla.COLLISION_EPSILON &&
					box.maxX >= 1.0 - Vanilla.COLLISION_EPSILON && box.maxY >= 1.0 - Vanilla.COLLISION_EPSILON && box.maxZ >= 1.0 - Vanilla.COLLISION_EPSILON
		}

	}
}

fun VoxelShape.flatBoxes(): DoubleArray {
	val boxes = boundingBoxes
	val flat = DoubleArray(boxes.size * 6)
	for ((index, box) in boxes.withIndex()) {
		flat[6 * index] = box.minX
		flat[6 * index + 1] = box.minY
		flat[6 * index + 2] = box.minZ
		flat[6 * index + 3] = box.maxX
		flat[6 * index + 4] = box.maxY
		flat[6 * index + 5] = box.maxZ
	}
	return flat
}

enum class Medium {
	AIR,
	CLIMBABLE,
	WATER,
	SOLID,
	UNKNOWN,
}

enum class CellClass(val plane: Int) {
	EMPTY(-1),
	SOLID(0),
	HAZARD(1),
	CLIMB(2),
	SPECIAL(3),
	WATER(4),
	;

	fun mark(planes: Array<LongArray>, index: Int) {
		if (plane >= 0) planes[plane][index ushr 6] = planes[plane][index ushr 6] or (1L shl index)
	}

	fun fill(planes: Array<LongArray>) {
		if (plane >= 0) planes[plane].fill(-1L)
	}

	companion object {
		const val PLANES = 5

		fun of(voxel: CoarseVoxel, collision: CollisionClass): CellClass = when {
			(voxel == CoarseVoxel.FULL_BLOCK || voxel == CoarseVoxel.BOUNCY_BLOCK) && collision == CollisionClass.FULL -> SOLID
			voxel == CoarseVoxel.AIR && collision == CollisionClass.EMPTY -> EMPTY
			voxel == CoarseVoxel.HAZARD && collision == CollisionClass.FULL -> HAZARD
			voxel == CoarseVoxel.CLIMBABLE && collision == CollisionClass.EMPTY -> CLIMB
			voxel == CoarseVoxel.WATER && collision == CollisionClass.FULL -> WATER
			else -> SPECIAL
		}
	}
}

const val SECTION_CELL_COUNT = 16 * 16 * 16

data class CoarseVoxel(
	val fullyPassable: Boolean,
	val centerPassable: Boolean,
	val standingSurface: Double?,
	val intrusionHeight: Double = 0.0,
	val bouncy: Boolean = false,
	val medium: Medium = if (fullyPassable) Medium.AIR else Medium.SOLID,
	val openSides: Int = if (fullyPassable) ALL_SIDES else 0,
	val partial: Boolean = false,
	val velocityMultiplier: Double = 1.0,
) {
	val surfaceOffset: Double get() = (standingSurface ?: 1.0) - 1.0

	val intrudesAbove: Boolean get() = intrusionHeight > 0.0

	fun opensToward(sides: Int): Boolean = openSides and sides == sides

	companion object {

		const val UNKNOWN_INTRUSION = 1.0

		const val EAST = 0b0001

		const val WEST = 0b0010

		const val SOUTH = 0b0100

		const val NORTH = 0b1000

		const val ALL_SIDES = EAST or WEST or SOUTH or NORTH

		fun side(dx: Int, dz: Int): Int = when {
			dx > 0 -> EAST
			dx < 0 -> WEST
			dz > 0 -> SOUTH
			dz < 0 -> NORTH
			else -> 0
		}

		fun sides(dx: Int, dz: Int): Int = side(dx, 0) or side(0, dz)

		fun dx(side: Int): Int = (side and EAST) - ((side and WEST) ushr 1)

		fun dz(side: Int): Int = ((side and SOUTH) ushr 2) - ((side and NORTH) ushr 3)

		val AIR = CoarseVoxel(fullyPassable = true, centerPassable = true, standingSurface = null)
		val FULL_BLOCK = CoarseVoxel(fullyPassable = false, centerPassable = false, standingSurface = 1.0)
		val BOUNCY_BLOCK = FULL_BLOCK.copy(bouncy = true)
		val UNKNOWN = CoarseVoxel(fullyPassable = false, centerPassable = false, standingSurface = null, intrusionHeight = UNKNOWN_INTRUSION, medium = Medium.UNKNOWN)
		val HAZARD = CoarseVoxel(fullyPassable = false, centerPassable = false, standingSurface = null, medium = Medium.UNKNOWN)
		val CLIMBABLE = CoarseVoxel(fullyPassable = true, centerPassable = true, standingSurface = null, medium = Medium.CLIMBABLE)
		val WATER = CoarseVoxel(fullyPassable = false, centerPassable = false, standingSurface = null, medium = Medium.WATER, openSides = ALL_SIDES)
	}
}
