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

package com.lambda.pathing.debug

import com.lambda.pathing.search.plan.TrajectoryPlan
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.Vec3d
import kotlin.math.floor

class ImprovementDiff(val removed: List<List<Vec3d>>, val added: List<List<Vec3d>>) {
	companion object {
		private const val NEAR = 0.3

		fun of(old: TrajectoryPlan, new: TrajectoryPlan): ImprovementDiff {
			val before = positions(old)
			val after = positions(new)
			var shared = 0
			while (shared < before.size && shared < after.size && before[shared] == after[shared]) shared++
			val from = (shared - 1).coerceAtLeast(0)
			return ImprovementDiff(
				removed = stretchesOff(before, from, cells(after, from)),
				added = stretchesOff(after, from, cells(before, from)),
			)
		}

		private fun positions(plan: TrajectoryPlan): List<Vec3d> = listOf(plan.initialState.position) + plan.frames.map { it.state.position }

		private fun cells(points: List<Vec3d>, from: Int): LongOpenHashSet {
			val cells = LongOpenHashSet()
			for (i in from until points.size) cells.add(key(cell(points[i].x), cell(points[i].y), cell(points[i].z)))
			return cells
		}

		private fun near(cells: LongOpenHashSet, point: Vec3d): Boolean {
			val x = cell(point.x)
			val y = cell(point.y)
			val z = cell(point.z)
			for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) if (key(x + dx, y + dy, z + dz) in cells) return true
			return false
		}

		private fun stretchesOff(points: List<Vec3d>, from: Int, other: LongOpenHashSet): List<List<Vec3d>> {
			val stretches = ArrayList<List<Vec3d>>()
			var start = -1
			for (i in from..points.size) {
				val off = i < points.size && !near(other, points[i])
				if (off && start < 0) start = i
				if (!off && start >= 0) {
					stretches += points.subList((start - 1).coerceAtLeast(from), (i + 1).coerceAtMost(points.size)).toList()
					start = -1
				}
			}
			return stretches
		}

		private fun cell(value: Double): Int = floor(value / NEAR).toInt()

		private fun key(x: Int, y: Int, z: Int): Long = (x.toLong() and 0x1FFFFF shl 42) or (y.toLong() and 0x1FFFFF shl 21) or (z.toLong() and 0x1FFFFF)
	}
}
