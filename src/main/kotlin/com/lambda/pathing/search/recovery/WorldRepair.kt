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

package com.lambda.pathing.search.recovery

import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.PathingChunk
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.WorldSyncResult
import com.lambda.pathing.search.expansion.RouteState
import com.lambda.pathing.search.plan.LegSource
import com.lambda.pathing.search.publication.Certifier
import com.lambda.pathing.search.publication.Finisher
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.search.publication.Publisher
import com.lambda.pathing.search.tree.Frontier
import com.lambda.pathing.search.tree.Incumbent
import com.lambda.pathing.search.tree.SearchTree

internal class WorldRepair(
	private val world: WorldLink?,
	private val tree: SearchTree,
	private val route: RouteState,
	private val frontier: Frontier,
	private val incumbent: Incumbent,
	private val publications: Publications,
	private val publisher: Publisher,
	private val finisher: Finisher,
	private val certifier: Certifier,
	private val field: ValueField,
	private val legs: LegSource?,
) {
	private var retargetedGoal: Stance? = legs?.finalGoal

	fun sync() {
		val root = frontier.root ?: return
		val result = world?.sync(route.plan, root) ?: return
		result.revision?.let(route::advanceRevision)
		if (result.mutations.isNotEmpty() || result.chunks.isNotEmpty()) certifier.forget(result.mutations, result.chunks, publications.cursor() ?: 0)
		repairFor(result.mutations, result.chunks)
		when (result) {
			WorldSyncResult.Quiet -> return

			is WorldSyncResult.Woken -> if (frontier.hasBlocked) {
				finisher.resetSweeps()
				frontier.wakeBlocked()
			}

			is WorldSyncResult.Changed -> {
				finisher.resetSweeps()
				publisher.forgetRefusedCommit()
				val next = result.route
				val goal = legs?.finalGoal
				if (next != null && goal != null && goal != retargetedGoal && next.goal == goal) {
					retargetedGoal = goal
					route.replace(next)
					tree.retarget()
				} else if (next != null && (next.nodes != route.plan.nodes || next.goal != route.plan.goal)) {
					if (next.goal != route.plan.goal) incumbent.clear()
					route.replace(next)
					frontier.updateRoute(route.index)
				} else {
					frontier.rescore()
				}
				frontier.wakeBlocked()
			}
		}
	}

	private fun repairFor(mutations: Set<VoxelPos>, chunks: Set<PathingChunk>) {
		tree.repairAt(publications.repairCut(mutations, chunks) ?: return)
	}
}
