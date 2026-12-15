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

import com.lambda.pathing.core.Stance
import net.minecraft.util.math.BlockPos

object WaterCells {
	fun openWater(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean {
		return !(!submerged(view, x, y, z) || !openAbove(view, x, y, z) || hangsOverAir(view, x, y, z)) && HORIZONTAL_SIDES.none { side -> keepsBeside(view, x + SIDE_X[side], y, z + SIDE_Z[side]) }
	}

	fun hangsOverAir(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean =
		view.voxel(x, y - 1, z).let { it.medium == Medium.AIR && it.fullyPassable }

	private fun keepsBeside(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean {
		val voxel = view.voxel(x, y, z)
		if (voxel.medium != Medium.WATER) return exit(voxel)
		val above = view.voxel(x, y + 1, z)
		return above.medium != Medium.WATER || !openAbove(view, x, y, z)
	}

	fun exit(voxel: CoarseVoxel): Boolean =
		voxel.medium != Medium.WATER && voxel.medium != Medium.UNKNOWN && (voxel.centerPassable || voxel.partial || voxel.openSides != 0)

	private fun openAbove(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean {
		return view.voxel(x, view.waterTop(x, y + 1, z), z).fullyPassable
	}

	fun aboveOpenWater(view: CoarseVoxelView, stance: Stance): Stance {
		var y = stance.y
		while (openWater(view, stance.x, y, stance.z)) y++
		return if (y == stance.y) stance else Stance(stance.x, y, stance.z)
	}

	fun inOpenColumn(view: CoarseVoxelView, goal: Stance, stance: Stance): Boolean =
		stance.x == goal.x && stance.z == goal.z && stance.y >= goal.y &&
				stance.y < aboveOpenWater(view, goal).y && breathableWithin(view, goal, AIR_REACH_BLOCKS)

	fun sideEntry(view: CoarseVoxelView, fromY: Int, to: Stance): Boolean =
		view.medium(to.x, to.y, to.z) == Medium.WATER && (to.y > fromY || to.y == fromY && view.medium(to.x, to.y + 1, to.z) == Medium.WATER)

	fun submerged(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean =
		view.medium(x, y, z) == Medium.WATER && (view.medium(x, y + 1, z) == Medium.WATER || !view.voxel(x, y + 1, z).fullyPassable)

	fun breathable(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean {
		if (view.medium(x, y, z) != Medium.WATER) return false
		if (view.bubbles(x, y, z)) return true
		if (view.medium(x, y + 1, z) == Medium.WATER || !view.voxel(x, y + 1, z).fullyPassable) return false
		return view.medium(x, y - 1, z) == Medium.WATER || HORIZONTAL_SIDES.none { side -> swimOnly(view, x + SIDE_X[side], y, z + SIDE_Z[side]) }
	}

	private fun swimOnly(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean =
		view.medium(x, y, z) == Medium.WATER && view.medium(x, y + 1, z) != Medium.WATER && !view.voxel(x, y + 1, z).fullyPassable

	fun breathableWithin(view: CoarseVoxelView, from: Stance, reach: Int): Boolean {
		require(reach <= AIR_REACH_BLOCKS)
		if (reach == AIR_REACH_BLOCKS && view.medium(from.x, from.y, from.z) == Medium.WATER) {
			AirField.of(view)?.reaches(view, from.x, from.y, from.z)?.let { return it }
		}
		for (up in 0..reach) {
			val y = from.y + up
			if (breathable(view, from.x, y, from.z)) return true
			if (view.medium(from.x, y, from.z) != Medium.WATER) break
		}
		val scratch = AIR_SCRATCH.get()
		val stamp = scratch.next()
		val seen = scratch.seen
		val queue = scratch.queue
		queue[0] = BlockPos.asLong(from.x, from.y, from.z)
		seen[scratch.index(0, 0, 0)] = stamp
		var head = 0
		var tail = 1
		for (depth in 0..reach) {
			val level = tail
			while (head < level) {
				val cell = queue[head++]
				val x = BlockPos.unpackLongX(cell)
				val y = BlockPos.unpackLongY(cell)
				val z = BlockPos.unpackLongZ(cell)
				if (breathable(view, x, y, z)) return true
				for (side in 0 until 6) {
					val nx = x + SIDE_X[side]
					val ny = y + SIDE_Y[side]
					val nz = z + SIDE_Z[side]
					if (view.medium(nx, ny, nz) != Medium.WATER) {
						if (SIDE_Y[side] == 0 && airRoom(view, nx, ny, nz)) return true
						continue
					}
					if (depth == reach) continue
					val index = scratch.index(nx - from.x, ny - from.y, nz - from.z)
					if (seen[index] == stamp) continue
					seen[index] = stamp
					queue[tail++] = BlockPos.asLong(nx, ny, nz)
				}
			}
			if (tail == level) return false
		}
		return false
	}

	internal fun airSource(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean =
		breathable(view, x, y, z) || HORIZONTAL_SIDES.any { side ->
			val nx = x + SIDE_X[side]
			val nz = z + SIDE_Z[side]
			view.medium(nx, y, nz) != Medium.WATER && airRoom(view, nx, y, nz)
		}

	private fun airRoom(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean =
		exit(view.voxel(x, y, z)) && view.voxel(x, y + 1, z).let { it.medium != Medium.WATER && it.medium != Medium.UNKNOWN && it.centerPassable }

	private class AirScratch {
		val seen = ShortArray(WIDTH * WIDTH * WIDTH)
		val queue = LongArray(WIDTH * WIDTH * WIDTH / 4)
		private var stamp: Short = 0

		fun next(): Short {
			if (stamp == Short.MAX_VALUE) {
				seen.fill(0)
				stamp = 0
			}
			stamp++
			return stamp
		}

		fun index(dx: Int, dy: Int, dz: Int): Int = ((dx + RADIUS) * WIDTH + dy + RADIUS) * WIDTH + dz + RADIUS

		private companion object {
			const val RADIUS = AIR_REACH_BLOCKS + 1
			const val WIDTH = 2 * RADIUS + 1
		}
	}

	private val AIR_SCRATCH: ThreadLocal<AirScratch> = ThreadLocal.withInitial(::AirScratch)

	const val AIR_REACH_BLOCKS = 20

	private val HORIZONTAL_SIDES = intArrayOf(0, 1, 4, 5)

	private val SIDE_X = intArrayOf(1, -1, 0, 0, 0, 0)
	private val SIDE_Y = intArrayOf(0, 0, 1, -1, 0, 0)
	private val SIDE_Z = intArrayOf(0, 0, 0, 0, 1, -1)
}
