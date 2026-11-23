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

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Hard upper bound on heap allocated per simulated tick.
 *
 * The bound is set from the 7 Sep 2026 baseline with headroom for JIT and GC noise; each
 * physics or world-layer stage that reduces per-tick allocation tightens it. The rollout
 * fixture is the same one the benchmark and the parallel-scaling probe use, so the three
 * numbers stay comparable.
 */
class AllocationGateTest {
    @Test
    fun `allocation per simulated tick stays under the bound`() {
        val fixture = RolloutFixture()
        repeat(2000) { fixture.rolloutOnce(it) }

        val rollouts = 4000
        val ticks = rollouts.toLong() * RolloutFixture.FRAMES
        val samples = (0 until 3).map {
            PlannerBenchmark.allocatedBytes { repeat(rollouts) { i -> fixture.rolloutOnce(i) } } / ticks
        }
        val best = samples.min()
        println("[alloc] bytes/tick samples=$samples best=$best bound=$MAX_BYTES_PER_TICK")
        assertTrue(best <= MAX_BYTES_PER_TICK, "allocation per tick $best exceeds bound $MAX_BYTES_PER_TICK")
    }

    companion object {
        const val MAX_BYTES_PER_TICK = 5_000L // 8 Sep 2026: cached support geometry 6,620 -> 3,576; allow JIT headroom
    }
}
