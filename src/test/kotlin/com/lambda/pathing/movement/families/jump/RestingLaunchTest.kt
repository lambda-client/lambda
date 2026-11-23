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

import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs

class RestingLaunchTest {
    @Test
    fun `a body at rest beside a wall turns to its take-off line before it jumps`() {
        val scenario = ProbeScenarios.Scenario("resting-launch", ProbeScenarios.bedrockEnvironment(), Stance(117, 64, 3), Stance(98, 66, 5), SimpleMoveOptions())
        for (yaw in listOf(null, 32.0, -100.0)) {
            val outcome = ProbeScenarios.plan(scenario, initialYaw = yaw, initialOffset = 0.62 to 0.5)
            val path = assertIs<PathPlanResult.Planned>(outcome.result, "facing $yaw").path
            assertFalse(path.partial, "facing $yaw")
        }
    }
}
