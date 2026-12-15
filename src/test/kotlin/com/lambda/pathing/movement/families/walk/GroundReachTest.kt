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

package com.lambda.pathing.movement.families.walk

import com.lambda.pathing.core.MovementKeys
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroundReachTest {
	init {
		MinecraftBootstrap.ensure()
	}

	private val view = run {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -5..5) for (z in -1..8) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (x in -5..5) for (y in 64..65) blocks[BlockPos(x, y, 2)] = SnapshotBlockPhysics.FULL_CUBE
		SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-8, 58, -8, 8, 70, 12), blocks).cursor()
	}

	private val reach = GroundReach(view, resting(Vec3d(0.5, 64.0, 0.5), 0.0), Stance(0, 64, 0), lowest = 64, maxYawPerFrame = 30.0)

	@Test
	fun `a sprint into a wall two blocks ahead is predicted to hit it`() {
		assertTrue(reach.along(0.0, MovementKeys.FORWARD, sprint = true, ticks = 12).hitsWall(12))
	}

	@Test
	fun `a sprint along the wall hits nothing`() {
		assertFalse(reach.along(-90.0, MovementKeys.FORWARD, sprint = true, ticks = 12).hitsWall(12))
	}

	@Test
	fun `a sprint off the ledge behind is no wall hit`() {
		assertFalse(reach.along(180.0, MovementKeys.FORWARD, sprint = true, ticks = 12).hitsWall(12))
	}
}
