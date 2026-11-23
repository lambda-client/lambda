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
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.search.MotionPlanResult
import com.lambda.pathing.search.SearchLoop
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The live parkour flake: a leg boundary settles the body to rest at the lip of a
 * span-3 rise-1 gap. The coarse edge assumes cruise entry speed; a standing start
 * with half a block of run-up cannot reach it, and the walk strands unless the
 * search can synthesize a run-up.
 */
class StandingStartJumpTest {
    @Test
    fun `standing at the lip of a span-3 rise-1 gap still certifies`() {
        certifies(gapWorld(), goal = Stance(3, 2, 0))
    }

    @Test
    fun `standing at the lip of a span-4 gap synthesizes a run-up`() {
        certifies(wideGapWorld(), goal = Stance(4, 1, 0))
    }

    @Test
    fun `standing at the lip of a span-4 rise-1 gap certifies after a run-up`() {
        certifies(runUpWorld(), goal = Stance(4, 2, 0))
    }

    @Test
    fun `standing at the lip of a four-wide gap certifies after a run-up`() {
        certifies(fourWideWorld(), goal = Stance(5, 1, 0))
    }

    private fun fourWideWorld(): SnapshotSimulationEnvironment {
        val blocks = buildMap {
            for (x in -6..0) for (z in -2..2) put(BlockPos(x, 0, z), SnapshotBlockPhysics.FULL_CUBE)
            // four air blocks: launched from rest only after a run-up across the take-off cell
            put(BlockPos(5, 0, 0), SnapshotBlockPhysics.FULL_CUBE)
        }
        return SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-7, -1, -4, 8, 6, 3),
            blocks,
        )
    }

    @Test
    fun `a settled centre start clears a rise-1 gap onto a one-wide pad`() {
        // The live parkour trap: settled mid-cell (not at the lip) after a hold,
        // facing a span-3 rise-1 edge onto a lone pad. Marginal low-entry arcs
        // arrive at pad height exactly at its near edge and clip the face; the
        // solver must price them infeasible so a run-up gets synthesized instead.
        val blocks = buildMap {
            for (x in -6..0) for (z in -2..2) put(BlockPos(x, 0, z), SnapshotBlockPhysics.FULL_CUBE)
            put(BlockPos(3, 1, 0), SnapshotBlockPhysics.FULL_CUBE)
        }
        val environment = SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-7, -1, -4, 8, 6, 3),
            blocks,
        )
        certifies(environment, goal = Stance(3, 2, 0), initialX = 0.5)
    }

    private fun runUpWorld(): SnapshotSimulationEnvironment {
        val blocks = buildMap {
            for (x in -6..0) for (z in -2..2) put(BlockPos(x, 0, z), SnapshotBlockPhysics.FULL_CUBE)
            // span-4 rise-1 over void: launched from rest only after a run-up across the take-off cell
            put(BlockPos(4, 1, 0), SnapshotBlockPhysics.FULL_CUBE)
        }
        return SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-7, -1, -4, 8, 6, 3),
            blocks,
        )
    }

    @Test
    fun `a hopeless route edge is flowed around without touching the coarse graph`() {
        val environment = detourWorld()
        val start = Stance(0, 1, 0)
        val goal = Stance(5, 1, 0)
        // the direct four-gap is real, so it is left out to keep the phantom post on the coarse line
        val moves = moveLibrary(SimpleMoveOptions(maxJumpSpan = 4))
        val planner = CoarsePlanner(environment, moves, start, goal)
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = requireNotNull(planner.routePlan(1L))
        assertTrue(
            route.nodes.size == 3 && route.nodes[1] == Stance(3, 2, 0),
            "the direct line through the post must win the coarse route: ${route.nodes}",
        )

        val initial = resting(Vec3d(0.5, 1.0, 0.5), -90.0)
        val result = walkHorizon(
            route, planner, initial, PROFILE, environment, MotionConstraints(),
            publish = { _, _ -> },
            started = 0L,
        )
        val planned = assertIs<PathPlanResult.Planned>(
            result,
            "the walk must certify a detour trajectory over the pads",
        )
        assertTrue(!planned.path.partial, "the detour must reach the goal, not park short")
        assertTrue(
            planned.path.route.nodes.size == 3,
            "the coarse route stays the direct jump — it is a lower bound, not a promise: " +
                "${planned.path.route.nodes}",
        )
        val minZ = planned.path.plan.frames.minOf { it.state.position.z }
        assertTrue(
            minZ < -1.0,
            "the certified trajectory must detour over the pads at z=-2: minZ=$minZ",
        )
    }

    private fun detourWorld(): SnapshotSimulationEnvironment {
        val blocks = buildMap {
            for (x in -6..0) for (z in -2..2) put(BlockPos(x, 0, z), SnapshotBlockPhysics.FULL_CUBE)
            // direct line: a span-3 rise-1 hop onto a phantom pad -- the coarse layer
            // reads a standable cell, the collision shape is empty, so every direct
            // arc falls straight through. The mis-capture class live walks meet on
            // streamed terrain, and deterministically hopeless: the trajectory must
            // flow around it while the coarse route keeps believing in it.
            put(
                BlockPos(3, 1, 0),
                SnapshotBlockPhysics(
                    VoxelShapes.empty(),
                    coarseVoxel = CoarseVoxel.FULL_BLOCK,
                ),
            )
            put(BlockPos(5, 0, 0), SnapshotBlockPhysics.FULL_CUBE)
            put(BlockPos(-1, 1, 0), SnapshotBlockPhysics.FULL_CUBE)
            put(BlockPos(-1, 2, 0), SnapshotBlockPhysics.FULL_CUBE)
            // detour pads: two short hops at z=-2 route around the post entirely
            put(BlockPos(2, 0, -2), SnapshotBlockPhysics.FULL_CUBE)
            put(BlockPos(4, 0, -2), SnapshotBlockPhysics.FULL_CUBE)
        }
        return SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-7, -1, -5, 8, 6, 3),
            blocks,
        )
    }

    private fun certifies(
        environment: SnapshotSimulationEnvironment,
        goal: Stance,
        initialX: Double = 0.93,
    ): MotionPlanResult.Success {
        val start = Stance(0, 1, 0)
        val moves = moveLibrary(SimpleMoveOptions())
        val planner = CoarsePlanner(environment, moves, start, goal)
        assertTrue(planner.repair().converged, "coarse search must converge")
        planner.expandSearchField()
        val route = requireNotNull(planner.routePlan(1L)) { "coarse route must exist" }
        assertTrue(
            route.edges.any { it.launch != null },
            "fixture must route across the gap by launching: ${route.nodes}",
        )

        // Settled standing start AT the lip — where a braking stop actually leaves the
        // body after walking in: past every launch offset, with no run-up left.
        val initial = resting(Vec3d(initialX, 1.0, 0.5), -90.0)
        val result = SearchLoop(
            route, moves.catalog, planner.valueField(), initial, PROFILE, environment,
            MotionConstraints(),
        ).run()
        return assertIs<MotionPlanResult.Success>(
            result,
            "a standing start at the lip must certify the gap",
        )
    }

    private fun gapWorld(): SnapshotSimulationEnvironment {
        val blocks = buildMap {
            // run-up platform: x in -6..0 at y=0 (stand on y=1)
            for (x in -6..0) for (z in -2..2) put(BlockPos(x, 0, z), SnapshotBlockPhysics.FULL_CUBE)
            // gap at x=1..2 over void; landing is a single pad one block higher
            put(BlockPos(3, 1, 0), SnapshotBlockPhysics.FULL_CUBE)
        }
        return SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-7, -1, -4, 7, 6, 3),
            blocks,
        )
    }

    private fun wideGapWorld(): SnapshotSimulationEnvironment {
        val blocks = buildMap {
            for (x in -6..0) for (z in -2..2) put(BlockPos(x, 0, z), SnapshotBlockPhysics.FULL_CUBE)
            // gap at x=1..3 over void; flat landing pad at x=4
            put(BlockPos(4, 0, 0), SnapshotBlockPhysics.FULL_CUBE)
        }
        return SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-7, -1, -4, 8, 6, 3),
            blocks,
        )
    }

}
