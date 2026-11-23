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

import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs

class GapDropJumpTest {
    @Test
    fun `a gap the body cannot walk off across is jumped`() {
        for (seed in listOf(28, 33, 36, 39, 40)) {
            val course = ProbeScenarios.parkour(seed)
            val options = course.options.copy(maxDropSpan = SimpleMoveOptions.FULL_DROP_SPAN)
            val scenario = ProbeScenarios.Scenario(course.name, course.environment, course.start, course.goal, options)
            val path = assertIs<PathPlanResult.Planned>(ProbeScenarios.plan(scenario).result, course.name).path
            assertFalse(path.partial, course.name)
        }
    }
}
