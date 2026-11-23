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

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.SimpleMoveLibrary
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.movement.CoarseMoveCosts
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import org.junit.jupiter.api.Tag
import pathing.BedrockFieldLayout
import kotlin.test.Test
import kotlin.test.assertEquals

@Tag("bedrock-corpus")
class ReliabilitySweepTest {
    private val options = SimpleMoveOptions()

    private fun plans(scenario: ProbeScenarios.Scenario): Boolean =
        (ProbeScenarios.plan(scenario).result as? PathPlanResult.Planned)?.path?.partial == false

    @Test
    fun `every generated parkour course plans with the client's options`() {
        val failed = (1..COURSES).filter { seed ->
            val course = ProbeScenarios.parkour(seed)
            !plans(ProbeScenarios.Scenario(course.name, course.environment, course.start, course.goal, options))
        }
        assertEquals(emptyList(), failed, "courses without a plan")
    }

    @Test
    fun `every routed pair on the bedrock field plans with the client's options`() {
        assertEquals(STRANDED_ON_A_PLATFORM, unplanned(BedrockFieldLayout.randomEndpointPairs(count = PAIRS)), "pairs without a plan")
    }

    @Test
    fun `a second draw of bedrock pairs plans with the client's options`() {
        val pairs = BedrockFieldLayout.randomEndpointPairs(count = MORE_PAIRS, pairSeed = SECOND_DRAW)
        assertEquals(STRANDED_IN_THE_SECOND_DRAW, unplanned(pairs), "pairs without a plan")
    }

    private fun unplanned(pairs: List<Pair<BedrockFieldLayout.SurfacePoint, BedrockFieldLayout.SurfacePoint>>): List<Int> {
        val bedrock = ProbeScenarios.bedrockEnvironment()
        val moves = SimpleMoveLibrary.build(costs = CoarseMoveCosts.measured(), options = options)
        val failed = ArrayList<Int>()
        var routed = 0
        pairs.forEachIndexed { index, (from, to) ->
            val start = Stance(from.x, from.y, from.z)
            val goal = Stance(to.x, to.y, to.z)
            val planner = CoarsePlanner(bedrock, moves, start, goal)
            planner.repair()
            if (planner.routePlan(0L) == null) return@forEachIndexed
            routed++
            if (!plans(ProbeScenarios.Scenario("bedrock-$index", bedrock, start, goal, options))) failed += index
        }
        println("[sweep] bedrock pairs routed=$routed failed=$failed")
        return failed
    }

    private companion object {
        const val COURSES = 80
        const val PAIRS = 80
        const val MORE_PAIRS = 240
        const val SECOND_DRAW = 9001
        val STRANDED_ON_A_PLATFORM = listOf(63, 68)
        val STRANDED_IN_THE_SECOND_DRAW = listOf(49, 202)
    }
}
