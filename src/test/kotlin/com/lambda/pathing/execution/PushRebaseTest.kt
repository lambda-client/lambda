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

package com.lambda.pathing.execution

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.ChunkSectionPos
import net.minecraft.util.math.Vec3d
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PushRebaseTest {
    private val environment = SnapshotSimulationEnvironment(
        bounds = SimulationSnapshotBounds(-16, 0, -16, 63, 15, 31),
        sections = buildMap {
            for (sx in -1..3) for (sz in -1..1) put(ChunkSectionPos.asLong(sx, 0, sz), floor())
        },
        defaultBlock = SnapshotBlockPhysics.AIR,
    )

    private fun floor(): ImmutableSnapshotSection = ImmutableSnapshotSection.Builder().apply {
        for (x in 0..15) for (z in 0..15) for (y in 0..15) set(x, y, z, if (y <= 3) SnapshotBlockPhysics.FULL_CUBE else SnapshotBlockPhysics.AIR)
    }.build(expectedWrites = 4096)

    private fun walk(): PublishedPath {
        val start = Stance(2, 4, 0)
        val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), start, Stance(30, 4, 0))
        assertTrue(planner.repair().converged)
        planner.expandSearchField()
        val outcome = walkHorizon(
            checkNotNull(planner.routePlan(0L)), planner, resting(Vec3d(start.x + 0.5, start.y.toDouble(), start.z + 0.5), -90.0), PROFILE,
            environment, MotionConstraints(), publish = { _, _ -> }, started = System.currentTimeMillis(),
        )
        return assertNotNull((outcome as? PathPlanResult.Planned)?.path, "no plan: $outcome")
    }

    @Test
    fun `a push replays the rest of the tape from the pushed state`() {
        val path = walk()
        val from = 20
        val reached = path.plan.frames[from - 1].state
        val pushed = reached.copy(velocity = reached.velocity.add(0.0, 0.0, 0.04))
        val bridge = assertNotNull(rebased(path, from, pushed, environment, 0L), "a small push must keep the tape")
        assertEquals(path.plan.tape.frameCount - from, bridge.plan.tape.frameCount)
        assertEquals(pushed.velocity, bridge.plan.initialState.velocity)
        assertTrue(bridge.partial)
        bridge.plan.frames.forEachIndexed { index, frame ->
            val planned = path.plan.frames[from + index].state.position
            val actual = frame.state.position
            assertTrue(hypot(actual.x - planned.x, actual.z - planned.z) <= 0.5 && abs(actual.y - planned.y) <= 0.25, "frame $index drifted to $actual from $planned")
        }
    }

    @Test
    fun `a profile change that the remaining frames never feel keeps the tape`() {
        val path = walk()
        val from = 20
        val reached = path.plan.frames[from - 1].state
        val graced = PROFILE.copy(dolphinsGrace = true)
        val bridge = assertNotNull(rebased(path, from, reached, environment, 0L, graced), "Dolphin's Grace changes nothing on land")
        assertEquals(graced, bridge.plan.physicsProfile)
        bridge.plan.frames.forEachIndexed { index, frame ->
            assertEquals(path.plan.frames[from + index].state.position, frame.state.position, "frame $index moved under the new profile")
        }
    }

    @Test
    fun `a change that carries the body off the certified line keeps the frames before it leaves`() {
        val path = walk()
        val from = 20
        val reached = path.plan.frames[from - 1].state
        val bridge = assertNotNull(rebased(path, from, reached, environment, 0L, PROFILE.copy(movementSpeed = PROFILE.movementSpeed * 1.6)), "the first frames still follow the line")
        val rest = bridge.plan.frames.last().state
        assertTrue(rest.onGround && rest.velocity.horizontalLength() <= MotionConstraints.STOPPED_SPEED, "the kept frames must coast to rest on the ground: $rest")
        assertTrue(rest.position.x < path.plan.frames.last().state.position.x - 1.0, "only the start of the remaining tape may be kept")
        assertTrue(bridge.partial)
    }

    @Test
    fun `a shove that leaves the certified line is refused`() {
        val path = walk()
        val reached = path.plan.frames[19].state
        assertNull(rebased(path, 20, reached.copy(velocity = reached.velocity.add(0.0, 0.0, 0.6)), environment, 0L))
    }

    @Test
    fun `a server setback rewinds the tape to the frame it was sent back to`() {
        val path = walk()
        val frames = path.plan.frames
        val back = (10..30).filter { !frames[it].state.onGround && frames[it + 1].state.onGround }.minBy { abs(it - 24) }
        val start = back + 1
        val frame = start + 5
        val sentBack = frames[back].state
        assertEquals(start, setbackStart(path.plan, frame, sentBack.position))
        assertEquals(start, setbackStart(path.plan, frame, sentBack.position.add(0.0, 0.0, 0.2)), "a server's own position a little off the tape still matches the recent frame")
        assertNull(setbackStart(path.plan, frame, sentBack.position.add(0.0, 0.0, 0.6)), "a teleport well off the tape matches no frame")
        assertNull(setbackStart(path.plan, start + 35, sentBack.position.add(0.0, 0.0, 0.2)), "an older frame only matches exactly")
        assertEquals(start, setbackStart(path.plan, start + 35, sentBack.position), "an exact match counts however far back")
        assertNull(setbackStart(path.plan, start - 5, sentBack.position), "a setback never lands ahead of the body")

        val stopped = sentBack.copy(velocity = Vec3d(0.0, sentBack.velocity.y, 0.0))
        val plain = assertNotNull(rebased(path, start, stopped, environment, 0L))
        val bridge = assertNotNull(rewound(path, start, stopped, environment, 0L), "the rewound tape is replayed from the setback")
        assertTrue(plain.plan.tape.frameCount < 10, "replayed on schedule, the stopped body falls behind at once")
        assertTrue(bridge.plan.tape.frameCount >= path.plan.tape.frameCount - start, "a few catch-up frames re-sync the run and keep the tape")
        assertTrue(bridge.plan.frames.last().state.position.distanceTo(path.plan.frames.last().state.position) <= 1.0, "the caught-up run ends near the plan's end")
    }

    @Test
    fun `a setback one frame back in the air lands on the server's own position and keeps the run`() {
        val path = walk()
        val frames = path.plan.frames
        val frame = (10 until frames.size - 20).first { !frames[it - 2].state.onGround && frames[it - 2].state.velocity.y > 0.0 }
        val accepted = frames[frame - 2].state
        val server = accepted.copy(position = accepted.position.add(0.03, -0.02, 0.02))
        assertEquals(frame - 1, setbackStart(path.plan, frame, server.position))
        val bridge = assertNotNull(rewound(path, frame - 1, server, environment, 0L), "a one-frame setback keeps the tape")
        assertTrue(bridge.plan.tape.frameCount >= frames.size - frame, "the rewound run keeps the rest of the tape: ${bridge.plan.tape.frameCount} of ${frames.size - frame + 1}")
    }
}
