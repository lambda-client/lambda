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

import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.search.MotionPlanResult
import com.lambda.pathing.search.SearchClock
import com.lambda.pathing.search.SearchConfig
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.expansion.collisionEvents
import com.lambda.pathing.search.expansion.floatsAt
import com.lambda.pathing.search.expansion.heldStanceOf
import com.lambda.pathing.search.expansion.inputSwitches
import com.lambda.pathing.search.expansion.stanceOf
import com.lambda.pathing.search.publication.Publications.Companion.DIVERGENCE_MARGIN_FRAMES
import com.lambda.pathing.search.tree.ExpansionBudget
import com.lambda.pathing.search.tree.Frontier
import com.lambda.pathing.search.tree.Incumbent
import com.lambda.pathing.search.tree.Solution
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.search.tree.arrivalEstimate
import com.lambda.pathing.search.tree.guideFor
import com.lambda.pathing.search.tree.traceOf

internal class Publisher(
	private val searchConfig: SearchConfig,
	private val field: ValueField,
	private val frontier: Frontier,
	private val clock: SearchClock,
	private val publications: Publications,
	private val sink: ((MotionPlanResult.Success, Boolean) -> Unit)?,
	private val budget: ExpansionBudget,
	private val incumbent: Incumbent,
	private val finisher: Finisher,
	private val certifier: Certifier,
	private val probe: SearchProbe,
	private val live: Boolean,
) {
	val enabled: Boolean get() = sink != null

	var commitAttempts = 0
		private set

	var refusals = 0
		private set

	private enum class Refusal(val label: String) {
		CAP("cap"),
		UNSTOPPABLE("unstoppable"),
		OFF_INCUMBENT("off-incumbent"),
		UNJUDGED("unjudged"),
		SHORT("short"),
		TEMPO("tempo"),
		UNPUBLISHABLE("unpublishable"),
		NO_BRAKE("no-brake"),
		SUBMERGED("submerged"),
		CERTIFY("certify"),
		NO_PROGRESS("no-progress"),
		COMMIT("commit"),
	}

	private val refusalCounts = IntArray(Refusal.entries.size)

	val refusalReasons: Map<String, Int>
		get() = Refusal.entries.filter { refusalCounts[it.ordinal] > 0 }.associate { it.label to refusalCounts[it.ordinal] }

	private var expansionsAtPublish = 0
	private var finalScore = Int.MAX_VALUE
	private var tipAbandoned = false

	private data class CommitInputs(
		val tip: ValueAnchor?,
		val root: ValueAnchor?,
		val adopted: Long,
		val along: ValueAnchor?,
		val target: ValueAnchor,
		val proven: Boolean,
	)

	private var refusedCommit: CommitInputs? = null

	private var deferredPlunge: ValueAnchor? = null

	private var firstOffered: Solution? = null

	var leadAnchor: ValueAnchor? = null

	fun forgetRefusedCommit() {
		refusedCommit = null
	}

	fun abandonTip() {
		tipAbandoned = true
		refusedCommit = null
	}

	fun publishPrefix(landed: ValueAnchor) {
		if (sink == null) return
		val cursor = publications.cursor()
		val anchor = provenAncestor(landed, cursor ?: -1) ?: return
		val remaining = field.guide(anchor.stance)
		if (!remaining.isFinite() || remaining <= FINISH_VALUE_TICKS) return
		val tip = publications.tip
		if (anchor.elapsed > publicationCap(cursor ?: -1) && !plungesFromWithin(anchor, cursor ?: -1)) return refuse(Refusal.CAP)
		if (!field.guide(anchor.stance, SpeedClass.STOPPED).isFinite()) return refuse(Refusal.UNSTOPPABLE)
		if ((incumbent.best?.anchor ?: leadAnchor)?.descendsFrom(anchor) == false) return refuse(Refusal.OFF_INCUMBENT)
		if (tip == null) {
			if (anchor.elapsed < searchConfig.horizonCommitFrames && anchor.decision?.entersWater != true) return
			if (!firstPublicationDue()) return deferPlunge(anchor)
			if (remaining <= FIRST_PUBLISH_MIN_REMAINING_TICKS) return
		} else {
			if (!publications.upToDate) return refuse(Refusal.UNJUDGED)
			if (anchor.elapsed < tip.elapsed + searchConfig.horizonCommitFrames) return refuse(Refusal.SHORT)
			if (incumbent.best == null && field.guideFor(tip) - field.guideFor(anchor) < MIN_COMMIT_PROGRESS_TICKS) return refuse(Refusal.NO_PROGRESS)
			if (budget.count - expansionsAtPublish < searchConfig.minCommitExpansions) return refuse(Refusal.TEMPO)
			val executing = cursor ?: return
			if (tip.elapsed - executing > searchConfig.horizonRunwayFrames) return
			if (!publishableOver(tip, anchor, executing)) return refuse(Refusal.UNPUBLISHABLE)
		}
		publishBraked(anchor)?.let {
			unprovable = anchor
			refuse(it)
		}
	}

	private var unprovable: ValueAnchor? = null

	private fun provenAncestor(landed: ValueAnchor, executing: Int): ValueAnchor? {
		val starved = publications.tip == null && clock.elapsedMillis() >= searchConfig.safePrefixDelayMillis * STARVED_PREFIX_DELAYS
		val cap = publicationCap(executing)
		var beyond: ValueAnchor? = null
		var node = landed.parent
		while (node != null && node !== frontier.root) {
			if (crossesNext(node, landed)) {
				if (!starved || node.elapsed <= cap || plungesFromWithin(node, executing)) return node.takeUnless { it === unprovable }
				if (beyond == null) beyond = node
			}
			node = node.parent
		}
		return beyond
	}

	private fun crossesNext(candidate: ValueAnchor, descendant: ValueAnchor): Boolean {
		val next = field.chain(candidate.stance, null, 1).getOrNull(1) ?: return true
		return field.guide(descendant.stance) <= field.guide(next) + CROSSING_SLACK_TICKS
	}

	fun publishAfloat(root: ValueAnchor) {
		if (sink == null || publications.tip != null || !root.state.touchingWater) return
		val holding = finisher.inCurrent(root)
		if (root.state.onGround && !holding) return
		val treading = finisher.treadTape(root, holding) ?: return refuse(Refusal.NO_BRAKE)
		val certified = certifier.certify(treading) as? MotionPlanResult.Success ?: return refuse(Refusal.CERTIFY)
		publish(root, tailAnchor(root, certified, root.collisionEvents), certified, arrives = false)
	}

	fun publishFirst(solution: Solution, sealable: Boolean) {
		if (!live || sink == null || publications.tip != null || firstOffered === solution || !firstPublicationDue()) return
		firstOffered = solution
		for (candidate in solution.anchor.lineFrom(frontier.root)) {
			if (candidate.elapsed < searchConfig.horizonCommitFrames) continue
			if (field.guide(candidate.stance) <= FIRST_PUBLISH_MIN_REMAINING_TICKS) break
			if (publishBraked(candidate) == null) return
		}
		if (sealable && incumbent.ready(solution)) publishFinal(solution)
	}

	fun publishDeferredPlunge() {
		val anchor = deferredPlunge ?: return
		if (!firstPublicationDue()) return
		deferredPlunge = null
		publishPrefix(anchor)
	}

	private fun firstPublicationDue(): Boolean =
		clock.elapsedMillis() >= searchConfig.safePrefixDelayMillis && budget.count >= searchConfig.minCommitExpansions

	private fun deferPlunge(anchor: ValueAnchor) {
		if (anchor.decision?.movement != MovementId.FALL) return
		val held = deferredPlunge
		if (held == null || arrivalEstimate(anchor) < arrivalEstimate(held)) deferredPlunge = anchor
	}

	fun commit(urgent: Boolean, along: ValueAnchor? = null, proven: Boolean = true): Boolean {
		if (sink == null) return false
		val tip = publications.tip
		if (!urgent && budget.count - expansionsAtPublish < searchConfig.minCommitExpansions) return false
		if (!publications.upToDate) return false
		val executing = publications.cursor() ?: -1
		val floor = maxOf(frontier.root?.elapsed ?: 0, executing)
		val leaf = along?.takeIf { it.elapsed > floor }
		val target = leaf
			?: (if (frontier.hasParked) frontier.parkedEntries.minByOrNull { it.order } else frontier.bestLiveEntryDeeperThan(floor))?.anchor
			?: return false
		val inputs = CommitInputs(tip, frontier.root, publications.adopted(), leaf, target, proven)
		if (inputs == refusedCommit) return false
		commitAttempts++
		if (tip != null && field.guideFor(tip) - field.guideFor(target) < MIN_COMMIT_PROGRESS_TICKS) return refuseCommit(inputs, Refusal.NO_PROGRESS)
		val cap = publicationCap(executing)
		val (withinCap, beyondCap) = target.lineFrom(frontier.root).filter { it.elapsed > floor && (!proven || crossesNext(it, target)) }.partition { it.elapsed <= cap }
		for (candidate in withinCap.asReversed() + beyondCap) {
			if (tip == null && field.guide(candidate.stance) <= FINISH_VALUE_TICKS) continue
			if (tip != null && !publishableOver(tip, candidate, executing)) {
				refuse(Refusal.UNPUBLISHABLE)
				continue
			}
			if (publishBraked(candidate) == null) return true
		}
		return refuseCommit(inputs, Refusal.COMMIT)
	}

	fun publishFinal(solution: Solution): Boolean {
		if (sink == null) return false
		val newest = publications.newest
		if (newest == null && !live) return false
		if (solution.score >= finalScore) return false
		if (newest != null && finalScore != Int.MAX_VALUE && solution.score + Publications.SWAP_FLOOR_GAIN_TICKS > tipArrival(newest.anchor)) return false
		if (!publications.adoptable(solution.anchor)) return false
		if (!publications.upToDate) return false
		val certified = certifier.certify(solution) as? MotionPlanResult.Success ?: return false
		val terminal = tailAnchor(solution.anchor, certified, solution.collisionEvents)
		finalScore = solution.score
		publish(terminal, terminal, certified, arrives = true)
		incumbent.seal(solution)
		return true
	}

	fun seal(solution: Solution): Solution? =
		solution.takeIf { !publishFinal(solution) && !incumbent.isSealed && publications.tip == null }

	private fun refuse(reason: Refusal) {
		refusals++
		refusalCounts[reason.ordinal]++
	}

	private fun refuseCommit(inputs: CommitInputs, reason: Refusal): Boolean {
		refuse(reason)
		refusedCommit = inputs
		return false
	}

	private fun publicationCap(executing: Int): Int {
		val running = publications.running
		val inTail = frontier.root?.takeIf { running != null && it.elapsed > running.anchor.elapsed }?.elapsed ?: 0
		return maxOf(executing, inTail, 0) + searchConfig.horizonCommitFrames * PUBLISH_RUNWAY_CHUNKS
	}

	private fun plungesFromWithin(anchor: ValueAnchor, executing: Int): Boolean =
		anchor.decision?.movement == MovementId.FALL && (anchor.parent?.elapsed ?: Int.MAX_VALUE) <= publicationCap(executing)

	private fun publishableOver(tip: ValueAnchor, candidate: ValueAnchor, executing: Int): Boolean {
		if (executing >= 0 && publications.divergence(candidate) < executing + DIVERGENCE_MARGIN_FRAMES) return false
		if (candidate.descendsFrom(tip)) return candidate.elapsed > tip.elapsed
		if (tip.descendsFrom(candidate)) return false
		if (executing >= 0 && candidate.elapsed < executing + searchConfig.horizonCommitFrames) return false
		if (tipAbandoned) return true
		return arrivalEstimate(candidate) + Publications.SWAP_FLOOR_GAIN_TICKS <= tipArrival(tip)
	}

	private fun tipArrival(tip: ValueAnchor): Double =
		incumbent.best?.takeIf { it.anchor.descendsFrom(tip) }?.score?.toDouble() ?: arrivalEstimate(tip, staleAllowance())

	private fun staleAllowance(): Double =
		((budget.count - expansionsAtPublish - STALE_TIP_FLOOR_EXPANSIONS).toDouble() / STALE_TIP_RAMP_EXPANSIONS)
			.coerceIn(0.0, 1.0) * STALE_TIP_MAX_TICKS

	private fun arrivalEstimate(anchor: ValueAnchor, allowance: Double = 0.0): Double =
		anchor.arrivalEstimate(field.guideFor(anchor), allowance)

	private fun publishBraked(anchor: ValueAnchor): Refusal? {
		val braked = finisher.brakeToStop(anchor) ?: return Refusal.NO_BRAKE
		if ((braked.tailFrames.lastOrNull()?.state ?: anchor.state).eyeInWater) return Refusal.SUBMERGED
		val certified = certifier.certify(braked) as? MotionPlanResult.Success ?: return Refusal.CERTIFY
		publish(anchor, tailAnchor(anchor, certified, anchor.collisionEvents), certified, arrives = false)
		return null
	}

	private fun publish(anchor: ValueAnchor, brake: ValueAnchor, certified: MotionPlanResult.Success, arrives: Boolean) {
		publications.record(anchor, brake, certified)
		expansionsAtPublish = budget.count
		refusedCommit = null
		tipAbandoned = false
		sink?.invoke(certified, arrives)
	}

	private fun tailAnchor(parent: ValueAnchor, certified: MotionPlanResult.Success, collisionEvents: Int): ValueAnchor {
		val frames = certified.plan.frames
		var link = parent
		fun linkTo(until: Int) {
			val tail = frames.subList(link.elapsed, until)
			val state = tail.last().state
			val from = link.elapsed
			val edits = certified.plan.edits.filter { it.frame in from until until }
			link = ValueAnchor(
				state = state,
				stance = heldStanceOf(field.view, state),
				elapsed = until,
				collisionEvents = collisionEvents,
				inputSwitches = parent.inputSwitches,
				parent = link,
				inputs = tail.map { it.input },
				trace = probe.traceOf(tail),
				jumps = parent.jumps,
				edits = if (edits.isEmpty()) link.edits else link.edits + edits.map { it.cell },
				foodCost = link.foodAfter(tail),
			)
		}
		if (!frames.last().state.onGround) {
			val level = stanceOf(frames.last().state).y
			for (until in parent.elapsed + 1 until frames.size) {
				if (until - link.elapsed >= HOLD_LINK_FRAMES && field.floatsAt(frames[until - 1].state, level)) linkTo(until)
			}
		}
		linkTo(frames.size)
		return link
	}

	private companion object {
		const val MIN_COMMIT_PROGRESS_TICKS = 1.0

		const val STALE_TIP_FLOOR_EXPANSIONS = 2000

		const val STALE_TIP_RAMP_EXPANSIONS = 4000

		const val STALE_TIP_MAX_TICKS = 30.0

		const val FIRST_PUBLISH_MIN_REMAINING_TICKS = 30.0

		const val PUBLISH_RUNWAY_CHUNKS = 3

		const val HOLD_LINK_FRAMES = 10

		const val CROSSING_SLACK_TICKS = 1.0E-6

		const val STARVED_PREFIX_DELAYS = 4
	}
}
