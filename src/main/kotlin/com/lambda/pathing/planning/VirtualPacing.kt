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

import com.lambda.pathing.execution.ImprovementArbiter
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.search.ExecutionFeedback
import com.lambda.pathing.search.SearchClock
import com.lambda.pathing.search.plan.PublishedPath

internal class VirtualPacing(private val microsPerExpansion: Long) : SearchClock, ExecutionFeedback {
	private class Offer(val visibleAt: Int, val path: PublishedPath)

	private val queued = ArrayDeque<Offer>()
	private var expansions = 0L
	private var waitedMillis = 0L
	private var running: PublishedPath? = null
	private var began: Int? = null
	private var acked = 0L
	private var declined = 0L

	var holdTicks = 0L
		private set

	override val simulated: Boolean get() = true

	override fun elapsedMillis(): Long = expansions * microsPerExpansion / 1_000 + waitedMillis

	override fun onExpansion() {
		expansions++
	}

	override fun onWait(millis: Long) {
		waitedMillis += millis
	}

	private fun tick(): Int = (elapsedMillis() / MILLIS_PER_TICK).toInt()

	fun offer(path: PublishedPath) {
		queued += Offer(tick() + ADOPTION_LATENCY_TICKS, path)
	}

	override fun adoptedSequence(): Long = acked

	override fun refusedSequence(): Long = declined

	override fun cursorFrame(): Int? {
		val now = tick()
		val tape = running
		val start = began
		if (tape != null && start != null) {
			val overrun = now - start - tape.plan.tape.frameCount
			if (overrun > 0) {
				holdTicks += overrun
				began = start + overrun
			}
		}
		while (queued.isNotEmpty() && queued.first().visibleAt <= now) deliver(queued.removeFirst().path, now)
		val current = running ?: return null
		val from = began ?: return null
		return (now - from).coerceIn(0, current.plan.tape.frameCount)
	}

	private fun deliver(path: PublishedPath, now: Int) {
		val current = running
		val cursor = current?.let { (now - (began ?: now)).coerceIn(0, it.plan.tape.frameCount) }
		when (val verdict = ImprovementArbiter.judge(running = current, cursorFrame = cursor, awaitingObservation = false, offered = path)) {
			ImprovementArbiter.Verdict.BeginFresh -> {
				running = path
				began = now
				acked = path.publicationSequence.toLong()
			}

			is ImprovementArbiter.Verdict.Adopt -> {
				running = path
				acked = path.publicationSequence.toLong()
			}

			is ImprovementArbiter.Verdict.Keep -> declined = maxOf(declined, path.publicationSequence.toLong())

			ImprovementArbiter.Verdict.DeferForObservation -> Unit
		}
	}

	private companion object {
		const val MILLIS_PER_TICK = 1000L / Vanilla.TICKS_PER_SECOND

		const val ADOPTION_LATENCY_TICKS = 1
	}
}
