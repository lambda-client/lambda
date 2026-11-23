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

import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.planning.PathPlanResult
import org.junit.jupiter.api.Tag
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@Tag("bedrock-corpus")
class PlannerRefactorParityTest {
    @Test
    fun `refactoring preserves complete simulated trajectories`() {
        val rows = ProbeScenarios.all().map { scenario ->
            val outcome = ProbeScenarios.plan(scenario)
            val path = assertIs<PathPlanResult.Planned>(outcome.result, scenario.name).path
            val digest = MessageDigest.getInstance("SHA-256")
            for (frame in path.plan.frames) {
                digest.update("${frame.index}|${frame.input}|${frame.state}\n".toByteArray(Charsets.UTF_8))
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            "${scenario.name} partial=${path.partial} frames=${path.plan.frames.size} " +
                "expansions=${outcome.exhaustions.lastOrNull()?.expansions ?: 0} sha256=$hash"
        }
        val actual = rows.joinToString("\n", postfix = "\n")
        println(actual)
        val expected = checkNotNull(javaClass.getResourceAsStream("/pathing-refactor-parity.txt"))
            .bufferedReader().use { it.readText() }
        assertEquals(expected, actual)
    }
}
