package com.lambda.pathing.planning

import com.lambda.pathing.coarse.CoarsePlanningState
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.FakeTerrainSource
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.streaming.PathingWorld
import net.minecraft.util.math.BlockPos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

class EdgeShelfTest {
	private val start = Stance(8, 4, 8)
	private val options = SimpleMoveOptions()

	private val source = FakeTerrainSource(groundY = 4, playerChunkX = 0, playerChunkZ = 0, viewDistance = 8).apply { loadSquare(4) }

	private val world = PathingWorld(SimulationSnapshotBounds(Int.MIN_VALUE, -64, Int.MIN_VALUE, Int.MAX_VALUE, 319, Int.MAX_VALUE), source, HazardRules.AVOID_ALL)

	private val shelf = EdgeShelf(world)

	private fun shelved(goal: Stance): CoarseRoutePlan {
		val lease = shelf.lease(options, listOf(goal), world.snapshot)
		val state = CoarsePlanningState(world.snapshot, options, start, goal, shared = lease.edges)
		val coarse = CoarseService(world, listOf(goal), { listOf(state) }, listOf(start), 200_000, subscribe = { lease.events }, stopped = { _, intact -> shelf.giveBack(lease, intact) })
		return try {
			coarse.start()
			coarse.follow(0, start, SpeedClass.STOPPED)
			assertNotNull(coarse.awaitRoute(0, start, cancelled = { false })).route
		} finally {
			shelf.closing(lease)
			coarse.close()
		}
	}

	private fun fresh(goal: Stance): CoarseRoutePlan {
		val coarse = CoarseService(world, listOf(CoarsePlanningState(world.snapshot, options, start, goal)), listOf(start), 200_000)
		return try {
			coarse.start()
			coarse.follow(0, start, SpeedClass.STOPPED)
			assertNotNull(coarse.awaitRoute(0, start, cancelled = { false })).route
		} finally {
			coarse.close()
		}
	}

	@Test
	fun `a journey borrowing a shelved cache plans what a fresh one plans after terrain changed in between`() {
		val goal = Stance(500, 4, 8)
		val before = shelved(goal)
		for (z in -40..40) for (y in 4..6) {
			source.set(20, y, z, SnapshotBlockPhysics.FULL_CUBE)
			world.onBlockChanged(BlockPos(20, y, z))
		}
		val borrowed = shelved(goal)
		assertEquals(1L, shelf.lends, "the second journey borrows the first one's edges")
		val expected = fresh(goal)
		assertNotEquals(before.nodes, expected.nodes, "the wall must change the route")
		assertEquals(expected.nodes, borrowed.nodes)
		assertEquals(expected.lowerBoundTicks, borrowed.lowerBoundTicks)

		val other = Stance(500, 4, 60)
		val retargeted = shelved(other)
		assertEquals(2L, shelf.lends, "another goal on dry land borrows the same edges")
		assertEquals(fresh(other).nodes, retargeted.nodes)
	}
}
