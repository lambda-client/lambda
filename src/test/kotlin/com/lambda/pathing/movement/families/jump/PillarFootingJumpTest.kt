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

package com.lambda.pathing.movement.families.jump

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertTrue

class PillarFootingJumpTest {
	@Test
	fun `a slab under a lone pillar keeps the level four-gap off it`() {
		val blocks = buildMap {
			put(BlockPos(0, 0, 0), SnapshotBlockPhysics.FULL_CUBE)
			put(BlockPos(0, -1, 0), SnapshotBlockPhysics.of(VoxelShapes.cuboid(0.0, 0.0, 0.0, 1.0, 0.5, 1.0)))
			put(BlockPos(5, 0, 0), SnapshotBlockPhysics.FULL_CUBE)
		}
		val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-3, -3, -3, 8, 6, 3), blocks)
		val moves = moveLibrary(SimpleMoveOptions())
		val edges = moves.templates
			.filter { it.movement == MovementId.JUMP && it.dx == 5 && it.dy == 0 && it.dz == 0 }
			.mapNotNull { it.edge(environment.cursor(), Stance(0, 1, 0)) }
		assertTrue(edges.isNotEmpty(), "a slab two below the stance never reaches the floor cell")
	}
}
