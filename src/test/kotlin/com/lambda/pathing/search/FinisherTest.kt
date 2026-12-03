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

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.rollout.SimulatedTrajectoryFrame
import com.lambda.pathing.rollout.TrajectoryRollout
import com.lambda.pathing.rollout.TrajectoryRolloutTermination
import com.lambda.pathing.search.expansion.GatedRollout
import com.lambda.pathing.search.expansion.RolloutGate
import com.lambda.pathing.search.expansion.RoutePoints
import com.lambda.pathing.search.expansion.RouteState
import com.lambda.pathing.search.publication.Finisher
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import io.mockk.every
import io.mockk.mockk
import net.minecraft.util.math.Vec3d
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class FinisherTest {
    private val environment = SnapshotSimulationEnvironment.synthetic(
        SimulationSnapshotBounds(-2, 95, -2, 2, 105, 2), emptyMap(),
    )
    private val field = mockk<ValueField>()
    private val gate = mockk<RolloutGate>()
    private val attempts = AttemptAccumulator(SearchProbe.NONE)
    private val state = MovementSimulationState.synthetic(
        profile = ProbeScenarios.PROFILE, position = Vec3d(0.5, 100.0, 0.5),
        rotation = Rotation(0.0, 0.0), velocity = Vec3d.ZERO, onGround = true,
    )
    private val anchor = ValueAnchor(state, Stance(0, 100, 0), 0, 0, 0, null, emptyList())
    private val frames = listOf(SimulatedTrajectoryFrame(0, MovementSimulationInput(), state))
    private val successful = GatedRollout(
        TrajectoryRollout(state, frames, TrajectoryRolloutTermination.Completed), 0, false, null,
    )

    init {
        every { field.chain(any(), any(), any()) } returns listOf(anchor.stance)
        every { field.reachesGoal(any()) } returns true
        every { field.view } returns environment
        every { gate.run(any(), any(), any(), any(), any(), any()) } returns successful
        every { gate.profile } returns ProbeScenarios.PROFILE
    }

    @Test
    fun `a successful cached finish never enumerates the fallback parameter grid`() {
        var reads = 0
        val brakes = object : AbstractList<Double>() {
            override val size = 7
            override fun get(index: Int): Double {
                reads++
                return 0.25 + index * 0.1
            }
        }
        val config = MotionConstraints(stableStopFrames = 1, brakeDistances = brakes)
        val cached = Finisher(
            field, environment, config, gate, attempts,
            RouteState(CoarseRoutePlan(0L, listOf(anchor.stance), emptyList(), 0.0, emptySet()), environment),
            RoutePoints(environment),
        )
        reads = 0
        assertNotNull(cached.finishFrom(anchor))
        assertEquals(14, reads)
        reads = 0
        assertNotNull(cached.finishFrom(anchor))
        assertEquals(0, reads)
    }
}
