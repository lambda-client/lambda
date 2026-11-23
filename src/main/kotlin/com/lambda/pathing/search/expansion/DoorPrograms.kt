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

package com.lambda.pathing.search.expansion

import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.control.Toggling
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.edit.DoorRules
import com.lambda.pathing.world.edit.FlippedView
import com.lambda.pathing.world.edit.ToggleTarget
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.util.math.BlockPos

internal fun ValueField.toggleTargets(chain: List<Stance>, world: CoarseVoxelView, changed: Set<VoxelPos>, holds: Boolean): List<ToggleTarget> {
	var targets: ArrayList<ToggleTarget>? = null
	val touched = HashSet(changed)
	val flipped = Long2ObjectOpenHashMap<SnapshotBlockPhysics>()
	val edges = arrayOfNulls<CoarseEdge>(chain.size)
	val sweeps = arrayOfNulls<List<VoxelPos>>(chain.size)
	fun view(): CoarseVoxelView = if (flipped.isEmpty()) world else FlippedView(world, flipped)
	fun add(cell: VoxelPos, open: Boolean, segment: Int, after: Int = 0) {
		(targets ?: ArrayList<ToggleTarget>().also { targets = it }) += ToggleTarget(BlockPos(cell.x, cell.y, cell.z), open, segment, after)
	}
	fun after(cell: VoxelPos, segment: Int): Int {
		val view = view()
		for (index in segment - 1 downTo 0) {
			val earlier = edges[index] ?: continue
			if (sweeps[index]?.contains(cell) != true) continue
			val checked = replanned(earlier, view, touched)
			if (checked == null || checked.flips.any { (flip, open) -> view.toggleAt(flip.x, flip.y, flip.z)?.open != open }) return index + 1
		}
		return 0
	}
	for (index in 0 until chain.lastIndex) {
		val coarse = edge(chain[index], chain[index + 1]) ?: continue
		val edge = if (touched.isEmpty()) coarse else replanned(coarse, view(), touched) ?: break
		val sweep = sweep(edge)
		edges[index] = edge
		sweeps[index] = sweep
		if (holds) for (cell in sweep) {
			if (cell !in changed || cell in edge.flips) continue
			val toggle = view().toggleAt(cell.x, cell.y, cell.z) ?: continue
			add(cell, toggle.open, index)
		}
		for ((cell, open) in edge.flips) {
			val toggle = view().toggleAt(cell.x, cell.y, cell.z) ?: continue
			if (toggle.open == open) {
				if (holds) add(cell, open, index)
				continue
			}
			flipped.put(BlockPos.asLong(cell.x, cell.y, cell.z), toggle.physics(open))
			touched += cell
			add(cell, open, index, after(cell, index))
		}
	}
	return targets ?: emptyList()
}

internal class DoorPrograms(private val field: ValueField, private val profile: PlayerPhysicsProfile, private val config: MotionConstraints) {
	fun edited(anchor: ValueAnchor): Set<VoxelPos> = anchor.edits.mapTo(HashSet()) { VoxelPos(it.x, it.y, it.z) }

	fun along(program: ControlProgram, anchor: ValueAnchor, chain: List<Stance>, world: SnapshotSimulationEnvironment): ControlProgram {
		if (!config.openDoors) return program
		val targets = field.toggleTargets(chain, world, edited(anchor), holds = config.closeDoors)
		val originals = if (config.closeDoors) DoorRules.originals(anchor.edits) else null
		val steering = anchor.inputs.lastOrNull()?.steering
		if (targets.isEmpty() && originals.isNullOrEmpty() && steering == null) return program
		return Toggling(program, world, profile, config.turning, targets, chain, originals, steering)
	}

	fun closingBehind(brake: (Double) -> ControlProgram, anchor: ValueAnchor, chain: List<Stance>, world: SnapshotSimulationEnvironment): ControlProgram {
		if (!config.closesDoors || anchor.edits.isEmpty()) return brake(anchor.state.rotation.yaw)
		val steering = anchor.inputs.lastOrNull()?.steering
		val holds = field.toggleTargets(chain, world, edited(anchor), holds = true).filter { world.readBlock(it.pos.x, it.pos.y, it.pos.z)?.toggle?.open == it.open }
		return Toggling(brake(steering?.yaw ?: anchor.state.rotation.yaw), world, profile, config.turning, holds, chain, DoorRules.originals(anchor.edits), steering)
	}
}
