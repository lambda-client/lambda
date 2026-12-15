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

import com.lambda.Lambda
import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.coarse.field.BreathingStops
import com.lambda.pathing.coarse.field.CoarseValueField
import com.lambda.pathing.coarse.field.FieldEdges
import com.lambda.pathing.coarse.field.FieldLabels
import com.lambda.pathing.coarse.field.SwitchableValueField
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.BodyState
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.WorldSyncResult
import com.lambda.pathing.search.plan.LegSource
import com.lambda.pathing.search.plan.PlanLeg
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.streaming.PathingWorld
import org.apache.logging.log4j.LogManager

private val LOG = LogManager.getLogger(Lambda.SYMBOL)

internal class CoarseFollower(
	private val coarse: CoarseService,
	private val world: PathingWorld?,
	private val view: CoarseVoxelView,
	private var leg: Int,
	first: CoarseService.Frame,
	startAir: Int = Vanilla.MAX_AIR,
	private val breathes: Boolean = true,
	private val keepsWalkedFrames: Boolean = false,
	private val onRoute: (CoarseRoutePlan) -> Unit = {},
) : WorldLink, LegSource, AutoCloseable {
	private val events = world?.subscribe()
	override val startRevision: Long? = events?.drain()?.revision
	private val edges = FieldEdges(view, coarse.moves, List(coarse.legCount, coarse::goal))
	private var frame = first
	private var abandoned = false
	private var adopted = 0
	private var syncNanos = 0L

	private class Breath(val goal: Stance, val route: CoarseRoutePlan, val field: CoarseValueField)

	private class Position(val leg: Int, val frame: CoarseService.Frame, val breath: Breath?, val targets: List<Stance>)

	private var breath: Breath? = null
	private var targets: List<Stance> = emptyList()
	private val history = ArrayDeque<Position>()
	private var checkedRoute: CoarseRoutePlan? = null
	private val hopeless = HashSet<Pair<Stance, Stance>>()

	private val walked = HashMap<Int, MutableList<CoarseService.Frame>>()

	private fun headingFor(goal: Stance) = coarse.finalHeading?.takeIf { goal == coarse.goal(coarse.legCount - 1) }

	val field = SwitchableValueField(edges.field(first.goal, first.labels, first.sequence, headingFor(first.goal)))

	init {
		walked[leg] = arrayListOf(first)
		edges.prefetch(first.route.nodes)
		planBreaths(first.route, first.route.nodes.first(), startAir)
	}

	val route: CoarseRoutePlan get() = breath?.route ?: frame.route

	val anchorCount: Int get() = frame.anchorCount

	val ledger: String get() = "coarse frames=$adopted sync=${syncNanos / 1_000_000L}ms"

	override fun sync(route: CoarseRoutePlan, from: BodyState): WorldSyncResult {
		val started = System.nanoTime()
		coarse.follow(leg, from.stance, SpeedClass.of(from.speed))
		val batch = events?.drain()?.takeUnless { it.isEmpty }
		if (batch != null) {
			edges.invalidate(batch)
			field.invalidate()
		}
		val mutations = batch?.mutations.orEmpty()
		val chunks = batch?.chunks.orEmpty()
		val latest = coarse.frame(leg)
		val result = when {
			breath != null -> if (batch != null) WorldSyncResult.Woken(mutations, chunks, batch.revision) else WorldSyncResult.Quiet
			latest != null && latest !== frame -> {
				adopt(latest)
				planBreaths(latest.route, from.stance, from.state.air)
				WorldSyncResult.Changed(this.route, mutations, chunks, batch?.revision)
			}
			batch != null -> WorldSyncResult.Woken(mutations, chunks, batch.revision)
			else -> WorldSyncResult.Quiet
		}
		syncNanos += System.nanoTime() - started
		return result
	}

	override fun await(timeoutMillis: Long): Boolean {
		val world = world ?: return false
		val since = world.revision
		val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
		while (coarse.frame(leg) === frame) {
			val remaining = (deadline - System.nanoTime()) / 1_000_000L
			if (remaining <= 0L) return false
			if (world.awaitEvents(since, minOf(remaining, CoarseService.POLL_MILLIS))) return true
		}
		return true
	}

	override fun loadable(chunkX: Int, chunkZ: Int): Boolean = world?.loadable(chunkX, chunkZ) ?: true

	override val finalGoal: Stance get() = coarse.goal(coarse.legCount - 1)

	override fun hasNext(): Boolean {
		val active = breath
		return active != null && (targets.isNotEmpty() || active.goal != coarse.goal(leg)) || !abandoned && leg + 1 < coarse.legCount
	}

	override fun defers(touched: Stance): Boolean = hasNext() && breath == null && touched == coarse.goal(leg)

	override fun handoff(touched: Stance): CoarseRoutePlan? {
		if (!hasNext()) return null
		val active = breath
		if (active != null && touched == active.goal && (targets.isNotEmpty() || active.goal != coarse.goal(leg))) {
			history.addLast(position())
			while (targets.isNotEmpty()) {
				val next = targets.first()
				targets = targets.drop(1)
				val built = breathFrom(touched, next) ?: continue
				enter(built)
				LOG.debug("Breathing handoff at {}: next stop {}, route {} nodes", touched, next, built.route.nodes.size)
				return built.route
			}
			breath = null
			val rejoined = coarse.frame(leg) ?: frame
			adopt(rejoined)
			LOG.debug("Breathing stops done at {}: back on the route toward {}", touched, rejoined.goal)
			return rejoined.route
		}
		if (touched != coarse.goal(leg)) return null
		val began = System.nanoTime()
		val next = coarse.awaitLeg(leg + 1)
		if (next == null) {
			LOG.warn("Route leg {} toward {} has no coarse route ({}); finishing at {} instead", leg + 1, coarse.goal(leg + 1), coarse.failure(leg + 1, touched) ?: "closed", touched)
			abandoned = true
			return null
		}
		history.addLast(position())
		breath = null
		targets = emptyList()
		leg++
		walked[leg] = arrayListOf()
		adopt(next)
		LOG.debug("Leg handoff at {}: next goal {}, route {} nodes, waited {} ms", touched, next.goal, next.route.nodes.size, (System.nanoTime() - began) / 1_000_000L)
		return next.route
	}

	override fun rewind(): CoarseRoutePlan {
		val previous = history.removeLastOrNull()
		if (previous == null) {
			leg--
			adopt(checkNotNull(coarse.frame(leg)) { "leg $leg was walked without a coarse frame" })
			LOG.debug("Leg rewind: back toward {}", frame.goal)
			return frame.route
		}
		leg = previous.leg
		targets = previous.targets
		val restored = previous.breath
		if (restored != null) {
			frame = previous.frame
			enter(restored)
		} else {
			breath = null
			adopt(coarse.frame(leg) ?: previous.frame)
		}
		LOG.debug("Leg rewind: back toward {}", route.goal)
		return route
	}

	fun planLegs(from: Int): List<PlanLeg>? {
		if (breath != null || targets.isNotEmpty()) return null
		return (from until coarse.legCount).map { leg ->
			val frames = walked[leg]?.takeIf { it.isNotEmpty() } ?: listOf(coarse.frame(leg) ?: return null)
			val entry = frames.first()
			PlanLeg(entry.route, edges.field(entry.goal, FieldLabels.union(frames.map { it.labels }), frames.last().sequence, headingFor(entry.goal)))
		}
	}

	override fun close() {
		events?.close()
	}

	private fun position() = Position(leg, frame, breath, targets)

	private fun planBreaths(route: CoarseRoutePlan, from: Stance, air: Int) {
		if (!breathes || route === checkedRoute) return
		checkedRoute = route
		val planned = BreathingStops.plan(view, coarse.moves, route.nodes, air, coarse.expansionBudget, hopeless)
		if (planned.isEmpty()) return
		var remaining = planned
		while (remaining.isNotEmpty()) {
			val built = breathFrom(from, remaining.first())
			remaining = remaining.drop(1)
			if (built == null) continue
			targets = remaining
			enter(built)
			LOG.debug("Breathing stops {} on the way to {}: first stop route {} nodes", planned, route.goal, built.route.nodes.size)
			return
		}
	}

	private fun breathFrom(from: Stance, to: Stance): Breath? {
		val planner = CoarsePlanner(view, coarse.moves, from, to)
		if (!planner.repair(maxExpansions = coarse.expansionBudget).converged) return null
		planner.expandSearchField()
		val route = planner.routePlan(frame.sequence) ?: return null
		return Breath(to, route, planner.valueField())
	}

	private fun enter(next: Breath) {
		breath = next
		field.current = next.field
		onRoute(next.route)
	}

	private fun adopt(next: CoarseService.Frame) {
		frame = next
		walked[leg]?.let { frames ->
			if (frames.isNotEmpty() && !keepsWalkedFrames) return@let
			if (frames.size >= MAX_WALKED_FRAMES) frames.removeAt(1)
			frames += next
		}
		field.current = edges.field(next.goal, next.labels, next.sequence, headingFor(next.goal))
		edges.prefetch(next.route.nodes)
		adopted++
		onRoute(next.route)
	}

	private companion object {
		const val MAX_WALKED_FRAMES = 16
	}
}
