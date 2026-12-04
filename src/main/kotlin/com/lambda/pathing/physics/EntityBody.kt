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

package com.lambda.pathing.physics

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.util.math.Box
import net.minecraft.util.math.MathHelper
import kotlin.math.abs
import kotlin.math.sqrt

data class EntityBody(val x: Double, val z: Double, val box: Box, val ticksFirst: Boolean)

class EntityBodies(private val bodies: Array<EntityBody>) {
	private val cells = Long2ObjectOpenHashMap<Array<EntityBody>>()
	private val occupied = LongArray(MASK_ROWS)

	val isEmpty: Boolean = bodies.isEmpty()

	init {
		for (body in bodies) {
			for (x in MathHelper.floor(body.box.minX)..MathHelper.floor(body.box.maxX)) for (z in MathHelper.floor(body.box.minZ)..MathHelper.floor(body.box.maxZ)) {
				val key = key(x, z)
				cells.put(key, cells.get(key)?.plus(body) ?: arrayOf(body))
				occupied[x and MASK] = occupied[x and MASK] or (1L shl (z and MASK))
			}
		}
	}

	fun holds(seen: Array<EntityBody>): Boolean = bodies.contentEquals(seen)

	fun all(): List<EntityBody> = bodies.asList()

	fun push(box: Box, x: Double, z: Double, first: Boolean): DoubleArray? {
		var push: DoubleArray? = null
		for (cellX in MathHelper.floor(box.minX)..MathHelper.floor(box.maxX)) for (cellZ in MathHelper.floor(box.minZ)..MathHelper.floor(box.maxZ)) {
			if (occupied[cellX and MASK] ushr (cellZ and MASK) and 1L == 0L) continue
			for (body in cells.get(key(cellX, cellZ)) ?: continue) {
				if (body.ticksFirst != first || !body.box.intersects(box)) continue
				if (MathHelper.floor(maxOf(box.minX, body.box.minX)) != cellX || MathHelper.floor(maxOf(box.minZ, body.box.minZ)) != cellZ) continue
				var dx = body.x - x
				var dz = body.z - z
				var distance = maxOf(abs(dx), abs(dz))
				if (distance < Vanilla.PUSH_MIN_DISTANCE) continue
				distance = sqrt(distance)
				dx /= distance
				dz /= distance
				val scale = minOf(1.0 / distance, 1.0) * Vanilla.PUSH_SPEED
				val sum = push ?: DoubleArray(2).also { push = it }
				sum[0] -= dx * scale
				sum[1] -= dz * scale
			}
		}
		return push
	}

	companion object {
		val NONE = EntityBodies(emptyArray())

		private const val MASK_ROWS = 64

		private const val MASK = MASK_ROWS - 1

		private fun key(x: Int, z: Int): Long = (x.toLong() shl 32) xor (z.toLong() and 0xffffffffL)
	}
}
