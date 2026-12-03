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

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.VirtualExecutor
import com.lambda.pathing.fixtures.VirtualSearchClock
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import org.junit.jupiter.api.Tag
import kotlin.math.atan2
import kotlin.test.Test

@Tag("bedrock-corpus")
class DiagonalZigZagTest {
    @Test
    fun `a diagonal zig zag of lone blocks walks end to end`() {
        val pads = listOf(
            Stance(0, 100, 0), Stance(3, 100, 3), Stance(6, 100, 0),
            Stance(9, 100, 3), Stance(12, 100, 0), Stance(15, 100, 3),
        )
        val environment = SnapshotSimulationEnvironment.synthetic(
            bounds = SimulationSnapshotBounds(-4, 90, -4, 20, 112, 8),
            blocks = pads.associate { BlockPos(it.x, it.y - 1, it.z) to SnapshotBlockPhysics.FULL_CUBE },
        )
        val start = pads.first()
        val goal = pads.last()
        val moves = moveLibrary(SimpleMoveOptions())
        val planner = CoarsePlanner(environment, moves, start, goal)
        check(planner.repair().converged) { "coarse must converge" }
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { "coarse route must exist" }

        val dx = (goal.x - start.x).toDouble()
        val dz = (goal.z - start.z).toDouble()
        val initial = MovementSimulationState.synthetic(
            profile = PROFILE,
            position = Vec3d(start.x + 0.5, start.y.toDouble(), start.z + 0.5),
            rotation = Rotation(Math.toDegrees(atan2(-dx, dz)), 0.0),
            velocity = Vec3d(0.0, -0.0784, 0.0),
            onGround = true,
        )
        val clock = VirtualSearchClock()
        val executor = VirtualExecutor(clock)
        val outcome = walkHorizon(
            route, planner, initial, PROFILE, environment, MotionConstraints(),
            execution = executor,
            publish = { path, _ -> executor.offer(path) },
            started = System.currentTimeMillis(),
            clock = clock,
        )
        val path = (outcome as? PathPlanResult.Planned)?.path
        kotlin.test.assertTrue(
            path != null && !path.partial,
            "the diagonal zig-zag must walk end to end: outcome=${outcome::class.simpleName}",
        )
    }
}
