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

import com.lambda.pathing.coarse.CoarsePlanningState
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.streamedSnapshot
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.ChunkSectionPos
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Live-shaped repro: player far from an unstreamed goal on a large flat surface,
 * planning through CoarsePlanningState with the default planning horizon.
 */
class PlanningHorizonRegressionTest {
    private fun snapshot(streamedChunkRadius: Int, center: Stance): SnapshotSimulationEnvironment {
        val floor = ImmutableSnapshotSection.Builder().apply {
            for (x in 0..15) for (z in 0..15) for (y in 0..15) {
                set(x, y, z, if (y <= 4) SnapshotBlockPhysics.FULL_CUBE else SnapshotBlockPhysics.AIR)
            }
        }.build(expectedWrites = 4096)
        val sections = HashMap<Long, ImmutableSnapshotSection>()
        val ccx = center.x shr 4
        val ccz = center.z shr 4
        for (cx in ccx - streamedChunkRadius..ccx + streamedChunkRadius) {
            for (cz in ccz - streamedChunkRadius..ccz + streamedChunkRadius) {
                sections[ChunkSectionPos.asLong(cx, 0, cz)] = floor
            }
        }
        return streamedSnapshot(SimulationSnapshotBounds(-10_000, 0, -10_000, 10_000, 15, 10_000), sections)
    }

    private fun plan(): Pair<CoarsePlanningState, com.lambda.pathing.coarse.CoarseRoutePlan?> {
        val start = Stance(27, 5, -34)
        val goal = Stance(-164, 5, -13)
        val state = CoarsePlanningState(
            view = snapshot(streamedChunkRadius = 10, center = start),
            moveOptions = SimpleMoveOptions(),
            start = start,
            goal = goal,
        )
        state.repairFrom(start)
        val result = state.planner.repair(maxExpansions = 1_000_000)
        println("expansions=${result.processedNodes} nodes=${state.planner.graphSize} converged=${result.converged}")
        val route = state.routePlan(1L, { false }, 1_000_000)
        if (route == null) println("FAILURE report: ${state.planner.routeFailureReport()}")
        return state to route
    }

    @Test
    fun `a route leads toward the unstreamed goal`() {
        val (_, route) = plan()
        val r = assertNotNull(route, "no coarse route toward the unstreamed goal")
        assertTrue(r.nodes.first() == Stance(27, 5, -34))
    }
}

/**
 * The exact live failure of 2026-08-24: a journey created (and retained) while the
 * player stood at the goal is re-planned after the player teleported 280 blocks away.
 * The goal's terrain is granted and streamed, the middle is not.
 */
class RetainedJourneyReplanTest {
    @Test
    fun `re-planning a retained journey from outside streamed range still routes`() {
        val floor = ImmutableSnapshotSection.Builder().apply {
            for (x in 0..15) for (z in 0..15) for (y in 0..15) {
                set(x, y, z, if (y <= 4) SnapshotBlockPhysics.FULL_CUBE else SnapshotBlockPhysics.AIR)
            }
        }.build(expectedWrites = 4096)
        val goal = Stance(-164, 5, -13)
        val firstStart = Stance(-162, 5, -12)
        val teleportedStart = Stance(27, 5, -34)
        // Streamed: 10 chunks around the goal area and 10 around the teleport target;
        // the middle never streamed (the player teleported across it).
        val sections = HashMap<Long, ImmutableSnapshotSection>()
        for (center in listOf(goal, teleportedStart)) {
            val ccx = center.x shr 4
            val ccz = center.z shr 4
            for (cx in ccx - 6..ccx + 6) for (cz in ccz - 6..ccz + 6) {
                sections[ChunkSectionPos.asLong(cx, 0, cz)] = floor
            }
        }
        val snapshot = streamedSnapshot(SimulationSnapshotBounds(-10_000, 0, -10_000, 10_000, 15, 10_000), sections)
        val state = CoarsePlanningState(snapshot, SimpleMoveOptions(), firstStart, goal)
        state.repairFrom(firstStart)
        state.planner.repair(maxExpansions = 1_000_000)
        assertNotNull(state.planner.routePlan(snapshotRevision = 1L), "the near leg must route")

        // The player reaches the goal, then teleports away and asks again.
        state.repairFrom(teleportedStart)
        val result = state.planner.repair(maxExpansions = 1_000_000)
        println("replan expansions=${result.processedNodes} nodes=${state.planner.graphSize} converged=${result.converged}")
        val route = state.routePlan(2L, { false }, 1_000_000)
        if (route == null) println("FAILURE report: ${state.planner.routeFailureReport()}")
        val r = assertNotNull(route, "no coarse route after teleporting away from a retained journey")
        assertTrue(r.nodes.first() == teleportedStart, "route must start at the body, got ${r.nodes.first()}")
    }
}
