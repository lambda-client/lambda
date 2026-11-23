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

package com.lambda.pathing.coarse.edges

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.SharedEdges
import com.lambda.pathing.core.CellBox
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkSectionPos
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SharedEdgesTest {

	@Test
	fun `a wall seen through one leg reroutes every leg sharing the edges`() {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (z in -6..40) for (x in -6..40) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (z in listOf(20, 40)) blocks[BlockPos(WALL_X, 79, z)] = SnapshotBlockPhysics.FULL_CUBE
		val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-10, 58, -10, 44, 90, 44), blocks)
		val moves = moveLibrary(SimpleMoveOptions())
		val waypoint = Stance(0, 64, 30)
		val goal = Stance(30, 64, 30)
		val shared = SharedEdges(listOf(waypoint, goal))
		val first = CoarsePlanner(environment, moves, Stance(0, 64, 0), waypoint, shared = shared)
		val second = CoarsePlanner(environment, moves, waypoint, goal, shared = shared)
		first.repair()
		second.repair()
		val before = checkNotNull(second.routePlan(0L))

		val wall = CellBox(WALL_X..WALL_X, 64..65, 18..42)
		for (z in wall.zs) for (y in wall.ys) {
			val key = ChunkSectionPos.asLong(WALL_X shr 4, y shr 4, z shr 4)
			val section = checkNotNull(environment.sectionAt(key))
			environment.install(key, section.with(WALL_X, y, z, SnapshotBlockPhysics.of(VoxelShapes.fullCube())))
		}
		first.terrainChanged(listOf(wall))
		first.repair()
		second.repair()
		val after = checkNotNull(second.routePlan(0L))
		assertTrue(after.lowerBoundTicks > before.lowerBoundTicks, "the second leg ignores the wall: ${before.lowerBoundTicks} -> ${after.lowerBoundTicks}")

		val fresh = CoarsePlanner(environment, moves, waypoint, goal)
		fresh.repair()
		val expected = checkNotNull(fresh.routePlan(0L))
		assertEquals(expected.lowerBoundTicks, after.lowerBoundTicks, 1e-9, "a shared leg costs the same as a fresh planner")
	}

	private companion object {
		const val WALL_X = 15
	}
}
