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

package com.lambda.pathing.planning

import com.lambda.pathing.core.Stance
import com.lambda.pathing.search.plan.PublishedPath

data class RehearsalPoint(val millis: Long, val frames: Int, val label: String)

data class RehearsalView(val history: List<RehearsalPoint>, val progress: String, val finished: Boolean, val temperature: Double? = null)

internal class Rehearsal(val waypoints: List<Stance>) {
	@Volatile
	var history: List<RehearsalPoint> = emptyList()
		private set

	@Volatile
	var best: PublishedPath? = null
		private set

	@Volatile
	var progress: String = "planning the spine"

	@Volatile
	var finished = false

	@Volatile
	var temperature: Double? = null

	var performRequested = false

	@Volatile
	var performing = false

	var restarts = 0

	val bestFrames: Int? get() = best?.plan?.tape?.frameCount

	fun view(): RehearsalView = RehearsalView(history, progress, finished, temperature)

	fun record(point: RehearsalPoint, path: PublishedPath): Boolean {
		val current = best
		if (current != null && path.plan.tape.frameCount >= current.plan.tape.frameCount) return false
		best = path
		history = history + point
		return true
	}
}
