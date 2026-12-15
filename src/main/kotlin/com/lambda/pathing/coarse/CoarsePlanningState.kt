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

package com.lambda.pathing.coarse

import com.lambda.pathing.coarse.edges.CoarseEdgeCache
import com.lambda.pathing.core.CellBox
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseMoveCosts
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.WaterCells
import com.lambda.pathing.world.RememberedTerrain
import com.lambda.pathing.world.streaming.WorldEventBatch
import kotlin.math.abs

private val SPRINT_MOVE_COSTS: CoarseMoveCosts by lazy { CoarseMoveCosts.measured(sprint = true) }

private val WALK_MOVE_COSTS: CoarseMoveCosts by lazy { CoarseMoveCosts.measured(sprint = false) }

internal class CoarsePlanningState(
	private val view: CoarseVoxelView,
	moveOptions: SimpleMoveOptions,
	start: Stance,
	goal: Stance,
	private val memory: RememberedTerrain? = null,
	private val alternatives: List<Stance> = emptyList(),
	private val shared: SharedEdges? = null,
	private val heading: Heading? = null,
	private val edgeWorkers: Int = 0,
) {
	private var options = moveOptions

	private var moves = libraryFor(moveOptions)

	private var sharable = true

	private fun sharing(goal: Stance): SharedEdges? = shared?.takeIf { sharable && view.medium(goal.x, goal.y, goal.z) != Medium.WATER }

	var goal: Stance = goal
		private set

	var planner = CoarsePlanner(view, moves, start, goal, alternatives, shared = sharing(goal), heading = heading, edgeWorkers = edgeWorkers)
		private set

	val edges: SharedEdges? get() = planner.sharedEdges

	fun retarget(goal: Stance, from: Stance, speed: SpeedClass) {
		this.goal = goal
		planner.leaveShared()
		planner = CoarsePlanner(view, moves, from, goal, alternatives, reuse = planner, shared = sharing(goal), heading = heading, edgeWorkers = edgeWorkers).apply { updateStart(from, speed) }
	}

	fun rebuild(from: Stance, speed: SpeedClass) {
		planner.leaveShared()
		planner = CoarsePlanner(view, moves, from, goal, alternatives, shared = sharing(goal), heading = heading, edgeWorkers = edgeWorkers).apply { updateStart(from, speed) }
	}

	fun sprintFallback(from: Stance, speed: SpeedClass): Boolean {
		if (options.allowSprint || !options.sprintIfNeeded) return false
		options = options.copy(allowSprint = true, sprintIfNeeded = false)
		moves = libraryFor(options)
		sharable = false
		rebuild(from, speed)
		return true
	}

	fun repairFrom(start: Stance) {
		planner.updateStart(start)
	}

	fun applyEvents(batch: WorldEventBatch, applied: MutableSet<SharedEdges>? = null) {
		edges?.let { if (applied?.add(it) == false) return }
		if (batch.sections.isEmpty() && batch.chunks.isEmpty()) return planner.terrainEdited(batch.changed)
		val changed = if (memory == null) batch.changed else batch.changed + batch.arrived.flatMap(memory::differences)
		planner.terrainChanged(changed + batch.arrived)
	}

	fun forgetMemory(from: Stance, speed: SpeedClass = SpeedClass.STOPPED): Boolean {
		if (memory?.forget() != true) return false
		edges?.reset()
		rebuild(from, speed)
		return true
	}

	fun recallMemory(route: CoarseRoutePlan, from: Stance): Boolean {
		val end = route.goal
		if (memory == null || end == goal || end in alternatives || maxOf(abs(end.x - from.x), abs(end.z - from.z)) > MEMORY_LOOKAHEAD_BLOCKS) return false
		val recalled = memory.recall(end)
		if (recalled.isEmpty()) return false
		planner.terrainChanged(recalled)
		return true
	}

	fun routePlan(snapshotRevision: Long, cancelled: () -> Boolean, maxExpansions: Int): CoarseRoutePlan? {
		if (planner.repair(maxExpansions = maxExpansions, cancelled = cancelled).provenUnreachable) return null
		return planner.routePlan(snapshotRevision, cancelled = cancelled)
			?: planner.resynchronizedRoutePlan(snapshotRevision, cancelled = cancelled, maxExpansions = maxExpansions)
	}

	private companion object {
		const val MEMORY_LOOKAHEAD_BLOCKS = 640

		const val CACHED_LIBRARIES = 4

		val libraries = object : LinkedHashMap<SimpleMoveOptions, SimpleMoveLibrary>(CACHED_LIBRARIES, 0.75f, true) {
			override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SimpleMoveOptions, SimpleMoveLibrary>): Boolean = size > CACHED_LIBRARIES
		}

		fun libraryFor(options: SimpleMoveOptions): SimpleMoveLibrary = synchronized(libraries) {
			libraries.getOrPut(options) { SimpleMoveLibrary.build(costs = if (options.allowSprint) SPRINT_MOVE_COSTS else WALK_MOVE_COSTS, options = options) }
		}
	}
}

class SharedEdges internal constructor(private var goals: List<Stance>) {
	private val members = ArrayList<CoarsePlanner>()
	private var cache: CoarseEdgeCache? = null

	private var frontier: FrontierCells? = null

	private var prefetch: PredecessorPrefetch? = null

	internal fun prefetch(view: CoarseVoxelView, moves: SimpleMoveLibrary, workers: Int): PredecessorPrefetch? =
		if (workers < 2) null else prefetch ?: PredecessorPrefetch(view, moves, goals, workers).also {
			prefetch = it
			cache?.sharedRows = it.rows
		}

	internal val dispatched: Long get() = prefetch?.dispatched ?: 0L

	internal fun close() {
		prefetch?.close()
		prefetch = null
		cache?.sharedRows = null
	}

	internal fun cache(view: CoarseVoxelView, moves: SimpleMoveLibrary): CoarseEdgeCache =
		cache?.takeIf { it.library === moves } ?: CoarseEdgeCache(view.cursor(), moves, goals).also { cache = it }

	internal fun lendTo(goals: List<Stance>, view: CoarseVoxelView): Boolean {
		members.clear()
		if (goals.toSet() == this.goals.toSet()) return true
		val swapped = (goals + this.goals).filter { it !in goals || it !in this.goals }
		if (swapped.any { WaterCells.openWater(view, it.x, it.y, it.z) }) return false
		this.goals = goals
		cache?.goals = goals
		close()
		return true
	}

	internal fun release() {
		members.clear()
		close()
	}

	internal fun frontier(view: CoarseVoxelView, moves: SimpleMoveLibrary): FrontierCells =
		frontier ?: FrontierCells(view, moves).also { frontier = it }

	internal fun join(planner: CoarsePlanner) {
		members += planner
	}

	internal fun leave(planner: CoarsePlanner) {
		members.remove(planner)
	}

	internal fun reset() {
		members.clear()
		cache = null
		frontier = null
		close()
	}

	internal fun terrainChanged(changed: List<CellBox>) {
		cache?.invalidate(changed)
		prefetch?.invalidate(changed)
		frontier?.refresh(changed)
		for (member in members) member.worldChanged(changed)
	}

	internal fun terrainEdited(edited: List<CellBox>) {
		cache?.invalidate(edited)
		prefetch?.invalidate(edited)
		val before = frontier?.revision
		frontier?.refresh(edited)
		val moved = frontier?.revision != before
		for (member in members) member.worldEdited(edited, moved)
	}

	internal fun restart() {
		for (member in members) member.restart()
	}
}
