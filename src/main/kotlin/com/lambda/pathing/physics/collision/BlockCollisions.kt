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

package com.lambda.pathing.physics.collision

import com.lambda.pathing.physics.Vanilla
import net.minecraft.util.math.Box
import net.minecraft.util.math.Direction
import net.minecraft.util.shape.VoxelShape
import net.minecraft.util.shape.VoxelShapes
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal class BlockCollisions {
	private var size = 0
	private var positions = IntArray(INITIAL_CAPACITY * 3)
	private var shapes = arrayOfNulls<VoxelShape>(INITIAL_CAPACITY)

	val isEmpty: Boolean get() = size == 0

	fun clear() {
		for (index in 0 until size) shapes[index] = null
		size = 0
	}

	fun add(x: Int, y: Int, z: Int, shape: VoxelShape) {
		if (size == shapes.size) {
			shapes = shapes.copyOf(size * 2)
			positions = positions.copyOf(size * 6)
		}
		positions[size * 3] = x
		positions[size * 3 + 1] = y
		positions[size * 3 + 2] = z
		shapes[size] = if (shape === VoxelShapes.fullCube()) null else shape.offset(x.toDouble(), y.toDouble(), z.toDouble())
		size++
	}

	fun maxOffset(axis: Direction.Axis, base: Box, shiftX: Double, shiftY: Double, shiftZ: Double, shifted: Boolean, maxDist: Double): Double {
		var distance = maxDist
		var box: Box? = if (shifted) null else base
		for (index in 0 until size) {
			if (abs(distance) < Vanilla.COLLISION_EPSILON) return 0.0
			val shape = shapes[index]
			distance = if (shape != null) {
				val at = box ?: base.offset(shiftX, shiftY, shiftZ).also { box = it }
				shape.calculateMaxDistance(axis, at, distance)
			} else if (box != null) {
				fullCubeMaxDistance(axis, box!!, distance, positions[index * 3], positions[index * 3 + 1], positions[index * 3 + 2])
			} else {
				fullCubeMaxDistance(
					axis, base.minX + shiftX, base.minY + shiftY, base.minZ + shiftZ, base.maxX + shiftX, base.maxY + shiftY, base.maxZ + shiftZ,
					distance, positions[index * 3], positions[index * 3 + 1], positions[index * 3 + 2],
				)
			}
		}
		return distance
	}

	fun maxOffset(axis: Direction.Axis, box: Box, maxDist: Double): Double {
		var distance = maxDist
		for (index in 0 until size) {
			if (abs(distance) < Vanilla.COLLISION_EPSILON) return 0.0
			val shape = shapes[index]
			distance = if (shape != null) {
				shape.calculateMaxDistance(axis, box, distance)
			} else {
				fullCubeMaxDistance(axis, box, distance, positions[index * 3], positions[index * 3 + 1], positions[index * 3 + 2])
			}
		}
		return distance
	}

	fun stepHeights(minY: Double, maximum: Float, base: Float): FloatArray {
		val heights = HashSet<Float>(4)
		fun offer(point: Double): Boolean {
			val height = (point - minY).toFloat()
			if (height < 0.0F || height == base) return true
			if (height > maximum) return false
			heights += height
			return true
		}
		for (index in 0 until size) {
			val shape = shapes[index]
			if (shape == null) {
				val y = positions[index * 3 + 1].toDouble()
				if (offer(y)) offer(y + 1.0)
			} else {
				val points = shape.getPointPositions(Direction.Axis.Y)
				for (point in 0 until points.size) if (!offer(points.getDouble(point))) break
			}
		}
		return heights.sorted().toFloatArray()
	}

	private fun fullCubeMaxDistance(axis: Direction.Axis, box: Box, maxDist: Double, x: Int, y: Int, z: Int): Double =
		fullCubeMaxDistance(axis, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, maxDist, x, y, z)

	private fun fullCubeMaxDistance(
		axis: Direction.Axis, minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double,
		maxDist: Double, x: Int, y: Int, z: Int,
	): Double {
		val overlaps = when (axis) {
			Direction.Axis.X -> spans(minY, maxY, y) && spans(minZ, maxZ, z)
			Direction.Axis.Y -> spans(minX, maxX, x) && spans(minZ, maxZ, z)
			Direction.Axis.Z -> spans(minX, maxX, x) && spans(minY, maxY, y)
		}
		if (!overlaps) return maxDist
		val low = axis.choose(x, y, z).toDouble()
		if (maxDist > 0.0) {
			val front = axis.choose(maxX, maxY, maxZ)
			if (!(front - Vanilla.COLLISION_EPSILON < low)) return maxDist
			val gap = low - front
			return if (gap >= -Vanilla.COLLISION_EPSILON) min(maxDist, gap) else maxDist
		}
		if (maxDist < 0.0) {
			val back = axis.choose(minX, minY, minZ)
			if (back + Vanilla.COLLISION_EPSILON < low + 1.0) return maxDist
			val gap = low + 1.0 - back
			return if (gap <= Vanilla.COLLISION_EPSILON) max(maxDist, gap) else maxDist
		}
		return maxDist
	}

	private fun spans(min: Double, max: Double, block: Int): Boolean =
		min + Vanilla.COLLISION_EPSILON < block + 1.0 && !(max - Vanilla.COLLISION_EPSILON < block)

	private companion object {
		const val INITIAL_CAPACITY = 16
	}
}
