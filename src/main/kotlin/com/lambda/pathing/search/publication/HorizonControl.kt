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

package com.lambda.pathing.search.publication

import com.lambda.pathing.search.SearchConfig
import com.lambda.pathing.search.recovery.StallRecovery
import com.lambda.pathing.search.tree.Escalation
import com.lambda.pathing.search.tree.ExpansionBudget
import com.lambda.pathing.search.tree.Frontier
import com.lambda.pathing.search.tree.Incumbent
import com.lambda.pathing.search.tree.SearchTree
import com.lambda.pathing.search.tree.Solution
import com.lambda.pathing.search.tree.ValueAnchor

internal class HorizonControl(
	private val frontier: Frontier,
	private val incumbent: Incumbent,
	private val escalation: Escalation,
	private val budget: ExpansionBudget,
	private val publications: Publications,
	private val publisher: Publisher,
	private val recovery: StallRecovery,
	private val tree: SearchTree,
	private val searchConfig: SearchConfig,
) {
	private var lastPublishedTip: ValueAnchor? = null

	fun followCursor(executing: Int): Solution? {
		frontier.follow(publications)
		tree.rewindLegs()
		escalation.rewindOnNewRoot()
		incumbent.dropUnadoptable()
		incumbent.arrival?.let { tape -> if (executing >= tape.frames - ARRIVAL_RETURN_FRAMES) return tape }
		incumbent.best?.let { solution ->
			if (tree.routeReachesFinalGoal() && incumbent.ready(solution)) {
				val tipElapsed = publications.tip?.elapsed
				val pressured = tipElapsed != null && tipElapsed - executing <= searchConfig.horizonRunwayFrames
				val closing = pressured && publications.finalWindowClosing(solution.anchor)
				if (incumbent.nearEnd(solution) || closing) publisher.seal(solution)?.let { return it }
			}
		}
		val tip = publications.tip ?: return null
		val urgent = tip.elapsed - executing <= searchConfig.horizonCommitFrames
		if (!urgent) budget.restartWindow()
		val extended = publisher.commit(urgent = urgent, along = incumbent.best?.anchor)
		if (!extended && urgent) {
			incumbent.best?.takeIf { tree.routeReachesFinalGoal() && incumbent.ready(it) }
				?.let { solution -> publisher.seal(solution)?.let { return it } }
		}
		return null
	}

	fun followPublication() {
		if (publications.tip !== lastPublishedTip) {
			lastPublishedTip = publications.tip
			recovery.resetWaitWindow()
			budget.restartWindow()
		}
		if (publications.tip == null) publisher.publishDeferredPlunge()
		if (publications.tip == null && frontier.hasParked) publisher.commit(urgent = false)
		if (publications.tip == null) incumbent.best?.let { publisher.publishFirst(it, sealable = tree.routeReachesFinalGoal()) }
	}

	private companion object {
		const val ARRIVAL_RETURN_FRAMES = 2
	}
}
