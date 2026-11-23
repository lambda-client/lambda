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

package com.lambda.pathing.search.expansion

import com.lambda.pathing.core.PlannerThreads
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport

internal class RolloutCrew(workers: Int) : AutoCloseable {
	class Round(val batch: List<AnchorRollout.PreparedRollout>, val rollouts: AnchorRollout) {
		val next = AtomicInteger()
		val unfinished = AtomicInteger(batch.size)
		val failure = AtomicReference<Throwable?>()
	}

	@Volatile
	private var round: Round? = null

	@Volatile
	private var closed = false

	private val threads = List(workers) { index ->
		PlannerThreads.thread("PathPlanner-rollout-$index") { work(adaptive = index >= HOT_WORKERS) }.apply { start() }
	}

	fun run(batch: List<AnchorRollout.PreparedRollout>, rollouts: AnchorRollout) = finish(start(batch, rollouts))

	fun start(batch: List<AnchorRollout.PreparedRollout>, rollouts: AnchorRollout): Round {
		val current = Round(batch, rollouts)
		round = current
		threads.forEach(LockSupport::unpark)
		return current
	}

	fun finish(current: Round) {
		claim(current)
		while (current.unfinished.get() > 0) Thread.onSpinWait()
		current.failure.get()?.let { throw it }
	}

	override fun close() {
		closed = true
		threads.forEach(LockSupport::unpark)
	}

	private fun work(adaptive: Boolean) {
		var seen: Round? = null
		var limit = MAX_SPINS
		while (!closed) {
			var spins = 0
			var current = round
			while (current === seen && !closed) {
				if (spins < limit) {
					spins++
					Thread.onSpinWait()
				} else LockSupport.park(this)
				current = round
			}
			if (adaptive) limit = if (spins < limit) minOf(limit * 2, MAX_SPINS) else maxOf(limit / 2, MIN_SPINS)
			seen = current
			if (current != null) claim(current)
		}
	}

	private fun claim(current: Round) {
		while (true) {
			val index = current.next.getAndIncrement()
			if (index >= current.batch.size) return
			try {
				current.rollouts.execute(current.batch[index])
			} catch (failure: Throwable) {
				current.failure.compareAndSet(null, failure)
			} finally {
				current.unfinished.decrementAndGet()
			}
		}
	}

	private companion object {
		const val HOT_WORKERS = 3

		const val MIN_SPINS = 100

		const val MAX_SPINS = 2_000
	}
}
