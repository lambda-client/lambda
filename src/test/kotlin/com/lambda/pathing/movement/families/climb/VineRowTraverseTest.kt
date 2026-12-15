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

package com.lambda.pathing.movement.families.climb

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.fixtures.walkFrom
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class VineRowTraverseTest {
	init {
		MinecraftBootstrap.ensure()
	}

	@Test
	fun `a one-high vine row over a drop is crossed holding on`() {
		val environment = vineRow()
		val start = Stance(0, 64, -1)
		val goal = Stance(0, 64, 15)
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions(allowClimbing = true)), start, goal)
		assertTrue(planner.repair().converged, "the coarse search must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the vine row must carry a route")
		assertTrue(route.edges.count { it.movement == MovementId.CLIMB && it.from.y == it.to.y } >= 4, "the route must climb along the vines: ${route.edges}")
		val outcome = walkFrom(route, planner, resting(Vec3d(0.5, 64.0, -0.5), 0.0), environment)
		val path = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the traverse must be certified, got $outcome")
		assertEquals(goal, Stance.of(path.plan.frames.last().state.position, onGround = true))
	}

	private fun vineRow(): SnapshotSimulationEnvironment {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -2..2) for (z in -3..0) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (z in 3..11) {
			for (y in 64..66) blocks[BlockPos(-1, y, z)] = SnapshotBlockPhysics.FULL_CUBE
			blocks[BlockPos(0, 65, z)] = VINE
		}
		for (x in -2..2) for (z in 13..16) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (x in -4..4) for (z in -5..18) blocks[BlockPos(x, 55, z)] = SnapshotBlockPhysics.FULL_CUBE
		return SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-8, 50, -8, 8, 75, 22), blocks)
	}

	private companion object {
		val VINE = SnapshotBlockPhysics(collisionShape = VoxelShapes.empty(), coarseVoxel = CoarseVoxel.CLIMBABLE)
	}
}
