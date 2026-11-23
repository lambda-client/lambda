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

package com.lambda.pathing.coarse.edges

import com.lambda.pathing.coarse.PackedStance
import com.lambda.pathing.coarse.SimpleMoveLibrary
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ParkourCourseLayout
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.specialWorld
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.movement.launch.ArcSample
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import pathing.BedrockFieldLayout
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The bulk edge stamper must reproduce the per-stance edge computation exactly: every
 * template at every stance yields the same edge (or none), on plain terrain where the
 * bit path decides, and next to slabs, mud, fences, carpets, slime, ladders, water, phantom
 * blocks and unstreamed sections where it must hand over to the exact path.
 */
class EdgeStamperTest {
	@Test
	fun `stamped edges equal exact edges on the bedrock field`() {
		val environment = ProbeScenarios.bedrockEnvironment()
		val compared = compare(environment, moveLibrary(SimpleMoveOptions(maxJumpDrop = 2)), -2..BedrockFieldLayout.LENGTH, 56..70, -BedrockFieldLayout.HALF_WIDTH..BedrockFieldLayout.HALF_WIDTH)
		assertTrue(compared > 10_000, "the field must yield many edges to compare, got $compared")
	}

	@Test
	fun `stamped edges equal exact edges on parkour courses`() {
		for (seed in 1..3) {
			val scenario = ProbeScenarios.parkour(seed)
			val pads = ParkourCourseLayout.course(jumps = 20, seed = seed).pads
			compare(
				scenario.environment, moveLibrary(scenario.options),
				pads.minOf { it.x } - 2..pads.maxOf { it.x } + 2, 98..112, pads.minOf { it.z } - 2..pads.maxOf { it.z } + 2,
			)
		}
	}

	@Test
	fun `stamped edges equal exact edges next to special blocks and unknown sections`() {
		for (seed in 1..4) {
			val environment = specialWorld(Random(seed))
			for (options in listOf(SimpleMoveOptions(), FIELD_OPTIONS)) {
				compare(environment, moveLibrary(options), 0..47, 60..72, 0..47)
			}
		}
	}

	/**
	 * Ceilings two, three and four blocks above uneven floors with holes: jumps under them fly
	 * arcs cut short where the head meets the ceiling, which the stamper must find exactly where
	 * the exact probe does.
	 */
	@Test
	fun `stamped edges equal exact edges under ceilings`() {
		for (seed in 1..3) {
			val random = Random(seed)
			val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
			for (x in -4..51) for (z in -4..51) {
				val floor = 62 + random.nextInt(2)
				if (random.nextInt(5) != 0) for (y in 58..floor) blocks[BlockPos(x, y, z)] = SnapshotBlockPhysics.FULL_CUBE
				val ceiling = floor + 3 + random.nextInt(3)
				for (y in ceiling..ceiling + 1) blocks[BlockPos(x, y, z)] = SnapshotBlockPhysics.FULL_CUBE
			}
			val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-16, 48, -16, 63, 95, 63), blocks)
			for (options in listOf(SimpleMoveOptions(), FIELD_OPTIONS)) {
				compare(environment, moveLibrary(options), 0..47, 60..68, 0..47)
			}
		}
	}

	private fun compare(environment: SnapshotSimulationEnvironment, moves: SimpleMoveLibrary, xs: IntRange, ys: IntRange, zs: IntRange): Int {
		val view = environment.cursor()
		val stamper = EdgeStamper(view, moves, StanceMemo(view, moves))
		val cache = CoarseEdgeCache(view, moves)
		var compared = 0
		for (y in ys) for (z in zs) for (x in xs) {
			val origin = Stance(x, y, z)
			val node = PackedStance.pack(origin, SpeedClass.STOPPED)
			val tabled = ArrayList<String>()
			cache.forEachEdgeFrom(node) { template, ticks, standing -> tabled += "${template.id.value} $ticks $standing" }
			val incoming = ArrayList<String>()
			cache.forEachEdgeTo(node) { template, ticks, standing -> incoming += "${template.id.value} $ticks $standing" }
			if (!moves.isStance(view, origin)) {
				assertTrue(tabled.isEmpty() && incoming.isEmpty(), "a non-stance has no edges: $origin")
				continue
			}
			val exactEdges = ArrayList<String>()
			for (template in moves.templates(view, origin)) {
				val exact = template.edge(view, origin)
				val stamped = stamper.edge(template, origin)
				assertSame(exact, stamped, "template ${template.id} ${template.movement}(${template.dx},${template.dy},${template.dz}) at $origin")
				if (exact != null) {
					compared++
					if (moves.isStance(view, exact.to)) exactEdges += "${template.id.value} ${exact.lowerBoundTicks} ${exact.standingStart}"
				}
				if (exact != null && compared % READ_SET_SAMPLE == 0) {
					assertEquals(exact.readSet.toSet(), stamped!!.readSet.toSet(), "read set of template ${template.id} at $origin")
				}
			}
			assertEquals(exactEdges, tabled, "outgoing edges at $origin")
			val exactIncoming = moves.templates.mapNotNull { template ->
				val from = origin.offset(-template.dx, -template.dy, -template.dz)
				if (!moves.isStance(view, from) || template !in moves.templates(view, from)) return@mapNotNull null
				template.edge(view, from)?.let { "${template.id.value} ${it.lowerBoundTicks} ${it.standingStart}" }
			}
			assertEquals(exactIncoming, incoming, "incoming edges at $origin")
		}
		return compared
	}

	private fun assertSame(exact: CoarseEdge?, stamped: CoarseEdge?, context: String) {
		if (exact == null || stamped == null) return assertEquals(exact == null, stamped == null, "edge presence: $context, exact=$exact stamped=$stamped")
		assertEquals(exact.comparable(), stamped.comparable(), context)
		val exactArc = exact.bounce?.arc
		val stampedArc = stamped.bounce?.arc
		if (exactArc != null && stampedArc != null) {
			assertTrue(
				exactArc.heights.contentEquals(stampedArc.heights) && exactArc.distances.contentEquals(stampedArc.distances) &&
					exactArc.exitSpeed == stampedArc.exitSpeed,
				"bounce arc: $context",
			)
		}
	}

	private fun CoarseEdge.comparable() = copy(readSet = emptySet(), bounce = bounce?.copy(arc = NO_ARC))

	private companion object {
		const val READ_SET_SAMPLE = 97

		val NO_ARC = ArcSample(DoubleArray(0), DoubleArray(0), 0.0)

		val FIELD_OPTIONS = SimpleMoveOptions(
			maxJumpDrop = 2, maxJumpSpan = 3, allowClimbing = true, allowSlimeBounces = true, maxBounceDrop = 5, allowDeepDropJumps = true,
			allowNeoJumps = true,
		)
	}
}
