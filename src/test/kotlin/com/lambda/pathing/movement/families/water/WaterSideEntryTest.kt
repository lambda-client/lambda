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

package com.lambda.pathing.movement.families.water

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.fixtures.walkFrom
import com.lambda.pathing.fixtures.water
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WaterSideEntryTest {
	init {
		MinecraftBootstrap.ensure()
	}

	@Test
	fun `a floating water layer is jumped into from below its level and left over a gap`() {
		val environment = floatingLayer()
		val start = Stance(0, 64, -1)
		val goal = Stance(0, 64, 15)
		val route = certified(environment, start, goal)
		assertTrue(route.any { it.movement == MovementId.FALL && it.to.y > it.from.y && environment.medium(it.to) == Medium.WATER }, "the route must jump up into the layer: $route")
		assertTrue(route.any { it.movement == MovementId.FALL && environment.medium(it.from) == Medium.WATER && it.to.z != it.from.z }, "the route must drift out of the layer: $route")
	}

	@Test
	fun `a water column across a gap is jumped into from the side`() {
		val environment = waterfall()
		val start = Stance(0, 64, 0)
		val goal = Stance(5, 71, 0)
		val route = certified(environment, start, goal)
		assertTrue(route.any { it.movement == MovementId.FALL && it.to.x == COLUMN_X && environment.medium(it.to) == Medium.WATER }, "the route must jump into the column: $route")
	}

	private fun certified(environment: SnapshotSimulationEnvironment, start: Stance, goal: Stance): List<com.lambda.pathing.movement.CoarseEdge> {
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), start, goal)
		assertTrue(planner.repair().converged, "the coarse search must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the water must carry a route")
		val outcome = walkFrom(route, planner, resting(Vec3d(start.x + 0.5, start.y.toDouble(), start.z + 0.5), 0.0), environment)
		val path = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the route must be certified, got $outcome")
		assertEquals(goal, Stance.of(path.plan.frames.last().state.position, onGround = true))
		return route.edges
	}

	private fun SnapshotSimulationEnvironment.medium(stance: Stance): Medium = cursor().medium(stance.x, stance.y, stance.z)

	private fun floatingLayer(): SnapshotSimulationEnvironment {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -2..2) for (z in -3..0) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (z in 3..11) {
			blocks[BlockPos(0, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
			blocks[BlockPos(0, 65, z)] = SnapshotBlockPhysics.water()
		}
		for (x in -2..2) for (z in 13..16) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (x in -4..4) for (z in -5..18) blocks[BlockPos(x, 55, z)] = SnapshotBlockPhysics.FULL_CUBE
		return SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-8, 50, -8, 8, 75, 22), blocks)
	}

	private fun waterfall(): SnapshotSimulationEnvironment {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -3..0) for (z in -2..2) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (y in 58..70) blocks[BlockPos(COLUMN_X, y, 0)] = SnapshotBlockPhysics.water(1.0f)
		blocks[BlockPos(COLUMN_X, 57, 0)] = SnapshotBlockPhysics.FULL_CUBE
		for (x in -4..8) for (z in -4..4) blocks[BlockPos(x, 40, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (x in 4..7) for (z in -1..1) blocks[BlockPos(x, 70, z)] = SnapshotBlockPhysics.FULL_CUBE
		return SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-8, 35, -8, 12, 80, 8), blocks)
	}

	private companion object {
		const val COLUMN_X = 3
	}
}
