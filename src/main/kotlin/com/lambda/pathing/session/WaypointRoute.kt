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

package com.lambda.pathing.session

import com.lambda.Lambda.LOG
import com.lambda.context.Automated
import com.lambda.pathing.coarse.Heading
import com.lambda.pathing.core.ArrivalMode
import com.lambda.pathing.core.Stance
import com.lambda.pathing.goal.Goal
import com.lambda.pathing.planning.PlanningJourney
import com.lambda.pathing.planning.PlanningPreparationResult
import com.lambda.pathing.planning.preparePlanning
import com.lambda.pathing.planning.resolveGoalStance
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.session.PathingSession.Companion.PATHING_SOURCE
import com.lambda.util.CommunicationUtils.info
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.util.math.BlockPos
import net.minecraft.world.chunk.ChunkSection

internal class WaypointRoute(private val spares: SpareJourneys) {

	private class Group(val through: List<Stance>, val goal: Stance) {
		val size: Int get() = through.size + 1
	}

	private val queue = ArrayDeque<Group>()
	private var automated: Automated? = null

	private var display: Goal? = null

	private var heading: Heading? = null

	var expectedLeg: Stance? = null
		private set

	val queuedWaypoints: Int get() = queue.sumOf { it.size }

	fun start(automated: Automated, waypoints: List<Stance>, rehearse: Boolean = false, display: Goal? = null, heading: Heading? = null): PathingRequest? {
		drop()
		if (waypoints.isEmpty()) return null
		this.automated = automated
		this.display = display
		this.heading = heading
		val groups = if (automated.pathingConfig.waypointArrival == ArrivalMode.WALK_THROUGH) {
			listOf(Group(waypoints.dropLast(1), waypoints.last()))
		} else {
			waypoints.map { Group(emptyList(), it) }
		}
		val first = groups.first()
		queue.addAll(groups.drop(1))
		expectedLeg = first.goal
		return PathingRequest(automated, first.goal, first.through, rehearsal = waypoints.takeIf { rehearse }, display = display.takeIf { queue.isEmpty() }, heading = heading.takeIf { queue.isEmpty() }).submit()
	}

	fun drop() {
		queue.clear()
		automated = null
		display = null
		heading = null
		expectedLeg = null
		spares.dropWarm()
	}

	fun primeNextLeg(player: ClientPlayerEntity, request: PathingRequest, running: PublishedPath?) {
		val next = queue.firstOrNull() ?: return
		if (running == null || running.partial) return
		val terminal = running.plan.frames.lastOrNull()?.state ?: return
		val resolved = resolveGoalStance(player, next.goal)
		if (spares.warmGoal == resolved) return
		spares.dropWarm()

		val preparation = when (
			val prepared = preparePlanning(player, request, next.goal, next.through, initialOverride = terminal)
		) {
			is PlanningPreparationResult.Ready -> prepared.preparation
			else -> return
		}
		spares.warm(PlanningJourney.open(preparation, player))
		LOG.debug("Pre-warming the next route leg toward {}", preparation.finalGoal)
	}

	fun continueNext() {
		val automated = automated ?: return
		val next = queue.removeFirstOrNull() ?: return drop()
		expectedLeg = next.goal
		info(
			"Route: continuing to ${next.goal}" +
					(next.through.size.takeIf { it > 0 }?.let { " through $it waypoint(s)" } ?: "") +
					(queuedWaypoints.takeIf { it > 0 }?.let { ", $it more after it" } ?: "") + ".",
			PATHING_SOURCE,
		)
		PathingRequest(automated, next.goal, next.through, display = display.takeIf { queue.isEmpty() }, heading = heading.takeIf { queue.isEmpty() }).submit()
	}
}
