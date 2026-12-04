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

import com.lambda.pathing.search.ExecutionFeedback

internal class PlanningSession(@Volatile private var attached: Boolean = true) : ExecutionFeedback {
	@Volatile
	var isCancelled = false
		private set

	var launchRevision: Long = -1L

	var job: PlanningJob? = null

	@Volatile
	private var executionFrame: Int? = null

	@Volatile
	private var adopted: Long = 0L

	@Volatile
	private var refused: Long = 0L

	val reports: Boolean get() = attached && !isCancelled

	fun attach() {
		attached = true
	}

	fun updateExecutionFrame(frame: Int?) {
		executionFrame = frame
	}

	fun adopt(frame: Int, sequence: Long) {
		executionFrame = frame
		adopted = sequence
	}

	fun refuse(sequence: Long) {
		refused = maxOf(refused, sequence)
	}

	override fun cursorFrame(): Int? = if (attached) executionFrame else null

	override fun adoptedSequence(): Long = if (attached) adopted else Long.MAX_VALUE

	override fun refusedSequence(): Long = if (attached) refused else 0L

	fun cancel() {
		isCancelled = true
	}
}
