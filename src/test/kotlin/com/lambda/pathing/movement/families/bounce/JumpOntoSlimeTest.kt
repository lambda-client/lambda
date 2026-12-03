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

package com.lambda.pathing.movement.families.bounce

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulator
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertTrue

class JumpOntoSlimeTest {
    @Test
    fun `a sprint jump landing on slime reflects the fall`() {
        val blocks = buildMap {
            for (x in -2..2) {
                for (z in -4..2) put(BlockPos(x, 99, z), SnapshotBlockPhysics.FULL_CUBE)
                for (z in 3..8) put(
                    BlockPos(x, 99, z),
                    SnapshotBlockPhysics.of(VoxelShapes.fullCube(), bounceFactor = 1.0, dampensSteppingSpeed = true),
                )
            }
        }
        val environment = SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-16, 90, -16, 16, 115, 16), blocks,
        )
        val sim = MovementSimulator(
            profile = PROFILE,
            environment = environment,
            initialState = resting(Vec3d(0.5, 100.0, 0.5)),
        )
        var reflected = false
        repeat(16) { frame ->
            val input = MovementSimulationInput(
                forward = 1.0, sprint = true, jump = frame == 2, rotation = Rotation(0.0, 0.0),
            )
            val state = sim.tickMovement(input)
            println("f=$frame pos=${state.position} vy=${state.velocity.y} ground=${state.onGround} support=${state.supportingBlockPos}")
            if (state.velocity.y > 0.2 && frame > 6) reflected = true
        }
        assertTrue(reflected, "the landing on slime must reflect the fall")
    }

}
