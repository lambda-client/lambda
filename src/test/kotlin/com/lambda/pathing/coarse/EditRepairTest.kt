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

import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.FakeTerrainSource
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.streaming.PathingWorld
import net.minecraft.util.math.BlockPos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class EditRepairTest {
	private val ground = 4

	private fun terrain(random: Random): FakeTerrainSource = FakeTerrainSource(groundY = ground, viewDistance = 8).apply {
		loadSquare(4)
		repeat(260) {
			val x = random.nextInt(-60, 60)
			val z = random.nextInt(-60, 60)
			val height = random.nextInt(1, 4)
			for (y in ground until ground + height) set(x, y, z, SnapshotBlockPhysics.FULL_CUBE)
		}
		repeat(60) {
			val x = random.nextInt(-60, 60)
			val z = random.nextInt(-60, 60)
			for (y in ground - 3 until ground) set(x, y, z, SnapshotBlockPhysics.AIR)
		}
	}

	@Test
	fun `repaired searches agree with fresh searches after every block edit`() {
		val random = Random(7)
		val source = terrain(random)
		val world = PathingWorld(SimulationSnapshotBounds(Int.MIN_VALUE, -64, Int.MIN_VALUE, Int.MAX_VALUE, 319, Int.MAX_VALUE), source, HazardRules.AVOID_ALL)
		val events = world.subscribe()
		val view = world.coarseSnapshot
		val moves = moveLibrary()
		val start = Stance(-50, ground, -50)
		val goal = Stance(50, ground, 50)
		for (stance in listOf(start, goal)) for (y in ground until ground + 3) source.set(stance.x, y, stance.z, SnapshotBlockPhysics.AIR)
		val repaired = CoarsePlanner(view, moves, start, goal)
		assertTrue(repaired.repair().converged)
		repaired.expandSearchField()
		val placed = ArrayList<BlockPos>()
		var rerouted = 0
		var previous = assertNotNull(repaired.route()).nodes
		repeat(60) { round ->
			val route = assertNotNull(repaired.route(), "round $round: the repaired search lost its route").nodes
			val edit = when {
				placed.isNotEmpty() && random.nextInt(4) == 0 -> placed.removeAt(random.nextInt(placed.size)).also { source.set(it.x, it.y, it.z, SnapshotBlockPhysics.AIR) }
				else -> {
					val anchor = route[random.nextInt(1, route.size - 1)]
					val pos = if (random.nextBoolean()) BlockPos(anchor.x, anchor.y + random.nextInt(0, 2), anchor.z)
					else BlockPos(anchor.x + random.nextInt(-3, 4), ground + random.nextInt(-1, 3), anchor.z + random.nextInt(-3, 4))
					if (pos.y < ground) source.set(pos.x, pos.y, pos.z, SnapshotBlockPhysics.AIR) else {
						source.set(pos.x, pos.y, pos.z, SnapshotBlockPhysics.FULL_CUBE)
						placed += pos
					}
					pos
				}
			}
			world.onBlockChanged(edit)
			val batch = events.drain()
			world.pinCoarse()
			repaired.terrainEdited(batch.changed)
			assertTrue(repaired.repair().converged)
			repaired.expandSearchField()
			val fresh = CoarsePlanner(view, moves, start, goal)
			assertTrue(fresh.repair().converged)
			fresh.expandSearchField()
			val expected = assertNotNull(fresh.route(), "round $round: fresh search found no route")
			val actual = assertNotNull(repaired.route(), "round $round: repaired search found no route")
			assertEquals(expected.ticks, actual.ticks, 1e-9, "round $round after editing $edit: route cost")
			assertEquals(fresh.stanceCost(start), repaired.stanceCost(start), 1e-9, "round $round: cost from the start")
			for (stance in expected.nodes + actual.nodes) {
				assertEquals(fresh.stanceCost(stance), repaired.stanceCost(stance), 1e-9, "round $round: cost at $stance on a route")
			}
			if (actual.nodes != previous) rerouted++
			previous = actual.nodes
		}
		assertTrue(rerouted >= 10, "the edits changed the route $rerouted times")
		assertTrue(repaired.editRepairs >= 50, "edits were repaired ${repaired.editRepairs} times and restarted ${repaired.editRestarts} times")
	}
}
