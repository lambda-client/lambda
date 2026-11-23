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

package com.lambda.pathing.movement.families.fall

// The refusal signature from live gametests: a successor leg rooted on a ledge that
// must drop ~3 blocks to a goal adjacent to the landing, reaching within centimeters
// over hundreds of attempts but never certifying a stable stop.
import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.fixtures.walkFrom
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.test.Test
import kotlin.test.assertTrue

class DropToAdjacentGoalTest {
    @Test
    fun `a three block drop to the adjacent goal certifies`() {
        val blocks = buildMap {
            // The arena-deck remnant: a one-block-wide stone ledge at y=99.
            for (z in -8..8) put(BlockPos(8, 99, z), SnapshotBlockPhysics.FULL_CUBE)
            // The landing deck three below, stance y=97, holding the goal.
            for (x in 8..11) for (z in -2..2) put(BlockPos(x, 96, z), SnapshotBlockPhysics.FULL_CUBE)
        }
        val environment = SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-2, 90, -10, 16, 110, 10), blocks,
        )
        val moves = moveLibrary()
        val start = Stance(8, 100, -1)
        val goal = Stance(9, 97, 0)
        val planner = CoarsePlanner(environment, moves, start, goal)
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { "no coarse route" }
        println("[drop] route=${route.nodes.map { "${it.x},${it.y},${it.z}" }}")

        val outcome = walkFrom(route, planner, resting(Vec3d(8.5, 100.0, -0.5), -100.0), environment)
        assertTrue(outcome is PathPlanResult.Planned, "expected a certified tape, got $outcome")
    }

}
