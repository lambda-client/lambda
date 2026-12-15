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

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.CoarsePlanningState
import com.lambda.pathing.coarse.SharedEdges
import com.lambda.pathing.core.Stance
import com.lambda.pathing.debug.PlanningDiagnostics
import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.snapshot.CellEdit
import com.lambda.pathing.world.store.BaritoneCache
import com.lambda.pathing.world.store.TerrainRecorder
import com.lambda.pathing.world.streaming.PathingWorld
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.util.math.BlockPos
import java.util.concurrent.ConcurrentHashMap

internal class PlanningJourney private constructor(
	private val origin: PlanningPreparation,
	private val shared: PathingWorlds.Terrain,
	remembered: BaritoneCache?,
) {
	val world: PathingWorld = shared.world

	val terrain: TerrainRecorder? = shared.recorder

	private var cancelled = false

	var goal: Stance = origin.finalGoal
		private set

	val hazards: HazardRules get() = origin.moveOptions.hazards

	private val coarseView = world.coarseSnapshot

	private val goals = origin.waypoints + origin.finalGoal

	private val starts = listOf(origin.start) + origin.waypoints

	@Volatile
	private var leased: EdgeShelf.Lease? = null

	private fun subscribe(remembered: BaritoneCache?): PathingWorld.WorldEvents {
		if (remembered != null || origin.alternatives.isNotEmpty()) return world.subscribe()
		return shared.shelf.lease(origin.moveOptions, goals, coarseView).also { leased = it }.events
	}

	@Volatile
	private var edges: SharedEdges? = null

	private fun stopped(events: PathingWorld.WorldEvents?, intact: Boolean) {
		val lease = leased ?: return run {
			events?.close()
			edges?.close()
		}
		shared.shelf.giveBack(lease, intact)
	}

	private fun buildLegs(remembered: BaritoneCache?): List<CoarsePlanningState> {
		val memory = remembered?.let { coarseView.remembering(it.sectionsExcept(starts + goals), world::readable) }
		val shared = (leased?.edges ?: SharedEdges(goals)).also { edges = it }
		return goals.indices.map { index ->
			val alternatives = if (index == goals.lastIndex) origin.alternatives else emptyList()
			val heading = if (index == goals.lastIndex) origin.heading else null
			CoarsePlanningState(
				memory ?: coarseView, origin.moveOptions, starts[index], goals[index], memory = memory, alternatives = alternatives,
				shared = shared.takeIf { alternatives.isEmpty() }, heading = heading, edgeWorkers = origin.plannerThreads,
			)
		}
	}

	val coarse = CoarseService(
		world, goals, { buildLegs(remembered) }, starts, origin.coarseExpansionBudget,
		expandsField = !origin.routeOnly,
		finalHeading = origin.heading,
		subscribe = { subscribe(remembered) },
		stopped = ::stopped,
	).also { it.start() }

	var diagnostics: PlanningDiagnostics?
		get() = coarse.diagnostics
		set(value) {
			coarse.diagnostics = value
		}

	private val toggleOriginals = ConcurrentHashMap<Long, Boolean>()

	fun recordUse(pos: BlockPos, open: Boolean) {
		val toggle = world.snapshot.toggleAt(pos.x, pos.y, pos.z) ?: return
		toggleOriginals.putIfAbsent(pos.asLong(), !open)
		if (toggle.pairedY != 0) toggleOriginals.putIfAbsent(BlockPos.asLong(pos.x, pos.y + toggle.pairedY, pos.z), !open)
	}

	fun changedToggles(): List<CellEdit> = toggleOriginals.mapNotNull { (key, original) ->
		val x = BlockPos.unpackLongX(key)
		val y = BlockPos.unpackLongY(key)
		val z = BlockPos.unpackLongZ(key)
		world.snapshot.toggleAt(x, y, z)?.takeIf { it.open != original }?.let { CellEdit(x, y, z, it.physics(it.open)) }
	}

	fun retarget(goal: Stance): Boolean {
		if (origin.waypoints.isNotEmpty()) return false
		if (goal == this.goal) return true
		this.goal = goal
		coarse.retarget(goals.lastIndex, goal)
		return true
	}

	fun cancel() {
		if (cancelled) return
		cancelled = true
		leased?.let(shared.shelf::closing)
		coarse.close()
		PathingWorlds.release(shared)
	}

	fun compatibleWith(preparation: PlanningPreparation): Boolean =
		goal == preparation.finalGoal && origin.moveOptions == preparation.moveOptions && origin.searchDistance == preparation.searchDistance &&
				origin.waypoints.size >= preparation.waypoints.size &&
				origin.waypoints.takeLast(preparation.waypoints.size) == preparation.waypoints

	fun firstLegFor(preparation: PlanningPreparation): Int = goals.size - (preparation.waypoints.size + 1)

	fun planner(leg: Int): CoarsePlanner = coarse.planner(leg)

	companion object {
		fun open(preparation: PlanningPreparation, player: ClientPlayerEntity): PlanningJourney {
			val remembered = if (preparation.useBaritoneCache) BaritoneCache.of(player.entityWorld) else null
			return PlanningJourney(preparation, PathingWorlds.acquire(player, preparation), remembered)
		}
	}
}
