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

package com.lambda.pathing.search.tree

import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.core.Stance
import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.expansion.RouteState
import com.lambda.pathing.search.plan.LegSource
import com.lambda.pathing.search.publication.Finisher
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.search.publication.Publisher
import com.lambda.pathing.search.recovery.StallRecovery

internal class SearchTree(
	private val frontier: Frontier,
	private val incumbent: Incumbent,
	private val escalation: Escalation,
	private val visits: VisitIndex,
	private val finisher: Finisher,
	private val budget: ExpansionBudget,
	private val publisher: Publisher,
	private val recovery: StallRecovery,
	private val publications: Publications,
	private val route: RouteState,
	private val legs: LegSource?,
	private val finalGoal: Stance?,
	private val keepsIncumbent: Boolean,
) {
	var repairs = 0
		private set

	private val legRoots = ArrayDeque<ValueAnchor>()
	private var deepestLeg = 0

	fun repairAt(cut: ValueAnchor) {
		frontier.dropDescendants(cut)
		frontier.reRoot(cut)
		rewindLegs()
		publisher.abandonTip()
		repairs++
		incumbent.dropBeyond(cut)
		restartWindow(cut.stance)
		frontier.updateRoute(route.index)
	}

	fun retarget() {
		incumbent.clear()
		publisher.abandonTip()
		val cut = publications.retargetCut()
		if (cut != null) {
			frontier.dropDescendants(cut)
			frontier.reRoot(cut)
			rewindLegs()
			restartWindow(cut.stance)
		}
		frontier.updateRoute(route.index)
	}

	fun restartAt(seed: ValueAnchor) {
		escalation.clearSpent()
		restartWindow(seed.stance)
		frontier.reRoot(seed)
		rewindLegs()
	}

	fun refineFrom(seed: ValueAnchor) {
		seed.retryAll()
		escalation.clearSpent()
		restartWindow(seed.stance)
		frontier.reRoot(seed)
	}

	fun enterLeg(anchor: ValueAnchor, next: CoarseRoutePlan) {
		route.replace(next)
		anchor.legRoot = true
		legRoots.addLast(anchor)
		visits.invalidate()
		if (!keepsIncumbent) incumbent.clear()
		escalation.clearSpent()
		restartWindow(anchor.stance)
		frontier.clear()
		frontier.updateRoute(route.index)
		frontier.reRoot(anchor)
		if (legRoots.size > deepestLeg) {
			deepestLeg = legRoots.size
			recovery.beginLeg()
		}
		publisher.forgetRefusedCommit()
	}

	fun rewindLegs() {
		val root = frontier.root ?: return
		val chain = legs ?: return
		while (legRoots.isNotEmpty() && !root.descendsFrom(legRoots.last())) {
			legRoots.removeLast().legRoot = false
			visits.invalidate()
			route.replace(chain.rewind())
			if (!keepsIncumbent) incumbent.clear()
			escalation.clearSpent()
			restartWindow(root.stance)
			frontier.updateRoute(route.index)
			publisher.forgetRefusedCommit()
		}
	}

	fun routeObstructed(world: WorldLink?): Boolean = world?.obstacles()?.let(route.plan::passes) == true

	fun routeReachesFinalGoal(): Boolean = (legs?.finalGoal ?: finalGoal).let { it == null || route.goal == it }

	fun hasNextLeg(): Boolean = legs?.hasNext() == true

	private fun restartWindow(seed: Stance) {
		finisher.resetSweeps()
		budget.restartWindow()
		escalation.rewindForRestart(seed)
	}
}
