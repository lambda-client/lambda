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

import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.rollout.TrajectoryDiagnostic
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.plan.LegSource
import com.lambda.pathing.search.publication.FINISH_VALUE_TICKS
import com.lambda.pathing.search.publication.Finisher
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.search.publication.Publisher
import com.lambda.pathing.search.refine.SpineGraft
import com.lambda.pathing.search.tree.Escalation
import com.lambda.pathing.search.tree.ExpansionBudget
import com.lambda.pathing.search.tree.Frontier
import com.lambda.pathing.search.tree.Incumbent
import com.lambda.pathing.search.tree.SearchTree
import com.lambda.pathing.search.tree.Solution
import com.lambda.pathing.search.tree.ValueAnchor
import kotlin.math.ceil

internal class Expansion(
	private val frontier: Frontier,
	private val incumbent: Incumbent,
	private val escalation: Escalation,
	private val budget: ExpansionBudget,
	private val rollouts: AnchorRollout,
	private val crew: RolloutCrew?,
	private val publications: Publications,
	private val publisher: Publisher,
	private val finisher: Finisher,
	private val tree: SearchTree,
	private val route: RouteState,
	private val field: ValueField,
	private val graft: SpineGraft?,
	private val legs: LegSource?,
	private val world: WorldLink?,
	private val probe: SearchProbe,
	private val config: MotionConstraints,
	private val refining: Boolean,
	parallelism: Int,
) {
	private val batchSize = if (parallelism > 1) parallelism * ROLLOUTS_PER_THREAD else 1
	private val live = world != null
	private var ahead: List<AnchorRollout.PreparedRollout>? = null
	private var finishing = false

	val idle: Boolean get() = ahead.isNullOrEmpty()

	fun step(): Boolean {
		val batch = ahead?.takeIf { it.isNotEmpty() } ?: selectBatch() ?: return false
		ahead = null
		expand(batch)
		return !finishing
	}

	fun sweep(anchor: ValueAnchor) {
		if (!tree.hasNextLeg()) finisher.sweep(anchor)?.let(incumbent::offer)
	}

	private fun selectBatch(): List<AnchorRollout.PreparedRollout>? {
		val batch = ArrayList<AnchorRollout.PreparedRollout>(batchSize)
		while (batch.size < batchSize) {
			val entry = frontier.poll() ?: break
			when (judge(entry)) {
				Verdict.SKIP -> continue
				Verdict.FINISH -> return null
				Verdict.EXPAND -> Unit
			}
			val anchor = entry.anchor
			sweepFinish(anchor)
			val action = escalation.next(anchor)
			if (action == null) {
				escalation.spend(anchor)
				continue
			}
			budget.spend()
			escalation.heat()
			val prepared = rollouts.prepare(anchor, action)
			if (prepared == null) {
				apply(anchor, action, Outcome.Rejected(TrajectoryDiagnostic.NoStop(0, 0.0, anchor.speed)))
				reofferOrSpend(anchor)
				continue
			}
			batch += prepared
		}
		return batch
	}

	private enum class Verdict { EXPAND, SKIP, FINISH }

	private fun judge(entry: Frontier.OpenEntry): Verdict {
		val anchor = entry.anchor
		if (!publications.adoptable(anchor)) return Verdict.SKIP
		if (anchor.elapsed >= frontier.end && field.guide(anchor.stance) > FINISH_VALUE_TICKS) {
			frontier.park(entry)
			return Verdict.SKIP
		}
		tree.legArrival?.let { arrival -> if (entry.bound >= arrival.cost) return Verdict.SKIP }
		val best = incumbent.best ?: return Verdict.EXPAND
		if (!tree.routeReachesFinalGoal() && !refining) return Verdict.EXPAND
		val finishable = !live && incumbent.ready(best) && incumbent.nearEnd(best)
		if (entry.bound >= best.score) return if (finishable) Verdict.FINISH else Verdict.SKIP
		return if (finishable && incumbent.stalled) Verdict.FINISH else Verdict.EXPAND
	}

	private fun sweepFinish(anchor: ValueAnchor) {
		val remaining = field.guide(anchor.stance)
		if (remaining <= FINISH_VALUE_TICKS && frontier.canReach(anchor) &&
			incumbent.best.let { it == null || anchor.cost + remaining < it.cost }
		) sweep(anchor)
	}

	private fun expand(batch: List<AnchorRollout.PreparedRollout>) {
		if (batch.size > 1 && crew != null) {
			val round = crew.start(batch, rollouts)
			val next = selectBatch()
			if (next == null) finishing = true else ahead = next
			crew.finish(round)
		} else batch.forEach { rollouts.execute(it) }
		for (prepared in batch) {
			if (!frontier.canReach(prepared.anchor)) continue
			val outcome = rollouts.complete(prepared)
			apply(prepared.anchor, prepared.action, outcome)
			reofferOrSpend(prepared.anchor)
		}
	}

	private fun reofferOrSpend(anchor: ValueAnchor) {
		val surcharge = escalation.surcharge(anchor)
		if (surcharge != null) {
			anchor.pendingSurcharge = surcharge
			frontier.reoffer(anchor)
		} else {
			escalation.spend(anchor)
		}
	}

	fun apply(anchor: ValueAnchor, action: TrajectoryDecision, raw: Outcome): Outcome {
		val outcome = if (raw is Outcome.Blocked) {
			frontier.parkBlocked(anchor, action)
			val loadable = world?.loadable(raw.section.x, raw.section.z) ?: true
			probe.blocked(raw.frame, raw.section, loadable, anchor.stance, action.movement)
			if (loadable) {
				Outcome.Rejected(TrajectoryDiagnostic.UnknownTerrain(raw.frame, raw.section))
			} else raw
		} else raw
		val rejection = (outcome as? Outcome.Rejected)?.diagnostic
		probe.expansion(anchor.stance, action, rejection)
		when (outcome) {
			is Outcome.Anchored -> {
				val landed = outcome.anchor
				escalation.noteGuide(landed.stance)
				val atGoal = landed.stance == route.goal && pressesCell(landed.state, route.goal)
				if (atGoal && legs?.defers(route.goal) == true) {
					tree.offerLegArrival(landed)
					publisher.publishPrefix(landed)
					return outcome
				}
				val next = if (atGoal) legs?.handoff(route.goal) else null
				if (next != null) tree.enterLeg(landed, next) else {
					if (atGoal) offerGoalStop(landed)
					frontier.admit(landed, incumbent.best?.score ?: tree.legArrival?.cost?.let { ceil(it).toInt() })
					graft?.graft(landed)?.let(incumbent::offer)
				}
				publisher.publishPrefix(landed)
			}

			is Outcome.Arrived -> if (!tree.hasNextLeg()) incumbent.offer(
				Solution(anchor, outcome.frames, config.closesDoors)
			)

			is Outcome.Blocked -> Unit

			is Outcome.Rejected -> {
				if (outcome.diagnostic is TrajectoryDiagnostic.HorizontalCollision) escalation.noteBump(anchor, action)
				if (action.seedsHazardOnFailure) {
					launchSeedFrame(outcome.diagnostic)?.let { frame -> anchor.hazardFrame = anchor.hazardFrame?.coerceAtMost(frame) ?: frame }
				}
			}
		}
		return outcome
	}

	fun handoffLeg() {
		val arrival = tree.takeLegArrival() ?: return
		val next = legs?.handoff(route.goal)
		if (next != null) tree.enterLeg(arrival, next) else {
			offerGoalStop(arrival)
			frontier.admit(arrival, incumbent.best?.score)
		}
		publisher.publishPrefix(arrival)
	}

	private fun offerGoalStop(landed: ValueAnchor) {
		if (config.touchArrival) {
			finisher.brakeNearGoal(landed, config.touchRestRadius)?.let(incumbent::offer)
		} else if (incumbent.best == null && !incumbent.fallbackCovers(landed.elapsed)) {
			finisher.brakeNearGoal(landed, config.goalRadius)?.let(incumbent::offerFallback)
		}
	}

	private companion object {
		const val ROLLOUTS_PER_THREAD = 3
	}
}
