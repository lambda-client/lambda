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
import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.Stance
import com.lambda.pathing.physics.FallRule
import com.lambda.pathing.world.block.DoorToggle
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShape
import kotlin.math.floor



interface CoarseVoxelView {
	fun voxel(x: Int, y: Int, z: Int): CoarseVoxel


	fun collisionShape(x: Int, y: Int, z: Int): VoxelShape? = null

	fun collisionBoxes(x: Int, y: Int, z: Int): DoubleArray? = collisionShape(x, y, z)?.flatBoxes()

	fun collisionClass(x: Int, y: Int, z: Int): CollisionClass {
		val shape = collisionShape(x, y, z) ?: return CollisionClass.UNKNOWN
		return CollisionClass.of(shape)
	}

	fun medium(x: Int, y: Int, z: Int): Medium = voxel(x, y, z).medium

	fun waterTop(x: Int, y: Int, z: Int): Int {
		var top = y
		while (medium(x, top, z) == Medium.WATER) top++
		return top
	}

	fun bubbles(x: Int, y: Int, z: Int): Boolean = false

	fun honey(x: Int, y: Int, z: Int): Boolean = false

	fun mayContainHoney(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean = true

	fun toggleAt(x: Int, y: Int, z: Int): DoorToggle? = null

	fun mayToggleWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean = false

	fun isKnown(x: Int, y: Int, z: Int): Boolean = true

	fun isUnknown(x: Int, y: Int, z: Int): Boolean = !isKnown(x, y, z)

	fun forEachKnownSection(action: (Long) -> Unit) {}

	val simulableStanceY: IntRange get() = Int.MIN_VALUE..Int.MAX_VALUE

	fun standingSurface(x: Int, y: Int, z: Int): Double? {
		val surface = voxel(x, y, z).standingSurface
		if (surface != null) return surface
		val intrusion = voxel(x, y - 1, z).intrusionHeight
		return if (intrusion > 0.0 && intrusion < 1.0) intrusion else null
	}

	fun surfaceOffset(x: Int, y: Int, z: Int): Double = (standingSurface(x, y, z) ?: 1.0) - 1.0

	fun fallRule(x: Int, y: Int, z: Int): FallRule = FallRule.NORMAL

	fun cursor(): CoarseVoxelView = this

	val terrain: Any get() = this

	val revision: Any? get() = null

	val journal: TerrainChanges? get() = null

	fun mayBounceWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean = true

	val mayBounce: Boolean get() = true

	fun maySoftLandWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean = true

	val maySoftLand: Boolean get() = true

	fun mayContainWaterWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean = true

	fun mayBubbleWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean = true

	fun cellClass(x: Int, y: Int, z: Int): CellClass =
		if (!isKnown(x, y, z)) CellClass.SPECIAL else CellClass.of(voxel(x, y, z), collisionClass(x, y, z))

	fun classifySection(sectionX: Int, sectionY: Int, sectionZ: Int, planes: Array<LongArray>) {
		val baseX = sectionX shl 4
		val baseY = sectionY shl 4
		val baseZ = sectionZ shl 4
		for (index in 0 until SECTION_CELL_COUNT) {
			cellClass(baseX + (index and 15), baseY + (index ushr 8), baseZ + ((index ushr 4) and 15)).mark(planes, index)
		}
	}
}

fun CoarseVoxelView.climbableAt(position: Vec3d): Boolean =
	medium(floor(position.x).toInt(), floor(position.y).toInt(), floor(position.z).toInt()) == Medium.CLIMBABLE

fun CoarseVoxelView.canStandAt(x: Int, y: Int, z: Int): Boolean =
	standingSurface(x, y - 1, z) != null && voxel(x, y, z).centerPassable && voxel(x, y + 1, z).centerPassable

fun Stance.center(view: CoarseVoxelView): HorizontalPoint {
	if (Footing.involvesPartial(view, x, y, z)) Footing.spot(view, this)?.let { return it }
	return HorizontalPoint(x + 0.5, y + view.surfaceOffset(x, y - 1, z), z + 0.5)
}

interface RememberedTerrain {
	fun differences(arrived: CellBox): List<CellBox>

	fun recall(around: Stance): List<CellBox>

	fun forget(): Boolean
}
