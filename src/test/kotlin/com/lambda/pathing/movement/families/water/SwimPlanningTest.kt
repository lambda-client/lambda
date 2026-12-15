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

package com.lambda.pathing.movement.families.water

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.VirtualExecutor
import com.lambda.pathing.fixtures.VirtualSearchClock
import com.lambda.pathing.fixtures.edgesFrom
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.fixtures.walkFrom
import com.lambda.pathing.fixtures.water
import com.lambda.pathing.movement.BodyState
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.MovementSimulator
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.search.WorldLink
import com.lambda.pathing.search.WorldSyncResult
import com.lambda.pathing.search.plan.TrajectoryPlan
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import com.lambda.pathing.search.SearchClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Surface swimming: a pool between two banks is crossed by walking off the near bank into the
 * water, swimming at the surface and climbing out over the far bank, and the coarse swim rate
 * is what the simulated stroke actually achieves.
 */
class SwimPlanningTest {
	init {
		MinecraftBootstrap.ensure()
	}

	@Test
	fun `a pool between one block banks is swum across`() {
		val environment = pool(width = 8)
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), Stance(-2, 64, 0), Stance(10, 64, 0))
		assertTrue(planner.repair().converged, "the pool crossing must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the pool must carry a route")
		val movements = route.edges.map { it.movement }
		assertTrue(movements.any { it == MovementId.ENTER_WATER || it == MovementId.FALL } && MovementId.SWIM in movements && MovementId.EXIT_WATER in movements, "the route must swim: $movements")

		val outcome = walkFrom(route, planner, resting(Vec3d(-1.5, 64.0, 0.5), -90.0), environment)
		val path = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the crossing must be certified, got $outcome")
		val frames = path.plan.frames
		assertTrue(frames.count { it.state.touchingWater } > 20, "the tape must swim the pool")
		val entry = frames.first { it.state.touchingWater }.state.position.x
		assertTrue(entry >= MIN_JUMP_ENTRY_BLOCKS, "the bank must jump into the pool instead of wading in: entered at x=%.2f".format(entry))
		val wet = frames.indexOfFirst { it.state.touchingWater }
		val stroking = frames.indexOfFirst { it.state.swimming }
		assertTrue(stroking in wet..wet + MAX_STROKE_ENTRY_FRAMES, "the plunge must turn straight into the sprint stroke: water at $wet, swimming at $stroking")
		assertEquals(Stance(10, 64, 0), Stance.of(frames.last().state.position, onGround = true))
	}

	@Test
	fun `a bank under a low roof enters the pool without a running jump`() {
		val environment = pool(width = 8, roofOverBank = true)
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), Stance(-2, 64, 0), Stance(10, 64, 0))
		assertTrue(planner.repair().converged, "the roofed pool crossing must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the roofed pool must carry a route")
		val outcome = walkFrom(route, planner, resting(Vec3d(-1.5, 64.0, 0.5), -90.0), environment)
		val path = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the roofed crossing must be certified, got $outcome")
		val frames = path.plan.frames
		assertTrue(frames.none { it.state.position.x < 0.0 && it.state.position.y > 64.3 }, "no jump may start under the roof")
		assertEquals(Stance(10, 64, 0), Stance.of(frames.last().state.position, onGround = true))
	}

	@Test
	fun `a long swim is published and adopted afloat before the far bank is reached`() {
		val crossing = crossLongPool(stallTicks = 0)
		assertTrue(crossing.afloat > 0 && crossing.executor.adoptions >= crossing.afloat, "tapes must be published and adopted mid-pool, ending in a float: $crossing")
		assertEquals(0, crossing.floating, "a search that keeps up never leaves the body treading water")
	}

	@Test
	fun `a stalled search leaves the body treading water and resumes from the float`() {
		val crossing = crossLongPool(stallTicks = 100)
		assertTrue(crossing.floating in 20..120, "the body must tread water through the stall and resume within it: $crossing")
		assertTrue(crossing.plan.frames.indices.none { crossing.plan.tape[it].forward == 0.0 && crossing.plan.frames[it].state.eyeInWater }, "treading water keeps the eyes above the surface")
	}

	@Test
	fun `a plunge below the floating level resumes from the float instead of treading out the hold tape`() {
		val crossing = crossLongPool(stallTicks = 0, start = ::plunged)
		assertTrue(crossing.floating < MAX_PLUNGE_FLOAT_FRAMES, "the hold tape must offer roots at the level the body floats at: $crossing")
	}

	private fun plunged(environment: SnapshotSimulationEnvironment): MovementSimulationState {
		val simulator = MovementSimulator(ProbeScenarios.PROFILE, environment, resting(Vec3d(-1.5, 64.0, 0.5), -90.0))
		repeat(PLUNGE_SEARCH_TICKS) { tick ->
			val state = simulator.tickMovement(MovementSimulationInput(forward = 1.0, sprint = true, jump = tick == 2, rotation = Rotation(-90.0, 0.0)))
			if (state.touchingWater && state.velocity.y < 0.0 && state.position.y < 63.0) return state
		}
		error("the run-up never sank below the surface level")
	}

	private class Crossing(val plan: TrajectoryPlan, val executor: VirtualExecutor, val afloat: Int) {
		val floating = plan.frames.indices.count { plan.tape[it].forward == 0.0 && plan.frames[it].state.touchingWater }

		override fun toString() = "frames=${plan.frames.size} floating=$floating afloat=$afloat adoptions=${executor.adoptions}"
	}

	/** Crosses a pool forty blocks long behind a slow search; the planner thread starves once a mid-pool tape is out. */
	private fun crossLongPool(stallTicks: Int, start: (SnapshotSimulationEnvironment) -> MovementSimulationState = { resting(Vec3d(-1.5, 64.0, 0.5), -90.0) }): Crossing {
		val environment = pool(width = 40)
		val initial = start(environment)
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), Stance.of(initial.position, initial.onGround), Stance(42, 64, 0))
		assertTrue(planner.repair().converged, "the long pool must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the long pool must carry a route")
		val clock = VirtualSearchClock(microsPerExpansion = SLOW_SEARCH_MICROS)
		val executor = VirtualExecutor(clock)
		var afloat = 0
		var tailStart = -1
		var starved = false
		val starving = object : SearchClock {
			override fun elapsedMillis() = clock.elapsedMillis()

			override fun onExpansion() {
				clock.onExpansion()
				if (!starved && tailStart >= 0 && executor.executedFrames > 0) {
					clock.stall(maxOf(0, tailStart - executor.executedFrames) + stallTicks)
					starved = true
				}
			}
		}
		val outcome = walkHorizon(
			route, planner, initial, ProbeScenarios.PROFILE, environment, MotionConstraints(),
			execution = executor, clock = starving, started = System.currentTimeMillis(),
			publish = { path, _ ->
				executor.offer(path)
				if (path.partial && path.plan.frames.last().state.touchingWater) {
					afloat++
					if (stallTicks > 0 && !starved) tailStart = path.plan.segments.last().startFrame
				}
			},
			world = object : WorldLink {
				override fun await(timeoutMillis: Long) = false
				override fun loadable(chunkX: Int, chunkZ: Int) = true
				override fun sync(route: CoarseRoutePlan, from: BodyState): WorldSyncResult = WorldSyncResult.Quiet
			},
		)
		val path = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the long swim must arrive, got $outcome")
		return Crossing(path.plan, executor, afloat)
	}

	@Test
	fun `an off-axis swim holds a steady heading instead of following the octile staircase`() {
		val environment = lake(length = 44, halfWidth = 20)
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), Stance(-2, 64, -8), Stance(46, 64, 9))
		assertTrue(planner.repair().converged, "the lake crossing must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the lake must carry a route")
		val outcome = walkFrom(route, planner, resting(Vec3d(-1.5, 64.0, -7.5), -90.0), environment)
		val path = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the crossing must be certified, got $outcome")
		val swum = path.plan.frames.map { it.state }.filter { it.touchingWater && it.position.x in 4.0..36.0 }
		val travelled = swum.zipWithNext().sumOf { (a, b) -> hypot(b.position.x - a.position.x, b.position.z - a.position.z) }
		val straight = hypot(swum.last().position.x - swum.first().position.x, swum.last().position.z - swum.first().position.z)
		val bearing = Math.toDegrees(atan2(swum.last().position.z - swum.first().position.z, swum.last().position.x - swum.first().position.x)) - 90.0
		val yaws = path.plan.frames.filter { it.state.touchingWater && it.state.position.x in 8.0..32.0 }.mapNotNull { it.input.rotation?.yaw }
		val heading = yaws.map { abs(Rotation.wrap(it - bearing)) }.average()
		println("[swim] stretch=%.4f heading error=%.1f deg over %d frames".format(travelled / straight, heading, yaws.size))
		assertTrue(path.plan.frames.count { it.state.swimming } > MIN_STROKE_FRAMES, "open water must be crossed with the sprint stroke")
		assertTrue(heading < MAX_OPEN_WATER_HEADING_ERROR, "open water must be swum on one heading, not an octile staircase: mean error %.1f deg".format(heading))
		assertTrue(travelled / straight < MAX_OPEN_WATER_STRETCH, "open water must be swum on a straight line: stretch %.3f".format(travelled / straight))
	}

	@Test
	fun `only swimming moves leave the water`() {
		val environment = pool(width = 8)
		val library = moveLibrary(SimpleMoveOptions(allowClimbing = true, allowSlimeBounces = true, allowDeepDropJumps = true))
		for (x in 0 until 8) {
			val stance = Stance(x, 63, 0)
			assertTrue(library.isStance(environment, stance), "the surface is a stance: $stance")
			val edges = library.edgesFrom(environment, stance)
			assertTrue(edges.isNotEmpty(), "the surface must have moves: $stance")
			assertTrue(edges.all { it.movement in MovementId.AQUATIC }, "no land move departs from water at $stance: ${edges.map { it.movement }}")
		}
		val bank = library.edgesFrom(environment, Stance(-1, 64, 0))
		assertTrue(bank.none { it.movement == MovementId.SWIM || it.movement == MovementId.EXIT_WATER }, "a bank is not water: $bank")
		assertTrue(bank.any { it.movement == MovementId.ENTER_WATER && it.to == Stance(0, 63, 0) }, "the bank must step into the pool: $bank")
	}

	@Test
	fun `the coarse swim rate is the simulated paddle and the stroke outpaces it`() {
		val environment = pool(width = 40)
		fun rate(input: (MovementSimulationState) -> MovementSimulationInput): Double {
			val start = MovementSimulationState.synthetic(ProbeScenarios.PROFILE, Vec3d(0.5, 63.3, 0.5), Rotation(-90.0, 0.0), onGround = false)
			val simulator = MovementSimulator(ProbeScenarios.PROFILE, environment, start)
			val xs = (0 until 300).map { simulator.tickMovement(input(simulator.state)).position.x }
			return 20.0 / (xs.indexOfFirst { it >= 28.0 } - xs.indexOfFirst { it >= 8.0 })
		}
		val paddle = rate { MovementSimulationInput(forward = 1.0, jump = it.touchingWater, sprint = true, rotation = Rotation(-90.0, 0.0)) }
		val stroke = rate { MovementSimulationInput(forward = 1.0, sprint = true, sneak = !it.swimming, rotation = Rotation(-90.0, -30.0)) }
		assertTrue(abs(paddle - CoarseMoveRates.SWIM_BLOCKS_PER_TICK) < 0.002, "paddle measured $paddle b/t against ${CoarseMoveRates.SWIM_BLOCKS_PER_TICK}")
		assertTrue(stroke > paddle * MIN_STROKE_GAIN, "the sprint stroke must outpace the paddle: $stroke against $paddle b/t")
	}

	private fun lake(length: Int, halfWidth: Int): SnapshotSimulationEnvironment {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -6..length + 6) for (z in -halfWidth - 4..halfWidth + 4) {
			blocks[BlockPos(x, 60, z)] = SnapshotBlockPhysics.FULL_CUBE
			val water = x in 0 until length
			for (y in 61..63) {
				blocks[BlockPos(x, y, z)] = when {
					!water -> SnapshotBlockPhysics.FULL_CUBE
					y == 63 -> SnapshotBlockPhysics.water()
					else -> SnapshotBlockPhysics.water(1.0f)
				}
			}
		}
		return SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-10, 50, -halfWidth - 8, length + 10, 80, halfWidth + 8), blocks)
	}

	@Test
	fun `a river current is crossed to a landing straight across`() {
		val environment = river(flow = Vec3d(1.0, 0.0, 0.0))
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), Stance(LANDING_X, 64, -2), Stance(LANDING_X, 64, RIVER_WIDTH + 2))
		assertTrue(planner.repair().converged, "the crossing must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the river must carry a route")
		val outcome = walkFrom(route, planner, resting(Vec3d(LANDING_X + 0.5, 64.0, -1.5)), environment)
		val path = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the crossing must be certified, got $outcome")
		val drift = path.plan.frames.maxOf { it.state.position.x } - (LANDING_X + 0.5)
		assertTrue(drift < MAX_RIVER_DRIFT, "the swimmer must hold its line against the current: drifted %.2f blocks".format(drift))
		val still = river(flow = Vec3d.ZERO)
		val stillPlanner = CoarsePlanner(still, moveLibrary(SimpleMoveOptions()), Stance(LANDING_X, 64, -2), Stance(LANDING_X, 64, RIVER_WIDTH + 2))
		assertTrue(stillPlanner.repair().converged)
		stillPlanner.expandSearchField()
		val stillPath = assertNotNull((walkFrom(stillPlanner.routePlan(0L)!!, stillPlanner, resting(Vec3d(LANDING_X + 0.5, 64.0, -1.5)), still) as? PathPlanResult.Planned)?.path)
		assertTrue(path.plan.frames.size <= stillPath.plan.frames.size * MAX_RIVER_SLOWDOWN,
			"crossing the current took ${path.plan.frames.size} frames against ${stillPath.plan.frames.size} in still water")
	}

	@Test
	fun `a body standing in a stream holds its place against the current while the search starts`() {
		val environment = stream(flow = Vec3d(1.0, 0.0, 0.0))
		val simulator = MovementSimulator(ProbeScenarios.PROFILE, environment, resting(Vec3d(10.5, 64.0, 0.5), -90.0))
		repeat(3) { simulator.tickMovement(MovementSimulationInput(rotation = Rotation(-90.0, 0.0))) }
		val initial = simulator.state
		assertTrue(initial.touchingWater && initial.onGround, "the body stands in the stream: $initial")
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions()), Stance.of(initial.position, initial.onGround), Stance(STREAM_START + 2, 64, 0))
		assertTrue(planner.repair().converged, "the stream must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the stream must carry a route")
		val clock = VirtualSearchClock(microsPerExpansion = SLOW_SEARCH_MICROS)
		val executor = VirtualExecutor(clock)
		val published = ArrayList<TrajectoryPlan>()
		val outcome = walkHorizon(
			route, planner, initial, ProbeScenarios.PROFILE, environment, MotionConstraints(),
			execution = executor, clock = clock, started = System.currentTimeMillis(),
			publish = { path, _ ->
				published += path.plan
				executor.offer(path)
			},
			world = object : WorldLink {
				override fun await(timeoutMillis: Long) = false
				override fun loadable(chunkX: Int, chunkZ: Int) = true
				override fun sync(route: CoarseRoutePlan, from: BodyState): WorldSyncResult = WorldSyncResult.Quiet
			},
		)
		val hold = assertNotNull(published.firstOrNull(), "a tape must be published while the search starts")
		val drift = hold.frames.maxOf { abs(it.state.position.x - initial.position.x) }
		assertTrue(drift < MAX_HOLD_DRIFT, "the first tape holds the body against the current: drifted %.2f blocks over ${hold.frames.size} frames".format(drift))
		assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the walk upstream must arrive, got $outcome")
	}

	@Test
	fun `no exit climbs out under a block hanging over the water`() {
		val width = 6
		val environment = pool(width, overhang = BlockPos(width - 1, 64, 0))
		val library = moveLibrary(SimpleMoveOptions())
		val covered = library.edgesFrom(environment, Stance(width - 1, 63, 0))
		assertTrue(covered.none { it.movement == MovementId.EXIT_WATER }, "the overhang blocks every exit: ${covered.map { "${it.movement}->${it.to}" }}")
		val open = library.edgesFrom(environment, Stance(width - 1, 63, 1))
		assertTrue(open.any { it.movement == MovementId.EXIT_WATER && it.to == Stance(width, 64, 1) }, "the open column still climbs out: ${open.map { "${it.movement}->${it.to}" }}")
	}

	private fun stream(flow: Vec3d): SnapshotSimulationEnvironment {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in STREAM_START - 3..STREAM_END + 3) for (z in -3..3) {
			blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
			if (x in STREAM_START..STREAM_END && z in -1..1) blocks[BlockPos(x, 64, z)] = SnapshotBlockPhysics.water(STREAM_DEPTH, flow)
			else for (y in 64..66) blocks[BlockPos(x, y, z)] = SnapshotBlockPhysics.FULL_CUBE
		}
		return SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(STREAM_START - 6, 50, -6, STREAM_END + 6, 80, 6), blocks)
	}

	private fun river(flow: Vec3d): SnapshotSimulationEnvironment {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in RIVER_START - 2..RIVER_END + 2) for (z in -6..RIVER_WIDTH + 6) {
			blocks[BlockPos(x, 59, z)] = SnapshotBlockPhysics.FULL_CUBE
			val water = x in RIVER_START..RIVER_END && z in 0 until RIVER_WIDTH
			for (y in 60..63) {
				blocks[BlockPos(x, y, z)] = when {
					!water -> SnapshotBlockPhysics.FULL_CUBE
					y == 63 -> SnapshotBlockPhysics.water(flow = flow)
					else -> SnapshotBlockPhysics.water(1.0f, flow)
				}
			}
			val walled = (z == RIVER_WIDTH && x != LANDING_X) || x < RIVER_START || x > RIVER_END
			if (walled) for (y in 64..66) blocks[BlockPos(x, y, z)] = SnapshotBlockPhysics.FULL_CUBE
		}
		return SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(RIVER_START - 4, 50, -8, RIVER_END + 4, 80, RIVER_WIDTH + 8), blocks)
	}

	private fun pool(width: Int, roofOverBank: Boolean = false, overhang: BlockPos? = null): SnapshotSimulationEnvironment {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -6..width + 6) for (z in -4..4) {
			if (roofOverBank && x < 0) blocks[BlockPos(x, 66, z)] = SnapshotBlockPhysics.FULL_CUBE
			blocks[BlockPos(x, 60, z)] = SnapshotBlockPhysics.FULL_CUBE
			val water = x in 0 until width
			for (y in 61..63) {
				blocks[BlockPos(x, y, z)] = when {
					!water -> SnapshotBlockPhysics.FULL_CUBE
					y == 63 -> SnapshotBlockPhysics.water()
					else -> SnapshotBlockPhysics.water(1.0f)
				}
			}
		}
		overhang?.let { blocks[it] = SnapshotBlockPhysics.FULL_CUBE }
		return SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-10, 50, -10, width + 10, 80, 10), blocks)
	}

	private companion object {
		const val SLOW_SEARCH_MICROS = 20_000L


		const val PLUNGE_SEARCH_TICKS = 80

		const val MAX_PLUNGE_FLOAT_FRAMES = 120

		const val MAX_OPEN_WATER_STRETCH = 1.02

		const val MAX_OPEN_WATER_HEADING_ERROR = 10.0
		const val RIVER_START = -10
		const val RIVER_END = 38
		const val RIVER_WIDTH = 16
		const val LANDING_X = 4
		const val MAX_RIVER_DRIFT = 1.0
		const val MAX_RIVER_SLOWDOWN = 1.15
		const val STREAM_START = -10
		const val STREAM_END = 20
		const val STREAM_DEPTH = 0.44f
		const val MAX_HOLD_DRIFT = 0.5

		const val MIN_JUMP_ENTRY_BLOCKS = 2.5

		const val MIN_STROKE_GAIN = 1.4

		const val MIN_STROKE_FRAMES = 100

		const val MAX_STROKE_ENTRY_FRAMES = 8
	}
}
