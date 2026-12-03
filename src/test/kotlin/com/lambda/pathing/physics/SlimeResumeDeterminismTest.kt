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

package com.lambda.pathing.physics

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertEquals

/** A rollout resumed from any frame's state must match the continuous one, bit for bit. */
class SlimeResumeDeterminismTest {
    @Test
    fun `resuming from a state snapshot reproduces the continuous rollout`() {
        val blocks = buildMap {
            for (x in -2..2) {
                for (z in -4..2) put(BlockPos(x, 99, z), SnapshotBlockPhysics.FULL_CUBE)
                for (z in 3..8) put(
                    BlockPos(x, 99, z),
                    SnapshotBlockPhysics.of(VoxelShapes.fullCube(), bounceFactor = 1.0, dampensSteppingSpeed = true),
                )
                for (z in 6..8) put(
                    BlockPos(x, 100, z),
                    SnapshotBlockPhysics.of(VoxelShapes.cuboid(0.0, 0.0, 0.0, 1.0, 0.0625, 1.0)),
                )
            }
        }
        val environment = SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-16, 90, -16, 16, 115, 16), blocks,
        )
        val inputs = buildList {
            repeat(2) { add(MovementSimulationInput(forward = 1.0, sprint = true, rotation = Rotation(0.0, 0.0))) }
            add(MovementSimulationInput(forward = 1.0, sprint = true, jump = true, rotation = Rotation(0.0, 0.0)))
            repeat(20) { add(MovementSimulationInput(forward = 1.0, sprint = true, rotation = Rotation(0.0, 0.0))) }
            repeat(30) { add(MovementSimulationInput(rotation = Rotation(0.0, 0.0))) }
        }
        val initial = resting(Vec3d(0.5, 100.0, 0.5))
        val continuous = MovementSimulator(PROFILE, environment, initial)
        val states = inputs.map { continuous.tickMovement(it) }

        for (resumeAt in inputs.indices) {
            val resumed = MovementSimulator(PROFILE, environment, if (resumeAt == 0) initial else states[resumeAt - 1])
            for (frame in resumeAt until inputs.size) {
                val state = resumed.tickMovement(inputs[frame])
                assertEquals(
                    states[frame].position, state.position,
                    "resume@$resumeAt frame $frame position",
                )
                assertEquals(
                    states[frame].velocity, state.velocity,
                    "resume@$resumeAt frame $frame velocity",
                )
            }
        }
    }

}
