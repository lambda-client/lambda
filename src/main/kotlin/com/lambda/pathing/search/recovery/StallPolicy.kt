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

import com.lambda.pathing.search.ExecutionFeedback
import com.lambda.pathing.search.SearchClock
import com.lambda.pathing.search.SearchConfig
import com.lambda.pathing.search.SearchExit
import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.search.publication.Publisher
import com.lambda.pathing.search.tree.Escalation
import com.lambda.pathing.search.tree.ExpansionBudget
import com.lambda.pathing.search.tree.Frontier
import com.lambda.pathing.search.tree.Incumbent
import com.lambda.pathing.search.tree.SearchTree
import com.lambda.pathing.search.tree.ValueAnchor

internal class StallPolicy(
	private val frontier: Frontier,
	private val incumbent: Incumbent,
	private val escalation: Escalation,
	private val budget: ExpansionBudget,
	private val publisher: Publisher,
	private val recovery: StallRecovery,
	private val tree: SearchTree,
	private val repair: WorldRepair,
	private val execution: ExecutionFeedback,
	private val world: WorldLink?,
	private val clock: SearchClock,
	private val searchConfig: SearchConfig,
) {
	private val live = world != null
	private var refinedSeed: ValueAnchor? = null
	private var idleCursor = -1
	private var idleSlices = 0

	fun stopReason(): SearchExit? = when {
		escalation.detourStalled && incumbent.best == null -> SearchExit.EXHAUSTED
		exhausted() -> SearchExit.EXHAUSTED
		outOfBudget() -> SearchExit.BUDGET
		else -> null
	}

	fun recoverFromDrain(): SearchExit? {
		if (recovery.mayAwaitBlocked()) {
			if (awaitWorld()) {
				repair.sync()
				frontier.wakeBlocked()
				recovery.noteWake(frontier.hasOpen)
			}
			return null
		}
		if (escalation.revive()) return null
		if (!frontier.hasParked && !frontier.hasBlocked && restartFromTape()) return null
		if (!tree.routeReachesFinalGoal() && recovery.mayAwaitRouteExtension()) {
			awaitWorld()
			repair.sync()
			frontier.wakeBlocked()
			return null
		}
		if (frontier.extend()) return null
		val toward = incumbent.best?.takeIf { !incumbent.ready(it) }?.anchor
		if (!frontier.hasParked && toward == null) return SearchExit.DRAINED.takeUnless { refine() || idleUntilArrival() || widen() }
		if (publisher.commit(urgent = true, along = toward) || publisher.commit(urgent = true, along = toward, proven = false)) return null
		return SearchExit.COMMIT_REFUSED.takeUnless { idleUntilArrival() || widen() }
	}

	private fun exhausted(): Boolean {
		if (!frontier.isExhausted || frontier.hasBlocked || escalation.revivable || restartable() || extendable()) return false
		if (refine() || walkingToGoal()) return false
		return !widen()
	}

	private fun outOfBudget(): Boolean {
		if (!budget.exhausted || awaitingArrival() || walkingToGoal()) return false
		return !restartFromTape()
	}

	private fun awaitingArrival(): Boolean = incumbent.isSealed && execution.cursorFrame() != null

	private fun extendable(): Boolean = world != null && !tree.routeReachesFinalGoal()

	private fun walkingToGoal(): Boolean = live && incumbent.best != null && tree.routeReachesFinalGoal()

	private fun restartable(): Boolean = !incumbent.hasSolution && recovery.restartable()

	private fun refine(): Boolean {
		if (!frontier.widenable && !live) return false
		val solution = incumbent.best?.takeIf { tree.routeReachesFinalGoal() } ?: return false
		val executing = execution.cursorFrame() ?: if (live) 0 else return false
		val lead = executing + searchConfig.horizonCommitFrames + Publications.DIVERGENCE_MARGIN_FRAMES
		val seed = solution.anchor.lineFrom(frontier.root).firstOrNull { it.elapsed >= lead } ?: return false
		if (frontier.widenable) frontier.widen() else if (seed === refinedSeed) return false
		refinedSeed = seed
		tree.refineFrom(seed)
		return true
	}

	private fun restartFromTape(): Boolean {
		if (incumbent.best != null) return false
		val seed = recovery.restartSeed() ?: return false
		tree.restartAt(seed)
		return true
	}

	private fun widen(): Boolean {
		if (incumbent.best != null || !escalation.widen(detouring = true)) return false
		recovery.rearm()
		return true
	}

	private fun idleUntilArrival(): Boolean {
		if (!walkingToGoal()) return false
		val best = checkNotNull(incumbent.best)
		if (!incumbent.isSealed && publisher.seal(best) != null) return false
		val executing = execution.cursorFrame() ?: -1
		if (executing != idleCursor) {
			idleCursor = executing
			idleSlices = 0
		}
		if (idleSlices++ >= IDLE_PATIENCE_SLICES) return false
		awaitWorld(forBody = true)
		repair.sync()
		return true
	}

	private fun awaitWorld(forBody: Boolean = false): Boolean {
		val world = world ?: return false
		clock.onWait(StallRecovery.WAIT_SLICE_MILLIS)
		return !(forBody && clock.simulated) && world.await(StallRecovery.WAIT_SLICE_MILLIS)
	}

	private companion object {
		const val IDLE_PATIENCE_SLICES = 5
	}
}
