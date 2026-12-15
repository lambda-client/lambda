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
import com.lambda.pathing.core.center
import com.lambda.pathing.core.headingAlignment
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.MeasuredMotion
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.search.SearchConfig
import com.lambda.pathing.search.expansion.collisionEvents
import com.lambda.pathing.search.expansion.inputSwitches
import com.lambda.pathing.search.publication.Publication
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.world.snapshot.CellEdit
import java.util.*
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.floor

private data class AnchorKey(
	val stance: Stance,
	val localX: Int,
	val localY: Int,
	val localZ: Int,
	val speed: Int,
	val verticalSpeed: Int,
	val direction: Int,
	val airborne: Boolean,
	val sprinting: Boolean,
	val hazardKnown: Boolean,
	val edits: List<CellEdit>,
)

internal class Frontier(
	private val field: ValueField,
	private val config: MotionConstraints,
	private val searchConfig: SearchConfig,
	private var routeIndex: Map<Stance, Int>,
	private val window: Int,
) {
	class OpenEntry(
		val order: Double,
		val bound: Double,
		val anchor: ValueAnchor,
		val sequence: Long,
	)

	private val open = PriorityQueue<OpenEntry> { a, b ->
		var result = a.order.compareTo(b.order)
		if (result == 0) result = a.bound.compareTo(b.bound)
		if (result == 0) result = a.anchor.elapsed.compareTo(b.anchor.elapsed)
		if (result == 0) result = a.sequence.compareTo(b.sequence)
		result
	}
	private val parked = ArrayList<OpenEntry>()

	private class BlockedAttempt(val anchor: ValueAnchor, val action: TrajectoryDecision)

	private val blocked = ArrayList<BlockedAttempt>()

	private val buckets = HashMap<AnchorKey, MutableList<ValueAnchor>>()

	private var perKey = searchConfig.frontierPerKey

	private var insertionSequence = 0L

	val isExhausted: Boolean get() = open.isEmpty() && parked.isEmpty()
	val hasBlocked: Boolean get() = blocked.isNotEmpty()
	val hasOpen: Boolean get() = open.isNotEmpty()
	val hasParked: Boolean get() = parked.isNotEmpty()
	val parkedEntries: List<OpenEntry> get() = parked
	val openSize: Int get() = open.size
	val blockedSize: Int get() = blocked.size

	val parkedSize: Int get() = parked.size
	val openEntries: List<OpenEntry> get() = open.toList()

	fun bestLiveEntryDeeperThan(floor: Int): OpenEntry? {
		val head = open.peek() ?: return null
		if (head.anchor.elapsed > floor) return head
		var best: OpenEntry? = null
		for (entry in open) if (entry.anchor.elapsed > floor && (best == null || entry.order < best.order)) best = entry
		return best
	}

	var deepestProgress = 0
		private set

	var root: ValueAnchor? = null
		private set

	var end = if (window > 0) window else Int.MAX_VALUE
		private set

	fun canReach(anchor: ValueAnchor): Boolean = (root?.let { anchor.descendsFrom(it) } ?: true) && seed?.let { anchor.descendsFrom(it) } != false

	fun follow(publications: Publications) {
		val cursor = publications.cursor() ?: return
		publications.dropRefused()
		val running = publications.running ?: return
		val executing = cursor.coerceAtMost(running.brake.elapsed)
		if (executing > running.anchor.elapsed) {
			val held = root?.takeIf { it === running.brake || publications.divergence(it) >= executing + Publications.DIVERGENCE_MARGIN_FRAMES }
			if (held == null) reRoot(running.holdAnchor(tailTarget(running, executing)))
			return
		}
		val reached = running.anchor.ancestorAtOrBefore(executing) ?: return
		val current = root
		if (current == null || (reached !== current && reached.descendsFrom(current))) reRoot(reached)
	}

	private var tailOf: Publication? = null
	private var tailLead = Publications.HOLD_LEAD_FRAMES

	private fun tailTarget(running: Publication, executing: Int): Int {
		tailLead = if (tailOf === running) minOf(tailLead * 2, running.brake.elapsed) else Publications.HOLD_LEAD_FRAMES
		tailOf = running
		val lead = executing + tailLead
		return if (running.settledFrom(lead)) running.brake.elapsed else lead
	}

	fun reRoot(anchor: ValueAnchor) {
		root = anchor
		if (seed?.let { anchor.descendsFrom(it) } == true) seed = null
		retainDescendants(anchor)
		reopen(anchor)
		if (window > 0) end = maxOf(anchor.elapsed, seed?.elapsed ?: 0) + window
		repartition(anchor, end)
	}

	private var seed: ValueAnchor? = null

	fun seed(anchor: ValueAnchor) {
		clear()
		seed = anchor
		reoffer(anchor)
		if (window > 0) end = anchor.elapsed + window
	}

	fun unseed() {
		seed = null
	}

	val widenable: Boolean get() = perKey < searchConfig.frontierPerKey * MAX_WIDENING

	fun widen() {
		perKey *= 2
	}

	fun extend(): Boolean {
		if (window <= 0 || parked.isEmpty()) return false
		val before = open.size
		end += window
		repartition(root, end)
		return open.size > before
	}

	fun poll(): OpenEntry? = open.poll()

	fun park(entry: OpenEntry) {
		parked += entry
	}

	fun reopen(anchor: ValueAnchor) {
		if (!canReach(anchor)) return
		if (open.any { it.anchor === anchor }) return
		reoffer(anchor)
	}

	fun reoffer(anchor: ValueAnchor) {
		val guide = field.guideFor(anchor).takeIf { it.isFinite() } ?: return
		open += entryFor(anchor, guide)
	}

	private fun retainDescendants(root: ValueAnchor) {
		val retained = open.filterTo(ArrayList()) { it.anchor.descendsFrom(root) }
		open.clear()
		open.addAll(retained)
		blocked.retainAll { it.anchor.descendsFrom(root) }
	}

	fun clear() {
		open.clear()
		parked.clear()
		blocked.clear()
		buckets.clear()
	}

	fun dropDescendants(root: ValueAnchor) {
		fun stale(anchor: ValueAnchor) = anchor !== root && anchor.descendsFrom(root)
		val kept = open.filterTo(ArrayList()) { !stale(it.anchor) }
		open.clear()
		open.addAll(kept)
		parked.removeAll { stale(it.anchor) }
		blocked.removeAll { stale(it.anchor) }
		rebuildBeamBuckets()
	}

	fun parkBlocked(anchor: ValueAnchor, action: TrajectoryDecision) {
		blocked += BlockedAttempt(anchor, action)
	}

	fun updateRoute(newIndex: Map<Stance, Int>) {
		routeIndex = newIndex
		deepestProgress = 0
		open.forEach { deepestProgress = maxOf(deepestProgress, progressOf(it.anchor.stance)) }
		parked.forEach { deepestProgress = maxOf(deepestProgress, progressOf(it.anchor.stance)) }
		root?.let { deepestProgress = maxOf(deepestProgress, progressOf(it.stance)) }
		rescore()
	}

	fun rescore() {
		fieldEpoch++
		val entries = open.toList()
		open.clear()
		entries.forEach { entry ->
			val guide = field.guideFor(entry.anchor)
			if (guide.isFinite()) open += entryFor(entry.anchor, guide, entry.sequence)
		}
		rebuildBeamBuckets()
	}

	fun wakeBlocked() {
		if (blocked.isEmpty()) return
		val woken = IdentityHashMap<ValueAnchor, Unit>()
		blocked.forEach { attempt ->
			attempt.anchor.retry(attempt.action)
			woken[attempt.anchor] = Unit
		}
		blocked.clear()
		woken.keys.forEach { reopen(it) }
	}

	private fun repartition(root: ValueAnchor?, horizonEnd: Int) {
		val surviving = parked.filter { root == null || it.anchor.descendsFrom(root) }
		parked.clear()
		surviving.forEach { entry ->
			if (entry.anchor.elapsed < horizonEnd) open += entry else parked += entry
		}
		rebuildBeamBuckets()
	}

	fun admit(anchor: ValueAnchor, incumbentScore: Int?) {
		val guide = field.guideFor(anchor)
			.takeIf { it.isFinite() }
			?: if (anchor.parent == null) field.lowerBound(anchor.stance) else return
		deepestProgress = maxOf(deepestProgress, progressOf(anchor.stance))

		if (!canReach(anchor)) return
		val key = keyOf(anchor)

		val bucket = buckets.getOrPut(key) { ArrayList() }

		if (bucket.any { it.preferredForBeamOver(anchor) }) return
		bucket.removeAll { anchor.preferredForBeamOver(it) }
		if (bucket.size >= perKey) {
			val worst = bucket.maxBy { it.elapsed }
			if (worst.elapsed <= anchor.elapsed) return
			bucket.remove(worst)
		}
		bucket += anchor

		incumbentScore?.let {
			if (anchor.arrivalEstimate(guide) >= it) return
		}

		open += entryFor(anchor, guide)
	}

	private fun progressOf(stance: Stance): Int = routeIndex[stance] ?: deepestProgress

	private fun entryFor(anchor: ValueAnchor, guide: Double, sequence: Long = insertionSequence++) = OpenEntry(
		order = anchor.elapsed + momentumAdjusted(anchor, guide) + anchor.pendingSurcharge + config.jumpPenaltyTicks * anchor.jumps,
		bound = anchor.elapsed +
				(field.lowerBound(anchor.stance) - MOMENTUM_CREDIT_MAX_TICKS).coerceAtLeast(0.0),
		anchor = anchor,
		sequence = sequence,
	)

	private fun ValueAnchor.preferredForBeamOver(other: ValueAnchor): Boolean =
		elapsed <= other.elapsed &&
				speed >= other.speed - SPEED_DOMINANCE_SLACK &&
				collisionEvents <= other.collisionEvents &&
				inputSwitches <= other.inputSwitches

	private var fieldEpoch = 0

	private fun momentumAdjusted(anchor: ValueAnchor, guide: Double): Double {
		if (anchor.momentumEpoch != fieldEpoch) {
			anchor.momentumEpoch = fieldEpoch
			val next = field.steps(anchor.stance, 1).firstOrNull()?.to?.center()
			if (next == null) {
				anchor.momentumCredit = Double.NaN
			} else {
				val alignment = headingAlignment(
					anchor.state.velocity.x, anchor.state.velocity.z,
					next.x - anchor.state.position.x, next.z - anchor.state.position.z,
				)
				val headingError = Math.toDegrees(acos(alignment.coerceIn(-1.0, 1.0)))
				anchor.momentumCredit = momentumCredit(anchor.speed, alignment)
				anchor.momentumTurnCost = momentumTurnCost(anchor.speed, headingError, config.maxYawDegreesPerFrame)
			}
		}
		val credit = anchor.momentumCredit
		if (credit.isNaN()) return guide

		return guide - credit + anchor.momentumTurnCost
	}

	private fun sector(degrees: Double): Int =
		floor(((degrees % 360.0) + 360.0) % 360.0 / DIRECTION_SECTOR_DEGREES).toInt()

	private fun localBucket(coordinate: Double): Int =
		floor((coordinate - floor(coordinate)) / POSITION_BUCKET_BLOCKS).toInt()

	private fun keyOf(anchor: ValueAnchor): AnchorKey {
		val state = anchor.state

		val direction = if (anchor.speed > DIRECTION_FROM_HEADING_SPEED) {
			sector(Math.toDegrees(atan2(state.velocity.z, state.velocity.x)) - 90.0)
		} else {
			sector(state.rotation.yaw)
		}
		return AnchorKey(
			stance = anchor.stance,
			localX = localBucket(state.position.x),
			localY = localBucket(state.position.y),
			localZ = localBucket(state.position.z),
			speed = floor(anchor.speed / SPEED_BUCKET_BLOCKS).toInt(),
			verticalSpeed = floor(state.velocity.y / VERTICAL_SPEED_BUCKET).toInt(),
			direction = direction,
			airborne = !state.onGround,
			sprinting = state.isSprinting,
			hazardKnown = anchor.hazardFrame != null,
			edits = anchor.edits,
		)
	}

	private fun rebuildBeamBuckets() {
		buckets.clear()
		(open.asSequence() + parked.asSequence()).forEach { entry ->
			buckets.getOrPut(keyOf(entry.anchor)) { ArrayList() } += entry.anchor
		}
	}

	private companion object {

		const val MAX_WIDENING = 8

		const val SPEED_DOMINANCE_SLACK = 0.01

		const val POSITION_BUCKET_BLOCKS = 0.25

		const val SPEED_BUCKET_BLOCKS = 0.075

		const val DIRECTION_SECTOR_DEGREES = 30.0

		const val DIRECTION_FROM_HEADING_SPEED = 0.02

		const val VERTICAL_SPEED_BUCKET = 0.15
	}
}

