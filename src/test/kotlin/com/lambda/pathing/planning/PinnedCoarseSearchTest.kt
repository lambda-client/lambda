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

import com.lambda.pathing.coarse.CoarsePlanningState
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.FakeTerrainSource
import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.streaming.PathingWorld
import net.minecraft.util.math.BlockPos
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PinnedCoarseSearchTest {
	@Test
	fun `a search that needs many passes finishes while blocks keep changing`() {
		val source = FakeTerrainSource(groundY = 4, viewDistance = 8).apply { loadSquare(8) }
		val world = PathingWorld(SimulationSnapshotBounds(Int.MIN_VALUE, -64, Int.MIN_VALUE, Int.MAX_VALUE, 319, Int.MAX_VALUE), source, HazardRules.AVOID_ALL)
		val start = Stance(-120, 4, -120)
		val goal = Stance(120, 4, 120)
		val coarse = CoarseService(world, listOf(CoarsePlanningState(world.coarseSnapshot, SimpleMoveOptions(), start, goal)), listOf(start), expansionBudget = 2_000)
		val running = AtomicBoolean(true)
		val changes = AtomicLong()
		world.coarseSnapshot.collisionShape(start.x + 3, start.y + 2, start.z)
		val toggler = thread(name = "block-toggler") {
			var solid = false
			while (running.get()) {
				solid = !solid
				source.set(start.x + 3, start.y + 2, start.z, if (solid) SnapshotBlockPhysics.FULL_CUBE else SnapshotBlockPhysics.AIR)
				world.onBlockChanged(BlockPos(start.x + 3, start.y + 2, start.z))
				changes.incrementAndGet()
				Thread.sleep(1)
			}
		}
		try {
			world.advance()
			coarse.start()
			coarse.follow(0, start, SpeedClass.STOPPED)
			val until = System.nanoTime() + 60_000_000_000L
			var frame: CoarseService.Frame? = null
			while (frame == null && System.nanoTime() < until) frame = coarse.awaitFrame(0, 50) { it.route.goal == goal }
			assertNotNull(frame, "the search never finished while ${changes.get()} block changes arrived")
			assertTrue(changes.get() > 100, "blocks kept changing during the search")
		} finally {
			running.set(false)
			toggler.join()
			coarse.close()
		}
	}
}
