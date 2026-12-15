/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.lambda.pathing.movement.families.climb

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The parkour move the vocabulary never had: jump a one-block gap INTO a ladder hung
 * on a pillar face, climb it, and exit onto the pillar top. Jump templates demand a
 * standable landing, so the mid-wall ladder cell was never a legal target -- the graph
 * could stand there (climbing occupies climbable cells) and the simulator could grab,
 * but no edge crossed the gap. [LadderCatchMovement] is that edge.
 */
class LadderCatchTest {
    private fun environment(): SnapshotSimulationEnvironment {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        // Launch pad: stance (0, 10, 0).
        for (x in -1..1) for (z in -1..0) blocks[BlockPos(x, 9, z)] = SnapshotBlockPhysics.FULL_CUBE
        // The gap at z = 1 falls into the void. The pillar is the column at z = 3,
        // with the ladder hung on its face in the z = 2 cells.
        for (y in 5..13) blocks[BlockPos(0, y, 3)] = SnapshotBlockPhysics.FULL_CUBE
        for (y in 6..14) blocks[BlockPos(0, y, 2)] = LADDER
        return SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-16, 0, -16, 16, 30, 16), blocks,
        )
    }

    private fun moves() = moveLibrary(SimpleMoveOptions(allowClimbing = true))

    @Test
    fun `a gap onto a ladder routes as a catch and climbs out on top`() {
        val environment = environment()
        val planner = CoarsePlanner(environment, moves(), Stance(0, 10, 0), Stance(0, 14, 3))
        assertTrue(planner.repair().converged)
        val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }
        assertTrue(
            route.edges.any { it.movement == MovementId.LADDER_CATCH },
            "the gap is only crossable by catching the ladder; got ${route.edges.map { it.movement }}",
        )
        assertTrue(
            route.edges.any { it.movement == MovementId.CLIMB },
            "the pillar top is only reachable by climbing; got ${route.edges.map { it.movement }}",
        )
    }

    @Test
    fun `the catch is certified end to end`() {
        val environment = environment()
        val planner = CoarsePlanner(environment, moves(), Stance(0, 10, 0), Stance(0, 14, 3))
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }

        val initial = resting(Vec3d(0.5, 10.0, 0.5))
        val outcome = walkHorizon(
            route, planner, initial, PROFILE, environment, MotionConstraints(),
            publish = { _, _ -> },
            started = System.currentTimeMillis(),
        )
        val path = checkNotNull((outcome as? PathPlanResult.Planned)?.path) { "no plan: $outcome" }
        assertTrue(!path.partial, "the walk must arrive on the pillar top")
        val terminal = path.plan.frames.last().state.position
        assertTrue(
            terminal.y > 13.5 && terminal.z > 2.4,
            "the tape must end on the pillar top, ended at $terminal",
        )
    }

    /**
     * A parkour room hangs its ladder off to the side of the platform: three blocks ahead and one across,
     * with no floor between. Catch templates only ran along the axes, so the ladder was unreachable and
     * the route went the long way round or nowhere.
     */
    @Test
    fun `a ladder off to the side of the jump line is caught`() {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        for (x in 1..2) for (z in -2..-1) blocks[BlockPos(x, 9, z)] = SnapshotBlockPhysics.FULL_CUBE
        for (y in 5..13) blocks[BlockPos(0, y, 3)] = SnapshotBlockPhysics.FULL_CUBE
        for (y in 6..14) blocks[BlockPos(0, y, 2)] = LADDER
        val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-16, 0, -16, 16, 30, 16), blocks)
        val planner = CoarsePlanner(environment, moves(), Stance(1, 10, -1), Stance(0, 14, 3))
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }
        val catch = route.edges.firstOrNull { it.movement == MovementId.LADDER_CATCH }
        assertNotNull(catch, "only an off-axis catch reaches the ladder; got ${route.edges.map { it.movement }}")
        assertTrue(catch.to.x != catch.from.x && catch.to.z != catch.from.z, "the catch leaves the axes: $catch")

        val outcome = walkHorizon(
            route, planner, resting(Vec3d(1.5, 10.0, -0.5)), PROFILE, environment, MotionConstraints(),
            publish = { _, _ -> },
            started = System.currentTimeMillis(),
        )
        val path = checkNotNull((outcome as? PathPlanResult.Planned)?.path) { "no plan: $outcome" }
        assertTrue(!path.partial, "the walk must arrive on the pillar top")
        val terminal = path.plan.frames.last().state.position
        assertTrue(terminal.y > 13.5 && terminal.z > 2.4, "the tape must end on the pillar top, ended at $terminal")
    }

    /**
     * CycloneMC's Pride Tower hangs a single rung four blocks ahead and two across from the block the jump
     * leaves: an ordinary sprint jump's reach, but catch templates stopped at three blocks per axis, so the
     * tower had no route at all.
     */
    @Test
    fun `a single rung four blocks out is caught like a level jump`() {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        for (z in -4..0) blocks[BlockPos(0, 9, z)] = SnapshotBlockPhysics.FULL_CUBE
        blocks[BlockPos(-2, 10, 5)] = SnapshotBlockPhysics.FULL_CUBE
        blocks[BlockPos(-2, 10, 4)] = LADDER
        val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-16, 0, -16, 16, 30, 16), blocks)
        val planner = CoarsePlanner(environment, moves(), Stance(0, 10, -4), Stance(-2, 11, 5))
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }
        val catch = assertNotNull(route.edges.firstOrNull { it.movement == MovementId.LADDER_CATCH }, "got ${route.edges.map { it.movement }}")
        assertTrue(maxOf(kotlin.math.abs(catch.to.x - catch.from.x), kotlin.math.abs(catch.to.z - catch.from.z)) >= 4, "the catch spans four blocks: $catch")

        val outcome = walkHorizon(
            route, planner, resting(Vec3d(0.5, 10.0, -3.5)), PROFILE, environment, MotionConstraints(),
            publish = { _, _ -> },
            started = System.currentTimeMillis(),
        )
        val path = checkNotNull((outcome as? PathPlanResult.Planned)?.path) { "no plan: $outcome" }
        assertTrue(!path.partial, "the walk must arrive on the block behind the rung")
        val terminal = path.plan.frames.last().state.position
        assertTrue(terminal.y >= 11.0 && terminal.z > 5.0, "the tape must end on the block behind the rung, ended at $terminal")
    }

    /**
     * Pride Tower's second ladder hangs on two open trapdoors under a wool block and ends one rung below the
     * wool's top. The step off the top rung lands on plain wool, but the trapdoor two cells under the landing
     * sent the check through the footing solver, which looks for a floor under the climber and found none.
     */
    @Test
    fun `a ladder hung on trapdoors steps off its top rung onto the block above them`() {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        for (x in -3..0) for (z in -2..2) blocks[BlockPos(x, 9, z)] = SnapshotBlockPhysics.FULL_CUBE
        for (y in 10..12) blocks[BlockPos(0, y, 0)] = LADDER
        val trapdoor = SnapshotBlockPhysics.of(VoxelShapes.cuboid(0.0, 0.0, 0.0, 3 / 16.0, 1.0, 1.0))
        blocks[BlockPos(1, 10, 0)] = trapdoor
        blocks[BlockPos(1, 11, 0)] = trapdoor
        blocks[BlockPos(1, 12, 0)] = SnapshotBlockPhysics.FULL_CUBE
        val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-16, 0, -16, 16, 30, 16), blocks)
        val planner = CoarsePlanner(environment, moves(), Stance(-2, 10, 0), Stance(1, 13, 0))
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }
        assertTrue(
            route.edges.any { it.movement == MovementId.STEP_UP && it.from == Stance(0, 12, 0) && it.to == Stance(1, 13, 0) },
            "the top rung must step onto the block; got ${route.edges.map { "${it.movement} ${it.from}->${it.to}" }}",
        )

        val outcome = walkHorizon(
            route, planner, resting(Vec3d(-1.5, 10.0, 0.5)), PROFILE, environment, MotionConstraints(),
            publish = { _, _ -> },
            started = System.currentTimeMillis(),
        )
        val path = checkNotNull((outcome as? PathPlanResult.Planned)?.path) { "no plan: $outcome" }
        assertTrue(!path.partial, "the walk must arrive on top of the block")
        val terminal = path.plan.frames.last().state.position
        assertTrue(terminal.y >= 13.0 && terminal.x > 1.0, "the tape must end on top of the block, ended at $terminal")
    }

    /**
     * A body resting inside a ladder's bottom cell faces away from the backing. Pressing forward while it
     * turned carried it sideways at the default turn rate, off the one-wide column and down again.
     */
    @Test
    fun `a climb from rest inside the bottom rung turns to the backing before it pushes`() {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        for (x in -3..0) for (z in -2..2) blocks[BlockPos(x, 9, z)] = SnapshotBlockPhysics.FULL_CUBE
        for (y in 10..12) {
            blocks[BlockPos(0, y, 0)] = LADDER
            blocks[BlockPos(1, y, 0)] = SnapshotBlockPhysics.FULL_CUBE
        }
        val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-16, 0, -16, 16, 30, 16), blocks)
        val planner = CoarsePlanner(environment, moves(), Stance(0, 10, 0), Stance(1, 13, 0))
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }

        val outcome = walkHorizon(
            route, planner, resting(Vec3d(0.5, 10.0, 0.5)), PROFILE, environment, MotionConstraints(),
            publish = { _, _ -> },
            started = System.currentTimeMillis(),
        )
        val path = checkNotNull((outcome as? PathPlanResult.Planned)?.path) { "no plan: $outcome" }
        assertTrue(!path.partial, "the climb must arrive on top of the backing")
        val terminal = path.plan.frames.last().state.position
        assertTrue(terminal.y >= 13.0 && terminal.x > 1.0, "the tape must end on top of the backing, ended at $terminal")
    }

    @Test
    fun `a single rung hung over a gap one above the feet is caught and climbed onto its backing`() {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        for (x in -3..3) for (z in -3..6) blocks[BlockPos(x, 55, z)] = SnapshotBlockPhysics.FULL_CUBE
        for (y in 56..63) blocks[BlockPos(0, y, 2)] = SnapshotBlockPhysics.FULL_CUBE
        for (y in 56..65) blocks[BlockPos(0, y, 0)] = SnapshotBlockPhysics.FULL_CUBE
        blocks[BlockPos(0, 65, 1)] = SnapshotBlockPhysics(collisionShape = VoxelShapes.cuboid(0.0, 0.0, 0.0, 1.0, 1.0, 3 / 16.0), coarseVoxel = CoarseVoxel.CLIMBABLE)
        val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-16, 40, -16, 16, 80, 16), blocks)
        val planner = CoarsePlanner(environment, moves(), Stance(0, 64, 2), Stance(0, 66, 0))
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { planner.routeFailureReport() }
        assertTrue(
            route.edges.any { it.movement == MovementId.LADDER_CATCH && it.to == Stance(0, 65, 1) } &&
                route.edges.any { it.movement == MovementId.CLIMB && it.from == Stance(0, 65, 1) && it.to == Stance(0, 66, 0) },
            "the route must catch the rung and top out onto its backing; got ${route.edges.map { "${it.movement} ${it.from}->${it.to}" }}",
        )
        val outcome = walkHorizon(
            route, planner, resting(Vec3d(0.5, 64.0, 2.5)), PROFILE, environment, MotionConstraints(),
            publish = { _, _ -> },
            started = System.currentTimeMillis(),
        )
        val path = checkNotNull((outcome as? PathPlanResult.Planned)?.path) { "no plan: $outcome" }
        assertTrue(!path.partial, "the walk must arrive on the backing")
        val terminal = path.plan.frames.last().state.position
        assertTrue(terminal.y >= 66.0 && terminal.z < 1.0, "the tape must end on top of the backing, ended at $terminal")
    }

    private companion object {
        val LADDER = SnapshotBlockPhysics(
            collisionShape = VoxelShapes.empty(),
            coarseVoxel = CoarseVoxel.CLIMBABLE,
        )

    }
}
