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

package com.lambda.pathing.movement

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.fixtures.VirtualExecutor
import com.lambda.pathing.fixtures.VirtualSearchClock
import com.lambda.pathing.physics.Exhaustion
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.world.block.BlockPhysicsTable
import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.block.Blocks
import net.minecraft.block.LadderBlock
import net.minecraft.block.StairsBlock
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SaveFoodTest {
	init {
		MinecraftBootstrap.ensure()
	}

	private class Walk(val frames: Int, val jumps: Int, val sprintFrames: Int, val exhaustion: Double)

	private fun floor(x: IntRange, z: IntRange, extra: Map<BlockPos, SnapshotBlockPhysics> = emptyMap()) = SnapshotSimulationEnvironment.synthetic(
		SimulationSnapshotBounds(-8, 56, -12, 56, 80, 12),
		buildMap { for (bx in x) for (bz in z) put(BlockPos(bx, 63, bz), SnapshotBlockPhysics.FULL_CUBE); putAll(extra) },
	)

	private fun walk(environment: SnapshotSimulationEnvironment, options: SimpleMoveOptions, constraints: MotionConstraints, goal: Stance = Stance(48, 64, 0), yaw: Double = -90.0): Walk {
		val planner = CoarsePlanner(environment, moveLibrary(options), Stance(0, 64, 0), goal)
		assertTrue(planner.repair().converged)
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L))
		val start = resting(Vec3d(0.5, 64.0, 0.5), yaw)
		val clock = VirtualSearchClock()
		val executor = VirtualExecutor(clock)
		val outcome = walkHorizon(
			route, planner, start, ProbeScenarios.PROFILE, environment, constraints,
			execution = executor, publish = { path, _ -> executor.offer(path) }, clock = clock, started = System.currentTimeMillis(),
		)
		val plan = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "the run must arrive, got $outcome").plan
		var before = plan.initialState
		var jumps = 0
		var sprinting = 0
		var spent = 0.0
		for (frame in plan.frames) {
			if (before.onGround && !frame.state.onGround && frame.state.position.y > before.position.y) jumps++
			if (frame.state.isSprinting) sprinting++
			spent += Exhaustion.step(before, frame.state)
			before = frame.state
		}
		return Walk(plan.frames.size, jumps, sprinting, spent)
	}

	private val frugalOptions = SimpleMoveOptions(allowSprint = false, sprintIfNeeded = true, foodTicks = FOOD_TICKS)

	private val frugalConstraints = MotionConstraints(sprintModes = listOf(false), sprintIfNeeded = true, foodTicks = FOOD_TICKS)

	@Test
	fun `save food walks a flat run without sprinting or jumping`() {
		val environment = floor(-6..54, -4..4)
		val normal = walk(environment, SimpleMoveOptions(), MotionConstraints())
		val frugal = walk(environment, frugalOptions, frugalConstraints)
		println("[food] flat normal jumps=${normal.jumps} sprint=${normal.sprintFrames} exhaustion=${normal.exhaustion} frugal jumps=${frugal.jumps} sprint=${frugal.sprintFrames} exhaustion=${frugal.exhaustion}")
		assertTrue(normal.sprintFrames > 0, "the default run sprints")
		assertEquals(0, frugal.sprintFrames, "save food never sprints on flat ground")
		assertEquals(0, frugal.jumps, "save food does not jump on flat ground")
		assertEquals(0.0, frugal.exhaustion)
		val turned = walk(environment, frugalOptions, frugalConstraints, yaw = 90.0)
		println("[food] turn frugal jumps=${turned.jumps} exhaustion=${turned.exhaustion}")
		assertEquals(0, turned.jumps, "save food turns around on the ground instead of jumping")
	}

	@Test
	fun `save food walks around a low wall instead of climbing over it`() {
		val wall = buildMap { for (z in -10..3) put(BlockPos(24, 64, z), SnapshotBlockPhysics.FULL_CUBE) }
		val environment = floor(-6..54, -10..10, wall)
		val normal = walk(environment, SimpleMoveOptions(), MotionConstraints())
		val frugal = walk(environment, frugalOptions, frugalConstraints)
		println("[food] wall normal frames=${normal.frames} jumps=${normal.jumps} exhaustion=${normal.exhaustion} frugal frames=${frugal.frames} jumps=${frugal.jumps} exhaustion=${frugal.exhaustion}")
		assertTrue(normal.jumps > 0, "the default run climbs over the wall")
		assertEquals(0, frugal.jumps, "save food takes the opening at the end of the wall")
		assertTrue(frugal.exhaustion < normal.exhaustion)
	}

	@Test
	fun `save food walks up stairs and climbs a ladder without paying for jumps`() {
		val table = BlockPhysicsTable.of(HazardRules.AVOID_ALL)
		val stairs = assertNotNull(table.entry(Blocks.OAK_STAIRS.defaultState.with(StairsBlock.FACING, Direction.EAST)).physics)
		val flight = buildMap {
			for (i in 0..3) for (z in -4..4) {
				for (y in 64 until 64 + i) put(BlockPos(5 + i, y, z), SnapshotBlockPhysics.FULL_CUBE)
				put(BlockPos(5 + i, 64 + i, z), stairs)
			}
			for (x in 9..20) for (z in -4..4) for (y in 64..67) put(BlockPos(x, y, z), SnapshotBlockPhysics.FULL_CUBE)
		}
		val climbing = walk(floor(-6..22, -4..4, flight), frugalOptions, frugalConstraints, goal = Stance(14, 68, 0))
		println("[food] stairs frugal frames=${climbing.frames} jumps=${climbing.jumps} exhaustion=${climbing.exhaustion}")
		assertEquals(0, climbing.jumps, "stairs are walked up")
		assertEquals(0.0, climbing.exhaustion)

		val ladder = assertNotNull(table.entry(Blocks.LADDER.defaultState.with(LadderBlock.FACING, Direction.WEST)).physics)
		val wall = buildMap {
			for (x in 6..20) for (z in -4..4) for (y in 64..69) put(BlockPos(x, y, z), SnapshotBlockPhysics.FULL_CUBE)
			for (z in -4..4) for (y in 64..69) put(BlockPos(5, y, z), if (z == 0) ladder else SnapshotBlockPhysics.FULL_CUBE)
		}
		val options = frugalOptions.copy(allowClimbing = true)
		val climbed = walk(floor(-6..22, -4..4, wall), options, frugalConstraints, goal = Stance(14, 70, 0))
		println("[food] ladder frugal frames=${climbed.frames} jumps=${climbed.jumps} exhaustion=${climbed.exhaustion}")
		assertEquals(1, climbed.jumps, "leaving the ground onto the ladder is the only jump the server counts")
		assertEquals(Exhaustion.WALK_JUMP, climbed.exhaustion, 1e-9)
	}

	@Test
	fun `save food still sprints a gap only a sprint jump clears`() {
		val environment = SnapshotSimulationEnvironment.synthetic(
			SimulationSnapshotBounds(-8, 56, -12, 56, 80, 12),
			buildMap { for (x in -6..54) if (x !in 21..24) for (z in -4..4) put(BlockPos(x, 63, z), SnapshotBlockPhysics.FULL_CUBE) },
		)
		val frugal = walk(environment, frugalOptions, frugalConstraints)
		println("[food] gap frugal frames=${frugal.frames} jumps=${frugal.jumps} sprint=${frugal.sprintFrames} exhaustion=${frugal.exhaustion}")
		assertTrue(frugal.sprintFrames in 1..40, "sprinting only around the gap, got ${frugal.sprintFrames} frames")
		assertTrue(frugal.exhaustion < 1.0, "the crossing burns little food, got ${frugal.exhaustion}")
	}

	private companion object {
		const val FOOD_TICKS = 400.0
	}
}