internal fun momentumCredit(speed: Double, alignment: Double): Double {
	val aligned = speed * alignment.coerceIn(-1.0, 1.0)
	if (aligned <= 0.0) return 0.0
	return aligned * MOMENTUM_CREDIT_TICKS_PER_BLOCK_PER_TICK
}

internal fun momentumTurnCost(speed: Double, headingErrorDegrees: Double, maxYawDegreesPerFrame: Double): Double {
	if (maxYawDegreesPerFrame <= 0.0) return 0.0
	val ticksToTurn = headingErrorDegrees / maxYawDegreesPerFrame
	val committed = (speed / SPRINT_TOP_SPEED).coerceIn(0.0, 1.0)
	return ticksToTurn * committed * TURN_COST_WEIGHT
}

private val MOMENTUM_CREDIT_TICKS_PER_BLOCK_PER_TICK = MeasuredMotion.startupLossTicks / MeasuredMotion.cruiseVelocity

private val SPRINT_TOP_SPEED = CoarseMoveRates.SPRINT_BLOCKS_PER_TICK

internal val MOMENTUM_CREDIT_MAX_TICKS = SPRINT_TOP_SPEED * MOMENTUM_CREDIT_TICKS_PER_BLOCK_PER_TICK

private const val TURN_COST_WEIGHT = 0.6
