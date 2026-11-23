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

import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.search.expansion.ActionSet

internal class Escalation(
	private val field: ValueField,
	private val frontier: Frontier,
	private val vocabulary: ActionSet,
	private val budget: ExpansionBudget,
	private val maxTemperature: Double,
) {
	var temperature = INITIAL_TEMPERATURE
		private set

	private val exhausted: Boolean get() = temperature >= maxTemperature

	var actionsEpoch = 0
		private set

	private val spentAnchors = ArrayList<ValueAnchor>()

	private var lastResort = false

	private val lastResortCandidates = ArrayList<ValueAnchor>()

	val spent: List<ValueAnchor> get() = spentAnchors

	val revivable: Boolean get() = spentAnchors.isNotEmpty() && !exhausted

	private var progressBaseline = Double.POSITIVE_INFINITY
	private var bestGuideSeen = Double.POSITIVE_INFINITY
	private var heatedAt = 0
	private var escalationRoot: ValueAnchor? = null

	fun next(anchor: ValueAnchor): TrajectoryDecision? = vocabulary.next(anchor, temperature, lastResort, actionsEpoch)

	fun surcharge(anchor: ValueAnchor): Double? = vocabulary.nextSurcharge(anchor, temperature, lastResort, actionsEpoch)

	fun noteGuide(stance: Stance) {
		val guide = field.guide(stance)
		if (guide < bestGuideSeen) bestGuideSeen = guide
		if (bestGuideSeen <= progressBaseline - GUIDE_PROGRESS_HYSTERESIS_TICKS) {
			progressBaseline = bestGuideSeen
			if (cool()) actionsEpoch++
		}
	}

	fun spend(anchor: ValueAnchor) {
		if (!exhausted) spentAnchors += anchor else if (!lastResort) lastResortCandidates += anchor
	}

	fun clearSpent() {
		spentAnchors.clear()
		lastResortCandidates.clear()
	}

	fun admitLastResort(): Boolean {
		if (lastResort) return false
		lastResort = true
		actionsEpoch++
		for (anchor in lastResortCandidates) {
			if (!frontier.canReach(anchor)) continue
			anchor.pendingSurcharge = surcharge(anchor) ?: continue
			frontier.reopen(anchor)
		}
		lastResortCandidates.clear()
		return true
	}

	fun heat() {
		spentAnchors.retainAll { frontier.canReach(it) }
		if (frontier.hasBlocked || budget.count - heatedAt < HEAT_EXPANSIONS) return
		escalate()
	}

	fun revive(): Boolean {
		if (spentAnchors.isEmpty()) return false
		spentAnchors.retainAll { frontier.canReach(it) }
		return escalate()
	}

	private fun escalate(): Boolean {
		heatedAt = budget.count
		if (!raise()) return false
		actionsEpoch++
		spentAnchors.forEach { anchor ->
			surcharge(anchor)?.let { anchor.pendingSurcharge = it }
			frontier.reopen(anchor)
		}
		spentAnchors.clear()
		return true
	}

	fun rewindOnNewRoot() {
		val root = frontier.root ?: return
		if (root === escalationRoot) return
		escalationRoot = root
		heatedAt = budget.count
		if (cool()) actionsEpoch++
		restartProgress(root.stance)
	}

	fun rewindForRestart(seed: Stance) {
		cool()
		actionsEpoch++
		restartProgress(seed)
	}

	private fun raise(): Boolean {
		if (exhausted) return false
		temperature = (temperature * GROWTH).coerceAtMost(maxTemperature)
		return true
	}

	private fun cool(): Boolean {
		if (temperature <= INITIAL_TEMPERATURE) return false
		temperature = (temperature / GROWTH).coerceAtLeast(INITIAL_TEMPERATURE)
		return true
	}

	private fun restartProgress(from: Stance) {
		progressBaseline = Double.POSITIVE_INFINITY
		bestGuideSeen = Double.POSITIVE_INFINITY
		noteGuide(from)
	}

	private companion object {
		const val INITIAL_TEMPERATURE = 0.3

		const val GROWTH = 1.6

		const val HEAT_EXPANSIONS = 120

		const val GUIDE_PROGRESS_HYSTERESIS_TICKS = 2.0
	}
}
