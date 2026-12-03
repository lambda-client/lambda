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

package com.lambda.pathing.corpus

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ParkourCourseLayout
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.ProbeScenarios.bedrockEnvironment
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.VirtualExecutor
import com.lambda.pathing.fixtures.VirtualSearchClock
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import org.junit.jupiter.api.Tag
import pathing.BedrockFieldLayout
import kotlin.math.atan2
import kotlin.test.Test

/**
 * What extra search throughput buys against the walking body.
 *
 * The virtual clock prices one expansion at the wall time it takes; parallel batches
 * make expansions cheaper by the MEASURED kernel speedup (RolloutParallelScalingTest:
 * 3.74x at 4 threads, 6.87x at 8 on this machine), so the body consumes frames while
 * the search produces proportionally more work. Quality is read off the usual columns.
 * Non-gating report.
 */
@Tag("bedrock-corpus")
class ParallelQualityProbeTest {
    @Test
    fun `tape quality at measured parallel search speeds`() {
        // (parallelism, micros per expansion) -- 640 / measured speedup.
        val settings = listOf(1 to 640L, 4 to 171L, 8 to 93L)
        val scenarios = buildList {
            for (seed in 1..4) {
                val course = ParkourCourseLayout.course(jumps = 20, seed = seed)
                add(Triple("course-$seed", courseEnvironment(course), course.start to course.goal))
            }
            val bedrock = bedrockEnvironment()
            val surface = BedrockFieldLayout.standableSurface(BedrockFieldLayout.solidCells())
            val head = surface.filter { it.x <= 2 }.minByOrNull { it.z * it.z }!!
            val tail = surface.filter { it.x >= BedrockFieldLayout.LENGTH - 3 }.minByOrNull { it.z * it.z }!!
            add(Triple("bedrock-traverse", bedrock, Stance(head.x, head.y, head.z) to Stance(tail.x, tail.y, tail.z)))
        }

        for ((parallelism, micros) in settings) {
            var frames = 0
            var stalled = 0
            var collisions = 0
            var arrived = 0
            var excessSum = 0.0
            var excessCount = 0
            for ((name, environment, endpoints) in scenarios) {
                val (start, goal) = endpoints
                val options =
                    if (name.startsWith("course")) SimpleMoveOptions(maxJumpSpan = 3, maxJumpDrop = 2)
                    else SimpleMoveOptions(maxJumpDrop = 2)
                val moves = moveLibrary(options)
                val planner = CoarsePlanner(environment, moves, start, goal)
                check(planner.repair().converged)
                planner.expandSearchField()
                val route = checkNotNull(planner.routePlan(0L))

                val dx = (goal.x - start.x).toDouble()
                val dz = (goal.z - start.z).toDouble()
                val clock = VirtualSearchClock(microsPerExpansion = micros)
                val executor = VirtualExecutor(clock)
                val outcome = walkHorizon(
                    route, planner,
                    MovementSimulationState.synthetic(
                        profile = PROFILE,
                        position = Vec3d(start.x + 0.5, start.y.toDouble(), start.z + 0.5),
                        rotation = Rotation(Math.toDegrees(atan2(-dx, dz)), 0.0),
                        velocity = Vec3d(0.0, -0.0784, 0.0),
                        onGround = true,
                    ),
                    PROFILE, environment, MotionConstraints(),
                    execution = executor,
                    publish = { path, _ -> executor.offer(path) },
                    started = System.currentTimeMillis(),
                    clock = clock,
                    parallelism = parallelism,
                )
                val path = (outcome as? PathPlanResult.Planned)?.path
                if (path != null && !path.partial) {
                    arrived++
                    val tape = path.plan.frames
                    frames += tape.size
                    collisions += tape.count { it.state.horizontalCollision }
                    stalled += stalledFrames(tape.map { it.state.velocity.horizontalLength() })
                    if (path.excessRatio.isFinite()) {
                        excessSum += (path.excessRatio - 1.0) * 100
                        excessCount++
                    }
                }
            }
            println(
                "[quality] threads=%-2d arrived=%d/%d frames=%-5d excess=%+.1f%% collisions=%d stalled=%d".format(
                    parallelism, arrived, scenarios.size, frames,
                    if (excessCount > 0) excessSum / excessCount else 0.0, collisions, stalled,
                ),
            )
        }
    }

    private fun stalledFrames(speeds: List<Double>): Int {
        val stopped = MotionConstraints.STOPPED_SPEED
        var total = 0
        var run = 0
        speeds.forEachIndexed { index, speed ->
            if (speed <= stopped) run++ else {
                if (run >= 4) total += run
                run = 0
            }
        }
        return total
    }

    private fun courseEnvironment(course: ParkourCourseLayout.Course): SnapshotSimulationEnvironment =
        SnapshotSimulationEnvironment.synthetic(
            bounds = SimulationSnapshotBounds(
                course.pads.minOf { it.x } - 4, 90, course.pads.minOf { it.z } - 6,
                course.pads.maxOf { it.x } + 4, 120, course.pads.maxOf { it.z } + 6,
            ),
            blocks = course.pads.associate {
                BlockPos(it.x, it.y, it.z) to SnapshotBlockPhysics(
                    ParkourCourseLayout.PadShape.BLOCK.shape(), coarseVoxel = CoarseVoxel.FULL_BLOCK,
                )
            },
        )

}
