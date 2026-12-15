package com.lambda.pathing.coarse

import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.FakeTerrainSource
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.CoarseService
import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.streaming.PathingWorld
import net.minecraft.util.math.BlockPos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PredecessorPrefetchTest {
	private val start = Stance(8, 4, 8)
	private val goal = Stance(400, 4, 30)

	private fun relief(x: Int, z: Int): Int {
		var h = x * 374761393 + z * 668265263
		h = (h xor (h ushr 13)) * 1274126177
		return (h ushr 28) % 3
	}

	private fun world(): Pair<FakeTerrainSource, PathingWorld> {
		val source = FakeTerrainSource(groundY = 4, playerChunkX = 0, playerChunkZ = 0, viewDistance = 8).apply {
			loadSquare(4)
			for (x in -80..95) for (z in -80..95) for (dy in 0 until relief(x, z)) set(x, 4 + dy, z, SnapshotBlockPhysics.FULL_CUBE)
		}
		return source to PathingWorld(SimulationSnapshotBounds(Int.MIN_VALUE, -64, Int.MIN_VALUE, Int.MAX_VALUE, 319, Int.MAX_VALUE), source, HazardRules.AVOID_ALL)
	}

	private var dispatched = 0L

	private fun plan(world: PathingWorld, workers: Int, edit: (() -> Unit)? = null): Pair<List<Stance>, List<Stance>?> {
		val from = Stance(start.x, 4 + relief(start.x, start.z), start.z)
		val edges = SharedEdges(listOf(goal))
		val state = CoarsePlanningState(world.snapshot, SimpleMoveOptions(), from, goal, shared = edges, edgeWorkers = workers)
		val coarse = CoarseService(world, listOf(state), listOf(from), expansionBudget = 1_000_000)
		try {
			coarse.start()
			coarse.follow(0, from, SpeedClass.STOPPED)
			val first = assertNotNull(coarse.awaitRoute(0, from, cancelled = { false })).route.nodes
			if (edit == null) return first to null
			val seen = coarse.frame(0)
			edit()
			val second = assertNotNull(coarse.awaitFrame(0, 60_000) { it !== seen && it.route.nodes != first }).route.nodes
			return first to second
		} finally {
			dispatched = edges.dispatched
			coarse.close()
			edges.close()
		}
	}

	@Test
	fun `building edges on workers plans exactly what one thread plans, before and after a wall appears`() {
		val (serialSource, serialWorld) = world()
		val (parallelSource, parallelWorld) = world()
		fun wall(source: FakeTerrainSource, world: PathingWorld) {
			for (z in -60..60) for (y in 4..8) {
				source.set(40, y, z, SnapshotBlockPhysics.FULL_CUBE)
				world.onBlockChanged(BlockPos(40, y, z))
			}
		}
		val serial = plan(serialWorld, workers = 0) { wall(serialSource, serialWorld) }
		val parallel = plan(parallelWorld, workers = 4) { wall(parallelSource, parallelWorld) }
		assertTrue(dispatched > 0, "the search must hand nodes to the workers")
		assertNotEquals(serial.first, serial.second, "the wall must change the route")
		assertEquals(serial.first, parallel.first)
		assertEquals(serial.second, parallel.second)
	}
}
