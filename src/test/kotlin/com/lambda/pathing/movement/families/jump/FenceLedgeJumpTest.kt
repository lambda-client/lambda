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

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertTrue

class FenceLedgeJumpTest {
	init {
		MinecraftBootstrap.ensure()
	}

	@Test
	fun `a slab ledge with a fence post runs up beside the post and jumps three out one up`() {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -3..3) for (z in -3..7) blocks[BlockPos(x, 55, z)] = SnapshotBlockPhysics.FULL_CUBE
		blocks[BlockPos(0, 63, 0)] = SnapshotBlockPhysics.of(VoxelShapes.cuboid(0.0, 0.5, 0.0, 1.0, 1.0, 1.0))
		val post = SnapshotBlockPhysics.of(VoxelShapes.cuboid(0.375, 0.0, 0.375, 0.625, 1.5, 0.625))
		blocks[BlockPos(0, 64, 0)] = post
		blocks[BlockPos(0, 65, 0)] = post
		for (y in 56..64) blocks[BlockPos(0, y, 4)] = SnapshotBlockPhysics.FULL_CUBE
		val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-16, 40, -16, 16, 80, 16), blocks)
		val start = Stance(0, 64, 0)
		val goal = Stance(0, 65, 4)
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), start, goal)
		assertTrue(planner.repair().converged)
		planner.expandSearchField()
		val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }
		assertTrue(route.edges.any { it.movement == MovementId.JUMP && it.from == start && it.to == goal }, "the ledge must jump the gap; got ${route.edges.map { "${it.movement} ${it.from}->${it.to}" }}")
		val outcome = walkHorizon(
			route, planner, resting(Vec3d(0.95, 64.0, 0.3)), PROFILE, environment, MotionConstraints(),
			publish = { _, _ -> },
			started = System.currentTimeMillis(),
		)
		val path = checkNotNull((outcome as? PathPlanResult.Planned)?.path) { "no plan: $outcome" }
		assertTrue(!path.partial, "the jump must arrive")
		assertTrue(Stance.of(path.plan.frames.last().state.position, onGround = true) == goal, "the tape must end on the target, ended at ${path.plan.frames.last().state.position}")
	}
}
