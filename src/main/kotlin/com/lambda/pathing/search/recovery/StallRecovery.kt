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

package com.lambda.pathing.search.recovery

import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.search.tree.Frontier
import com.lambda.pathing.search.tree.ValueAnchor

internal class StallRecovery(
	private val frontier: Frontier,
	private val publications: Publications,
	private val world: WorldLink?,
) {
	private var blockedWaitMillis = 0L
	private var fruitlessWakes = 0

	fun resetWaitWindow() {
		blockedWaitMillis = 0
		fruitlessWakes = 0
	}

	fun mayAwaitBlocked(): Boolean {
		if (frontier.hasParked || !frontier.hasBlocked || world == null) return false
		if (blockedWaitMillis >= MAX_BLOCKED_WAIT_MILLIS || fruitlessWakes >= MAX_FRUITLESS_WAKES) return false
		blockedWaitMillis += WAIT_SLICE_MILLIS
		return true
	}

	fun noteWake(productive: Boolean) {
		if (productive) fruitlessWakes = 0 else fruitlessWakes++
	}

	fun mayAwaitRouteExtension(): Boolean {
		if (world == null) return false
		publications.cursor()?.let { cursor -> return publications.running.let { it != null && cursor < it.brake.elapsed } }
		if (blockedWaitMillis >= MAX_BLOCKED_WAIT_MILLIS) return false
		blockedWaitMillis += WAIT_SLICE_MILLIS
		return true
	}

	var tapeRestarts = 0
		private set

	private val restartedMoving = HashSet<Int>()

	fun beginLeg() = rearm()

	fun rearm() {
		tapeRestarts = 0
		restartedMoving.clear()
	}

	fun restartable(): Boolean = tapeRestarts < MAX_TAPE_RESTARTS && publications.running != null

	fun restartSeed(): ValueAnchor? {
		if (tapeRestarts >= MAX_TAPE_RESTARTS) return null
		val seed = publications.tip?.continuation()?.takeIf { publications.adoptable(it) && restartedMoving.add(it.elapsed) }
			?: publications.running?.holdAnchor((publications.cursor() ?: 0) + Publications.HOLD_LEAD_FRAMES)?.restingChild()?.takeIf(publications::adoptable)
			?: return null
		tapeRestarts++
		return seed
	}

	companion object {
		const val WAIT_SLICE_MILLIS = 200L
		private const val MAX_BLOCKED_WAIT_MILLIS = 4_000L
		private const val MAX_FRUITLESS_WAKES = 2
		private const val MAX_TAPE_RESTARTS = 5
	}
}
