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
import com.lambda.pathing.movement.InputTape
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.rollout.SimulatedTrajectoryFrame
import com.lambda.pathing.rollout.TrajectoryRolloutEngine
import com.lambda.pathing.rollout.TrajectoryRolloutTermination
import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.WorldSyncResult
import com.lambda.pathing.search.expansion.RouteState
import com.lambda.pathing.search.plan.LegSource
import com.lambda.pathing.search.plan.firstRejectedFrame
import com.lambda.pathing.search.plan.repairFrame
import com.lambda.pathing.search.publication.Certifier
import com.lambda.pathing.search.publication.Finisher
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.search.publication.Publisher
import com.lambda.pathing.search.tree.Frontier
import com.lambda.pathing.search.tree.Incumbent
import com.lambda.pathing.search.tree.SearchTree
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.BlockPos
import kotlin.math.abs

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
	private val environment: SnapshotSimulationEnvironment,
	private val profile: PlayerPhysicsProfile,
	private val legs: LegSource?,
) {
	private var retargetedGoal: Stance? = legs?.finalGoal

	private var seenObstacles: LongArray? = world?.obstacles()?.also { if (it.isNotEmpty()) field.obstruct(nearRoute(it)) }

	fun sync() {
		val root = frontier.root ?: return
		syncObstacles()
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

	private fun syncObstacles() {
		val cells = world?.obstacles() ?: return
		val seen = seenObstacles
		if (cells !== seen) {
			seenObstacles = cells
			field.obstruct(nearRoute(cells))
			val known = seen?.let(::LongOpenHashSet)
			val added = cells.filter { known?.contains(it) != true }.map { VoxelPos(BlockPos.unpackLongX(it), BlockPos.unpackLongY(it), BlockPos.unpackLongZ(it)) }
			if (added.isNotEmpty() && (avoid(added) || reExplore())) return
		}
		if (!certifier.entityBlocked) return
		certifier.entityBlocked = false
		tree.repairAt(publications.newest?.anchor ?: frontier.root ?: return)
	}

	private fun reExplore(): Boolean {
		val tip = publications.newest?.anchor ?: frontier.root ?: return false
		val best = incumbent.best
		val target = (if (frontier.hasParked) frontier.parkedEntries.minByOrNull { it.order } else frontier.bestLiveEntryDeeperThan(tip.elapsed))?.anchor
		if (!blocked(tip, best?.anchor, best?.tailFrames.orEmpty()) && !blocked(tip, target, emptyList())) return false
		tree.repairAt(tip)
		return true
	}

	private fun blocked(tip: ValueAnchor, end: ValueAnchor?, tail: List<SimulatedTrajectoryFrame>): Boolean {
		if (end == null || end === tip || !end.descendsFrom(tip)) return false
		val inputs = ArrayList<MovementSimulationInput>()
		for (anchor in end.lineFrom(tip)) inputs += anchor.inputs
		tail.mapTo(inputs) { it.input }
		val replayed = TrajectoryRolloutEngine.rollout(tip.state, profile, tip.worldOver(environment), InputTape(inputs), inputs.size)
		return replayed.termination is TrajectoryRolloutTermination.Rejected
	}

	private fun nearRoute(cells: LongArray): LongArray {
		val nodes = route.plan.nodes
		return cells.filter { cell ->
			val x = BlockPos.unpackLongX(cell)
			val y = BlockPos.unpackLongY(cell)
			val z = BlockPos.unpackLongZ(cell)
			nodes.any { abs(it.x - x) <= OBSTACLE_REACH && abs(it.z - z) <= OBSTACLE_REACH && abs(it.y - y) <= OBSTACLE_REACH }
		}.toLongArray()
	}

	private fun avoid(cells: List<VoxelPos>): Boolean {
		val newest = publications.newest ?: return false
		val plan = newest.plan.plan
		val cursor = maxOf(publications.observedCursor, 0)
		if (!plan.readsAny(cells, cursor, plan.tape.frameCount)) return false
		val blocked = plan.firstRejectedFrame(environment, cursor) ?: return false
		val frame = plan.segments.repairFrame(blocked, cursor, Publications.DIVERGENCE_MARGIN_FRAMES) ?: return false
		val cut = newest.anchor.ancestorAt(frame) ?: return false
		certifier.forget(cells.toSet(), emptySet(), cursor)
		tree.repairAt(cut)
		return true
	}

	private fun repairFor(mutations: Set<VoxelPos>, chunks: Set<PathingChunk>) {
		tree.repairAt(publications.repairCut(mutations, chunks) ?: return)
	}

	private companion object {
		const val OBSTACLE_REACH = 8
	}
}
