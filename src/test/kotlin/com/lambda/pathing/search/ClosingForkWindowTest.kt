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

import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs

class ClosingForkWindowTest {
    @Test
    fun `an arrival that forks off the running tape is published before its fork passes`() {
        val scenario = ProbeScenarios.Scenario("pillar-goal", ProbeScenarios.bedrockEnvironment(), Stance(1, 63, 1), Stance(77, 67, -8), SimpleMoveOptions())
        val outcome = ProbeScenarios.plan(scenario, initialYaw = 180.0)
        val path = assertIs<PathPlanResult.Planned>(outcome.result).path
        assertFalse(path.partial)
    }
}
