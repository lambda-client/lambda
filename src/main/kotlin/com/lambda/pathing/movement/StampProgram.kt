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

package com.lambda.pathing.movement

import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.launch.LaunchSolution
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.CoarseVoxelView
import net.minecraft.util.shape.VoxelShape

internal class StampProgram(
	val clauses: List<Clause>,
	val after: Set<VoxelPos>,
	val candidates: List<Candidate>?,
	val behind: Clause?,
	val bendColumns: IntArray,
	val bendGroups: List<List<Candidate>>,
) {
	val cushioned: Boolean = candidates.orEmpty().any { it.cushionOnly } || bendGroups.any { group -> group.any { it.cushionOnly } }

	class Candidate(
		val solution: LaunchSolution,
		val cells: List<VoxelPos>,
		val clipCells: List<VoxelPos>,
		val ticks: Double,
		val standingStart: Boolean,
		val standingStartBehind: Boolean,
		val bonkCells: List<VoxelPos>,
		val cushionOnly: Boolean = false,
	) {
		fun standingStartOn(behindStands: Boolean): Boolean = if (behindStands) standingStartBehind else standingStart
	}

	class Clause(val cells: List<VoxelPos>, val truth: BooleanArray) {
		val classSets: IntArray? = run {
			val sets = IntArray(cells.size)
			var holds = 0
			for (assignment in truth.indices) {
				if (!truth[assignment]) continue
				holds++
				for (index in cells.indices) sets[index] = sets[index] or (1 shl classOf(assignment, index))
			}
			sets.takeIf { holds == 0 || it.fold(1) { product, set -> product * Integer.bitCount(set) } == holds }
		}

		companion object {
			fun of(cells: List<VoxelPos>, test: (CoarseVoxelView) -> Boolean): Clause? {
				val truth = BooleanArray(1 shl (CLASS_BITS * cells.size))
				for (assignment in truth.indices) {
					if (cells.indices.any { classOf(assignment, it) >= VOXELS.size }) continue
					val view = AssignedCells(cells, assignment)
					truth[assignment] = test(view)
					if (view.strayRead) return null
				}
				return Clause(cells, truth)
			}

			fun classOf(assignment: Int, cell: Int): Int = (assignment ushr (CLASS_BITS * cell)) and CLASS_MASK
		}
	}

	private class AssignedCells(private val cells: List<VoxelPos>, private val assignment: Int) : CoarseVoxelView {
		var strayRead = false

		override fun voxel(x: Int, y: Int, z: Int): CoarseVoxel {
			val index = cells.indexOf(VoxelPos(x, y, z))
			if (index < 0) {
				strayRead = true
				return CoarseVoxel.AIR
			}
			return VOXELS[Clause.classOf(assignment, index)]
		}

		override fun collisionShape(x: Int, y: Int, z: Int): VoxelShape? {
			strayRead = true
			return null
		}

		override fun honey(x: Int, y: Int, z: Int): Boolean {
			strayRead = true
			return false
		}
	}

	companion object {
		const val CLASS_BITS = 3
		const val CLASS_MASK = 7

		private val VOXELS = listOf(CoarseVoxel.AIR, CoarseVoxel.FULL_BLOCK, CoarseVoxel.HAZARD, CoarseVoxel.CLIMBABLE, CoarseVoxel.WATER)

		val CLASSES: Int = VOXELS.size

		val CLIMB_CLASS: Int = VOXELS.indexOf(CoarseVoxel.CLIMBABLE)

		val WATER_CLASS: Int = VOXELS.indexOf(CoarseVoxel.WATER)
	}
}
