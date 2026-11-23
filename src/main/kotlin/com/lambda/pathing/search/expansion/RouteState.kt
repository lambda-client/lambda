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

import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.Stance
import com.lambda.pathing.world.center
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment

internal class RouteState(
	initial: CoarseRoutePlan,
	private val environment: SnapshotSimulationEnvironment,
) {
	var plan: CoarseRoutePlan = initial
		private set

	val goal: Stance get() = plan.goal

	var goalPoint: HorizontalPoint = goal.center(environment)
		private set

	var index: Map<Stance, Int> = indexOf(initial)
		private set

	var revision: Long = initial.snapshotRevision
		private set

	fun advanceRevision(synced: Long) {
		revision = maxOf(revision, synced)
	}

	fun replace(next: CoarseRoutePlan) {
		plan = next
		goalPoint = goal.center(environment)
		index = indexOf(next)
	}

	private fun indexOf(route: CoarseRoutePlan): Map<Stance, Int> =
		route.nodes.withIndex().associate { (index, node) -> node to index }
}
