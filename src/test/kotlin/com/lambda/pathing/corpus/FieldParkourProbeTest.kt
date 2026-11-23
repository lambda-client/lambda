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

import com.lambda.pathing.fixtures.ParkourCourseLayout
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The field protocol, in the harness: generated parkour at production tempo
 * (~600 expansions per body frame), production parallelism. This is the
 * regime where the user measures with a stopwatch, and it is the one no other probe
 * covered -- every corpus probe runs at 78 expansions per frame.
 */
@Tag("bedrock-corpus")
class FieldParkourProbeTest {

    @Test
    fun `generated parkour at field tempo`() {
        var frames = 0
        var bound = 0.0
        for (seed in 1..6) {
            val course = ParkourCourseLayout.course(jumps = 20, seed = seed)
            val scenario = ProbeScenarios.Scenario(
                "field-$seed", courseEnvironment(course), course.start, course.goal,
                SimpleMoveOptions(maxJumpSpan = 3, maxJumpDrop = 2),
            )
            val outcome = ProbeScenarios.plan(scenario, parallelism = 4, microsPerExpansion = 83L)
            val path = (outcome.result as? PathPlanResult.Planned)?.path?.takeIf { !it.partial }
                ?: error("${scenario.name}: field-tempo planning failed: ${outcome.exhaustions.lastOrNull()}")
            frames += path.plan.frames.size
            bound += path.plan.frames.size / path.excessRatio
            println(
                "[field] %-8s frames=%-4d excess=%+5.1f%% expansions=%d".format(
                    scenario.name, path.plan.frames.size, (path.excessRatio - 1.0) * 100,
                    outcome.exhaustions.sumOf { it.expansions.toLong() },
                ),
            )
        }
        println("[field] total frames=%d vs bound=%.0f".format(frames, bound))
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
