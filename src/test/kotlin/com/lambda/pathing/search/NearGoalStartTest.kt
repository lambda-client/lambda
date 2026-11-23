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

package com.lambda.pathing.search

// A search must be able to BEGIN inside finishing range of the goal: a partial tape
// legally stops within a few blocks of it, and the successor leg roots there.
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

class NearGoalStartTest {
    @Test
    fun `a start two blocks from the goal still certifies a tape`() {
        val blocks = buildMap {
            for (x in -4..4) for (z in -4..12) put(BlockPos(x, 99, z), SnapshotBlockPhysics.FULL_CUBE)
        }
        val environment = SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-8, 90, -8, 8, 115, 16), blocks,
        )
        val moves = moveLibrary()
        val start = Stance(2, 100, 8)
        val goal = Stance(0, 100, 10)
        val planner = CoarsePlanner(environment, moves, start, goal)
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L))

        val outcome = walkFrom(route, planner, resting(Vec3d(2.5, 100.0, 8.5), -135.0), environment)
        assertTrue(outcome is PathPlanResult.Planned, "expected a certified tape, got $outcome")
    }

}
