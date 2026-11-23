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

package com.lambda.pathing.fixtures

import com.lambda.pathing.search.ExecutionFeedback
import com.lambda.pathing.search.SearchClock

class VirtualSearchClock(private val microsPerExpansion: Long = DEFAULT_MICROS_PER_EXPANSION) : SearchClock, ExecutionFeedback {
    private var expansions = 0L
    private var stalledMillis = 0L

    override fun elapsedMillis(): Long = expansions * microsPerExpansion / 1_000 + stalledMillis

    /** Lets [ticks] pass with no expansion, as when the planner thread is starved while the body keeps replaying. */
    fun stall(ticks: Int) {
        stalledMillis += ticks * MILLIS_PER_TICK
    }

    override fun onExpansion() {
        expansions++
    }

    override fun cursorFrame(): Int = (elapsedMillis() / MILLIS_PER_TICK).toInt()

    override fun adoptedSequence(): Long = Long.MAX_VALUE

    override fun refusedSequence(): Long = 0L

    companion object {
        const val DEFAULT_MICROS_PER_EXPANSION = 640L
        private const val MILLIS_PER_TICK = 50L
    }
}
