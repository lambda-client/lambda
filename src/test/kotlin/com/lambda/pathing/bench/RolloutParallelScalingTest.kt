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

package com.lambda.pathing.bench

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.center
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.movement.LaunchTrigger
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.control.SegmentFollowerProgram
import com.lambda.pathing.movement.launch.LaunchSolver
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.rollout.TrajectoryRolloutEngine
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import org.junit.jupiter.api.Tag
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test

/**
 * How the rollout kernel -- the search's dominant cost -- scales across threads.
 *
 * A rollout is ~40 simulator ticks over an immutable snapshot: pure reads plus
 * per-rollout allocation. If this scales, batch-parallel expansion (roll the top-K
 * frontier decisions concurrently, admit in rank order to stay deterministic) is worth
 * building; if it does not, the bottleneck is allocation or memory bandwidth and the
 * parallelism story ends here. Non-gating report.
 */
@Tag("bench")
class RolloutParallelScalingTest {
    @Test
    fun `rollout throughput across thread counts`() {
        val pads = buildMap {
            for (x in -2..40) for (z in -2..2) put(BlockPos(x, 99, z), SnapshotBlockPhysics.FULL_CUBE)
            for (x in 0..36 step 4) put(BlockPos(x, 100, 0), SnapshotBlockPhysics.FULL_CUBE)
        }
        val environment = SnapshotSimulationEnvironment.synthetic(
            bounds = SimulationSnapshotBounds(-6, 90, -6, 44, 120, 6),
            blocks = pads,
        )
        val from = Stance(0, 100, 0)
        val to = Stance(3, 100, 1)
        val solution = LaunchSolver.solve(from, to).first()

        fun rolloutOnce(seed: Int) {
            val initial = MovementSimulationState.synthetic(
                profile = PROFILE,
                position = Vec3d(from.x + 0.4 + (seed % 8) * 0.025, from.y.toDouble(), from.z + 0.5),
                rotation = Rotation(-90.0 + (seed % 5), 0.0),
                velocity = Vec3d(0.05 + (seed % 4) * 0.03, -0.0784, 0.0),
                onGround = true,
            )
            val program = SegmentFollowerProgram(
                nodes = listOf(from, to).map { it.center() },
                sprint = solution.sprint,
                lookAheadNodes = 1,
                launch = LaunchTrigger(seed % 3),
                turning = MotionConstraints().turning,
                holdTicks = solution.heldForwardTicks,
            )
            TrajectoryRolloutEngine.rollout(initial, PROFILE, environment, program, frameCount = 40)
        }

        repeat(2000) { rolloutOnce(it) } // warmup: JIT + allocation paths

        val work = 24_000
        var single = 0.0
        for (threads in listOf(1, 2, 4, 8, 12)) {
            val pool = Executors.newFixedThreadPool(threads)
            val counter = AtomicInteger()
            val started = System.nanoTime()
            repeat(threads) {
                pool.submit {
                    while (true) {
                        val index = counter.getAndIncrement()
                        if (index >= work) break
                        rolloutOnce(index)
                    }
                }
            }
            pool.shutdown()
            check(pool.awaitTermination(120, TimeUnit.SECONDS))
            val seconds = (System.nanoTime() - started) / 1e9
            val perSecond = work / seconds
            if (threads == 1) single = perSecond
            println("[scaling] threads=%-2d rollouts/s=%,.0f speedup=%.2fx efficiency=%.0f%%".format(
                threads, perSecond, perSecond / single, 100.0 * perSecond / single / threads,
            ))
        }
    }

}
