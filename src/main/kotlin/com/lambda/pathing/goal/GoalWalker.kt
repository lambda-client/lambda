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

package com.lambda.pathing.goal

import com.lambda.config.automation.AutomationConfig
import com.lambda.context.SafeContext
import com.lambda.core.Loadable
import com.lambda.event.events.ConnectionEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.pathing.core.Stance
import com.lambda.pathing.session.PathingManager
import com.lambda.pathing.session.PathingRequest
import com.lambda.pathing.session.PathingSession.Companion.PATHING_SOURCE
import com.lambda.pathing.session.PathingSession.State
import com.lambda.util.CommunicationUtils.info

object GoalWalker : Loadable {
	private class Walk(val goal: Goal) {
		var request: PathingRequest? = null
		var target: Stance? = null
		var routedAt = Int.MIN_VALUE / 2
		var resolvedAt = Int.MIN_VALUE / 2
		var missingTicks = 0
		var failures = 0
		val excluded = HashSet<Stance>()
	}

	private var walk: Walk? = null

	val goal: Goal? get() = walk?.goal

	fun walk(goal: Goal) {
		cancel()
		walk = Walk(goal)
	}

	fun cancel() {
		val current = walk ?: return
		walk = null
		if (current.request != null) PathingManager.cancel()
	}

	fun status(): String? = walk?.let { if (it.goal.moves) "Following ${it.goal.description}." else "Walking to ${it.goal.description}." }

	init {
		listen<TickEvent.Pre> { walk?.let { tick(it) } }
		listenUnsafe<ConnectionEvent.Disconnect> { walk = null }
	}

	private fun SafeContext.tick(current: Walk) {
		val goal = current.goal
		if (with(goal) { satisfied() }) {
			if (goal.moves) return
			if (current.request != null) PathingManager.cancel()
			finish("Reached ${goal.description}.")
			return
		}
		val state = current.request?.let(PathingManager::stateOf)
		if (!goal.moves) when (state) {
			is State.Complete -> {
				if (!goal.endless) return finish("Reached ${goal.description}.")
				current.target?.let { current.excluded += it }
				current.target = null
				current.request = null
			}
			is State.Failed -> {
				current.target?.let { current.excluded += it }
				current.target = null
				current.request = null
				if (++current.failures >= MAX_FAILURES) return finish("Could not reach ${goal.description}: ${state.reason}")
				info("That place for ${goal.description} is out of reach; trying another.", PATHING_SOURCE)
			}
			else -> {}
		}
		val previous = current.target
		val refresh = goal.moves || previous == null || player.age - current.resolvedAt >= REFRESH_TICKS && with(goal) { provisional(previous) }
		if (!refresh) return
		current.resolvedAt = player.age
		val candidates = with(goal) { candidates(current.excluded) }
		if (candidates.isEmpty()) {
			if (++current.missingTicks >= if (goal.moves) MISSING_TICKS else 1) {
				finish(
					when {
						goal.moves -> "Lost sight of ${goal.description}; stopped following."
						goal.endless -> "Can't go any further toward ${goal.description}."
						else -> "Found no place to stand for ${goal.description}."
					}
				)
			}
			return
		}
		current.missingTicks = 0
		go(current, candidates.first(), state, force = false)
	}

	private fun SafeContext.go(current: Walk, target: Stance, state: State?, force: Boolean) {
		val goal = current.goal
		val previous = current.target
		val walking = state != null && state !is State.Complete && state !is State.Failed && state != State.Idle
		val moved = previous?.let { if (goal.moves) distanceSquared(it, target) > REROUTE_DISTANCE * REROUTE_DISTANCE else it != target } ?: true
		if (walking && !moved) return
		val request = current.request
		if (walking && request != null) {
			if (!force && player.age - current.routedAt < RETARGET_TICKS) return
			current.routedAt = player.age
			if (with(PathingManager) { retarget(request, target) }) {
				current.target = target
				return
			}
		}
		if (!force && player.age - current.routedAt < REROUTE_TICKS && request != null) return
		current.target = target
		current.routedAt = player.age
		current.request = PathingManager.route(AutomationConfig.DEFAULT, listOf(target), display = goal, heading = goal.heading)
	}

	private fun finish(message: String) {
		info(message, PATHING_SOURCE)
		walk = null
	}

	private fun distanceSquared(a: Stance, b: Stance): Int {
		val dx = a.x - b.x
		val dy = a.y - b.y
		val dz = a.z - b.z
		return dx * dx + dy * dy + dz * dz
	}

	private const val REROUTE_DISTANCE = 3
	private const val REROUTE_TICKS = 20
	private const val RETARGET_TICKS = 5
	private const val REFRESH_TICKS = 20
	private const val MISSING_TICKS = 100
	private const val MAX_FAILURES = 8
}
