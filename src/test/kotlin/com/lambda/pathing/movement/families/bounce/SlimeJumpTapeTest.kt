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

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.VirtualSearchClock
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The certified tape of a walk that jumps onto slime must carry the reflection.
 *
 * The certification replay runs through the tracking view, and that wrapper once
 * delegated every physics read except the bounce factor and the stepping drag -- so
 * certification simulated slime as dead stone: the search's body reflected a landing
 * the replay's body died on, and publication crashed on its own stable-stop invariant.
 */
class SlimeJumpTapeTest {
    @Test
    fun `a planned jump landing on slime reflects in the certified tape`() {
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
        val start = Stance(0, 100, 0)
        val goal = Stance(0, 101, 7)
        val moves = moveLibrary()
        val planner = CoarsePlanner(environment, moves, start, goal)
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }

        val initial = resting(Vec3d(0.5, 100.0, 0.5))
        val clock = VirtualSearchClock()
        val outcome = walkHorizon(
            route, planner, initial, PROFILE, environment, MotionConstraints(),
            execution = clock,
            publish = { _, _ -> },
            started = System.currentTimeMillis(),
            clock = clock,
        )
        val path = checkNotNull((outcome as? PathPlanResult.Planned)?.path) { "no plan: $outcome" }
        assertTrue(!path.partial, "the walk must reach the goal on the carpet")
        assertTrue(
            path.plan.frames.any { it.state.onGround && it.state.velocity.y > 0.2 },
            "a jump landing on slime must reflect in the certified tape",
        )
    }

}
