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
import com.lambda.pathing.coarse.Heading
import com.lambda.pathing.debug.PlanDump
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.VirtualExecutor
import com.lambda.pathing.fixtures.VirtualSearchClock
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.search.SearchStats
import minecraft.MinecraftBootstrap
import org.junit.jupiter.api.Tag
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.time.Duration

@Tag("field-dumps")
class FieldDumpCorpusTest {
    @Test
    fun `replay the newest dump of every field case`() {
        val directory = Path.of(System.getenv("PATHING_DUMP_DIR") ?: "run/lambda/pathing-dumps")
        if (!Files.isDirectory(directory)) return println("[dumps] no dump directory at $directory")
        val match = System.getenv("PATHING_DUMP_MATCH")
        val cases = newestPerCase(directory).filter { match == null || it.name.contains(match) }
        var arrived = 0
        var frames = 0
        var unfinished = 0
        var noRoute = 0
        for (dump in cases) {
            val result = try {
                replay(dump)
            } catch (incomplete: IllegalStateException) {
                if (incomplete.message?.startsWith("dump has no") != true) throw incomplete
                println("[dumps] ${dump.name} skipped: ${incomplete.message}")
                continue
            }
            println("[dumps] ${dump.name} $result")
            when (result) {
                is Replay.Arrived -> { arrived++; frames += result.frames }
                is Replay.Unfinished -> unfinished++
                Replay.NoRoute -> noRoute++
            }
        }
        println("[dumps] cases=${cases.size} arrived=$arrived frames=$frames unfinished=$unfinished no-route=$noRoute")
    }

    private sealed interface Replay {
        data class Arrived(val frames: Int, val first: Int, val solutions: Int, val expansions: Long) : Replay {
            override fun toString() = "arrived frames=$frames first=$first solutions=$solutions expansions=$expansions"
        }

        data class Unfinished(val detail: String) : Replay {
            override fun toString() = "unfinished $detail"
        }

        data object NoRoute : Replay {
            override fun toString() = "no-route"
        }
    }

    private fun replay(dump: Path): Replay {
        MinecraftBootstrap.ensure()
        val loaded = PlanDump.read(dump)
        val environment = loaded.environment()
        val planner = CoarsePlanner(environment, moveLibrary(loaded.moveOptions), loaded.start, loaded.goal, heading = loaded.heading ?: inferredHeading(loaded))
        if (!planner.repair(maxExpansions = COARSE_EXPANSIONS).converged) return Replay.NoRoute
        planner.expandField(extraTicks = FIELD_TICKS, timeBudget = Duration.INFINITE, maxExpansions = FIELD_NODES)
        val route = planner.routePlan(0L) ?: return Replay.NoRoute
        val clock = VirtualSearchClock(microsPerExpansion = FIELD_MICROS_PER_EXPANSION)
        val executor = VirtualExecutor(clock)
        val exhaustions = ArrayList<SearchStats>()
        val outcome = walkHorizon(
            route, planner, loaded.initialState, loaded.profile, environment, loaded.searchConfig,
            execution = executor,
            publish = { path, _ -> executor.offer(path) },
            clock = clock,
            started = System.currentTimeMillis(),
            onConcluded = { exhaustions += it },
            parallelism = FIELD_PARALLELISM,
        )
        val path = (outcome as? PathPlanResult.Planned)?.path
        val last = exhaustions.lastOrNull()
        if (path == null || path.partial) {
            return Replay.Unfinished((outcome as? PathPlanResult.Failed)?.reason ?: "partial")
        }
        return Replay.Arrived(
            frames = path.plan.frames.size,
            first = last?.firstSolutionFrames ?: -1,
            solutions = last?.solutionsFound ?: 0,
            expansions = exhaustions.sumOf { it.expansions.toLong() },
        )
    }

    private fun inferredHeading(loaded: PlanDump.Loaded): Heading? {
        if (System.getenv("PATHING_DUMP_HEADING") != "infer") return null
        val dx = (loaded.goal.x - loaded.start.x).toDouble()
        val dz = (loaded.goal.z - loaded.start.z).toDouble()
        val length = hypot(dx, dz)
        return Heading(loaded.goal.x + 0.5, loaded.goal.z + 0.5, dx / length, dz / length, 0.0)
    }

    private fun newestPerCase(directory: Path): List<Path> {
        val newest = LinkedHashMap<String, Path>()
        Files.list(directory).use { paths ->
            paths.filter(PlanDump::isDump).sorted().forEach { dump ->
                val header = PlanDump.useLines(dump) { lines -> lines.take(HEADER_LINES).toList() }
                if (!PlanDump.readable(header.firstOrNull())) return@forEach
                val start = header.firstOrNull { it.startsWith("start ") } ?: return@forEach
                val goal = header.firstOrNull { it.startsWith("goal ") } ?: return@forEach
                newest["$start|$goal"] = dump
            }
        }
        return newest.values.sorted()
    }

    private companion object {
        const val HEADER_LINES = 8
        const val COARSE_EXPANSIONS = 1_000_000
        const val FIELD_TICKS = 36.0
        const val FIELD_NODES = 20_000
        const val FIELD_MICROS_PER_EXPANSION = 83L
        const val FIELD_PARALLELISM = 4
    }
}
