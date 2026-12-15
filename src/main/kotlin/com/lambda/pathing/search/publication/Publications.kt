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

import com.lambda.pathing.core.PathingChunk
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.search.ExecutionFeedback
import com.lambda.pathing.search.MotionPlanResult
import com.lambda.pathing.search.plan.repairFrame
import com.lambda.pathing.search.tree.ValueAnchor
import kotlin.math.abs

internal class Publication(
	val sequence: Long,
	val anchor: ValueAnchor,
	val brake: ValueAnchor,
	val plan: MotionPlanResult.Success,
) {
	fun settledFrom(frame: Int): Boolean {
		val frames = plan.plan.frames
		if (frame >= frames.size) return true
		val end = frames.last().state
		return (maxOf(frame, 0) until frames.size).all { stillAs(frames[it].state, end) }
	}

	private fun stillAs(state: MovementSimulationState, end: MovementSimulationState): Boolean =
		abs(state.position.x - end.position.x) <= SETTLED_BLOCKS && abs(state.position.y - end.position.y) <= SETTLED_BLOCKS &&
				abs(state.position.z - end.position.z) <= SETTLED_BLOCKS && abs(state.velocity.x - end.velocity.x) <= SETTLED_SPEED &&
				abs(state.velocity.y - end.velocity.y) <= SETTLED_SPEED && abs(state.velocity.z - end.velocity.z) <= SETTLED_SPEED &&
				state.onGround == end.onGround && state.touchingWater == end.touchingWater && state.eyeInWater == end.eyeInWater &&
				state.swimming == end.swimming && state.isSneaking == end.isSneaking && state.air >= end.air

	fun holdAnchor(frame: Int): ValueAnchor {
		var link = brake
		while (true) {
			val parent = link.parent
			if (parent == null || parent === anchor || parent.elapsed < frame) return link
			link = parent
		}
	}
}

internal class Publications(
	private val execution: ExecutionFeedback,
) {
	private val published = ArrayDeque<Publication>()
	private var sequence = 0L

	var observedCursor: Int = -1
		private set

	val newest: Publication? get() = published.lastOrNull()

	val tip: ValueAnchor? get() = newest?.anchor

	val running: Publication? get() = published.lastOrNull { it.sequence <= adopted() }

	val upToDate: Boolean get() = newest.let { it == null || it.sequence <= adopted() || it.sequence <= execution.refusedSequence() }

	fun adopted(): Long = execution.adoptedSequence()

	fun cursor(): Int? = execution.cursorFrame()?.also { observedCursor = it }

	fun record(anchor: ValueAnchor, brake: ValueAnchor, plan: MotionPlanResult.Success) {
		running?.let { current -> published.removeAll { it.sequence < current.sequence } }
		published += Publication(++sequence, anchor, brake, plan)
	}

	fun dropRefused() {
		val refused = execution.refusedSequence()
		while (published.lastOrNull()?.let { it.sequence <= refused && it.sequence > adopted() } == true) published.removeLast()
	}

	fun adoptable(anchor: ValueAnchor): Boolean {
		val executing = cursor() ?: return true
		val divergence = divergence(anchor)
		return divergence >= anchor.elapsed || divergence - executing >= DIVERGENCE_MARGIN_FRAMES
	}

	fun finalWindowClosing(anchor: ValueAnchor): Boolean {
		val executing = cursor() ?: return false
		val divergence = divergence(anchor)
		return divergence != Int.MAX_VALUE && divergence - executing < DIVERGENCE_MARGIN_FRAMES + FINAL_FORK_HEADROOM_FRAMES
	}

	fun divergence(anchor: ValueAnchor): Int {
		val running = running ?: return Int.MAX_VALUE
		if (anchor.divergenceSequence == running.sequence) return anchor.divergenceElapsed
		val divergence = if (running.brake.state.resting && anchor.descendsFrom(running.brake)) Int.MAX_VALUE else forkFrame(running.brake, anchor)
		anchor.divergenceElapsed = divergence
		anchor.divergenceSequence = running.sequence
		return divergence
	}

	private var lineOf: ValueAnchor? = null
	private val line = HashSet<ValueAnchor>()

	private fun forkFrame(running: ValueAnchor, candidate: ValueAnchor): Int {
		if (lineOf !== running) {
			line.clear()
			generateSequence(running) { it.parent }.forEach { line += it }
			lineOf = running
		}
		return generateSequence(candidate) { it.parent }.firstOrNull { it in line }?.elapsed ?: 0
	}

	fun repairCut(mutations: Set<VoxelPos>, chunks: Set<PathingChunk>): ValueAnchor? {
		if (mutations.isEmpty() && chunks.isEmpty()) return null
		val newest = newest ?: return null
		val plan = newest.plan.plan
		val first = plan.firstFrameReading(mutations, chunks) ?: return null
		val frame = plan.segments.repairFrame(first, maxOf(observedCursor, 0), DIVERGENCE_MARGIN_FRAMES) ?: return null
		return newest.anchor.ancestorAt(frame)
	}

	fun retargetCut(): ValueAnchor? {
		val newest = newest ?: return null
		val lead = maxOf(observedCursor, 0) + DIVERGENCE_MARGIN_FRAMES
		val frame = newest.plan.plan.segments.firstOrNull { it.exit.onGround && it.endFrame >= lead }?.endFrame ?: return null
		return newest.anchor.ancestorAt(frame)
	}

	companion object {
		const val DIVERGENCE_MARGIN_FRAMES = 3

		const val HOLD_LEAD_FRAMES = 20

		const val SWAP_FLOOR_GAIN_TICKS = 3.0

		private const val FINAL_FORK_HEADROOM_FRAMES = 12
	}
}

private val MovementSimulationState.resting: Boolean
	get() = onGround && jumpingCooldown == 0 && velocity.x == 0.0 && velocity.z == 0.0

private const val SETTLED_BLOCKS = 2e-6

private const val SETTLED_SPEED = 1e-5
