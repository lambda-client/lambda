package com.lambda.pathing.planning

import com.lambda.pathing.coarse.CoarsePlanningState
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.FakeTerrainSource
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.streaming.PathingWorld
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GrowingSearchTest {
	private val start = Stance(8, 4, 8)
	private val goal = Stance(600, 4, 140)

	private fun world(radius: Int): PathingWorld {
		val source = FakeTerrainSource(groundY = 4, playerChunkX = 0, playerChunkZ = 0, viewDistance = 12).apply {
			searchDistance = 6
			admissionRadius = radius
			loadSquare(10)
		}
		return PathingWorld(SimulationSnapshotBounds(Int.MIN_VALUE, -64, Int.MIN_VALUE, Int.MAX_VALUE, 319, Int.MAX_VALUE), source, HazardRules.AVOID_ALL)
	}

	private fun reach(nodes: List<Stance>): Double = nodes.maxOf { hypot((it.x - start.x).toDouble(), (it.z - start.z).toDouble()) }

	@Test
	fun `the first route comes from the start area and the routes grow until the full search distance`() {
		val world = world(radius = 1)
		val coarse = CoarseService(world, listOf(CoarsePlanningState(world.snapshot, SimpleMoveOptions(), start, goal)), listOf(start), expansionBudget = 1_000_000)
		val reaches = ArrayList<Double>()
		var last: List<Stance> = emptyList()
		try {
			world.advance()
			coarse.start()
			coarse.follow(0, start, SpeedClass.STOPPED)
			val until = System.nanoTime() + 60_000_000_000L
			var firstFrame: CoarseService.Frame? = null
			while (firstFrame == null) {
				check(System.nanoTime() < until) { "no first route" }
				firstFrame = coarse.awaitFrame(0, 20)
				if (firstFrame == null) world.advance()
			}
			val first = firstFrame.route.nodes
			reaches += reach(first)
			last = first
			var seen = coarse.frame(0)
			while (!world.admissionComplete) {
				check(System.nanoTime() < until) { "the search area never reached the search distance" }
				world.advance()
				coarse.awaitFrame(0, 20) { it !== seen }?.let {
					seen = it
					reaches += reach(it.route.nodes)
					last = it.route.nodes
				}
			}
			repeat(50) {
				world.advance()
				coarse.awaitFrame(0, 20) { it !== seen }?.let {
					seen = it
					reaches += reach(it.route.nodes)
					last = it.route.nodes
				}
			}
		} finally {
			coarse.close()
		}
		assertTrue(reaches.first() < 5 * 16, "the first route stays within the start area: ${reaches.first()}")
		assertTrue(reaches.last() > reaches.first() + 32, "later routes reach further: $reaches")

		val full = world(radius = 6)
		val fresh = CoarseService(full, listOf(CoarsePlanningState(full.snapshot, SimpleMoveOptions(), start, goal)), listOf(start), expansionBudget = 1_000_000)
		val expected = try {
			full.advance()
			fresh.start()
			fresh.follow(0, start, SpeedClass.STOPPED)
			assertNotNull(fresh.awaitRoute(0, start, cancelled = { false })).route.nodes
		} finally {
			fresh.close()
		}
		assertEquals(expected, last, "the grown search ends with the route a full search plans")
	}
}
