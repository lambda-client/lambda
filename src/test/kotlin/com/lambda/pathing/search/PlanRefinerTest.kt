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

package com.lambda.pathing.search

import com.lambda.pathing.coarse.CoarsePlanningState
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.fixtures.VirtualExecutor
import com.lambda.pathing.fixtures.VirtualSearchClock
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.CoarseFollower
import com.lambda.pathing.planning.CoarseService
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.search.plan.LegTouch
import com.lambda.pathing.search.plan.PlanSegment
import com.lambda.pathing.search.refine.PlanImprover
import com.lambda.pathing.search.refine.PlanRefiner
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A plan stitched from two separate walks stops at the waypoint between them. Refining it must
 * graft a walk that keeps its speed through the waypoint onto the second leg's decisions: the
 * stop goes, the waypoint is still touched, and the spliced plan certifies frame for frame.
 */
class PlanRefinerTest {
	private class Stopped(val refiner: PlanRefiner, val spine: PlanRefiner.Plan, val waypoint: Stance, val goal: Stance)

	private fun stoppedAtWaypoint(): Stopped {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (z in -6..100) for (x in -6..6) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-10, 58, -10, 10, 90, 104), blocks)
		val options = SimpleMoveOptions(maxJumpDrop = 2)
		val start = Stance(0, 64, 0)
		val waypoint = Stance(0, 64, 45)
		val goal = Stance(0, 64, 90)
		val first = CoarsePlanningState(environment, options, start, waypoint)
		val second = CoarsePlanningState(environment, options, waypoint, goal)
		val coarse = CoarseService(world = null, legs = listOf(first, second), starts = listOf(start, waypoint), expansionBudget = 200_000)
		coarse.follow(0, start, SpeedClass.STOPPED)
		coarse.settle()
		coarse.follow(1, waypoint, SpeedClass.STOPPED)
		coarse.settle()
		val follower = CoarseFollower(coarse, world = null, environment, leg = 0, checkNotNull(coarse.frame(0)))
		val legs = assertNotNull(follower.planLegs(0), "both legs carry a coarse frame")
		val initial = resting(Vec3d(start.x + 0.5, start.y.toDouble(), start.z + 0.5))

		fun walk(leg: Int, from: com.lambda.pathing.physics.MovementSimulationState, to: Stance): PathPlanResult {
			val clock = VirtualSearchClock(microsPerExpansion = 640L)
			val executor = VirtualExecutor(clock)
			return walkHorizon(
				legs[leg].route, (if (leg == 0) first else second).planner, from, ProbeScenarios.PROFILE, environment, MotionConstraints(),
				execution = executor,
				publish = { path, _ -> executor.offer(path) },
				started = System.currentTimeMillis(),
				clock = clock,
				finalGoal = to,
				field = legs[leg].field,
			)
		}

		val toWaypoint = assertNotNull((walk(0, initial, waypoint) as? PathPlanResult.Planned)?.path, "the first leg must plan")
		val stopped = toWaypoint.plan.frames.last().state
		val toGoal = assertNotNull((walk(1, stopped, goal) as? PathPlanResult.Planned)?.path, "the second leg must plan from rest")
		val offset = toWaypoint.plan.frames.size
		val segments = toWaypoint.plan.segments + toGoal.plan.segments.map {
			when (it) {
				is PlanSegment.Move -> PlanSegment.Move(it.decision, it.entry, it.exit, it.inputs, it.startFrame + offset)
				is PlanSegment.Terminal -> PlanSegment.Terminal(it.entry, it.exit, it.inputs, it.startFrame + offset)
			}
		}
		val spine = PlanRefiner.Plan(segments, listOf(LegTouch(offset, waypoint)))
		val refiner = PlanRefiner(second.planner.moves.catalog, legs, initial, ProbeScenarios.PROFILE, environment, MotionConstraints(), parallelism = 1, cancelled = { false })
		return Stopped(refiner, spine, waypoint, goal)
	}

	@Test
	fun `refining a plan that stops at a walk-through waypoint removes the stop`() {
		val stopped = stoppedAtWaypoint()
		val refiner = stopped.refiner
		val spine = stopped.spine
		var plan = spine
		var index = 0
		while (index < plan.segments.size) {
			refiner.refineAt(plan, index, PlanRefiner.LEVELS.first())?.let { plan = it }
			index++
		}
		assertRefined(stopped, plan)
		println("[refine] spine=${spine.frames} refined=${plan.frames} grafts=${refiner.grafts} expansions=${refiner.expansions}")
	}

	@Test
	fun `the anytime improver removes the stop with randomised searches`() {
		val stopped = stoppedAtWaypoint()
		val improver = PlanImprover(stopped.refiner, stopped.spine, Random(1))
		var plan = stopped.spine
		repeat(IMPROVER_TRIES) { improver.step(minFrame = 0, annealing = true)?.let { plan = it } }
		assertEquals(plan.frames, improver.best.frames, "the improver reports its best plan")
		assertRefined(stopped, plan)
		println("[improve] spine=${stopped.spine.frames} improved=${plan.frames} tries=${improver.iterations} grafts=${stopped.refiner.grafts}")
	}

	private fun assertRefined(stopped: Stopped, plan: PlanRefiner.Plan) {
		val spine = stopped.spine
		val waypoint = stopped.waypoint
		val goal = stopped.goal
		assertTrue(plan.frames < spine.frames, "refining must remove the stop: ${spine.frames} -> ${plan.frames} frames")
		val certified = assertNotNull(stopped.refiner.certify(plan), "the refined plan must certify")
		assertEquals(plan.frames, certified.plan.frames.size, "the certified plan is the refined plan")
		assertEquals(listOf(waypoint), certified.legTouches.map { it.waypoint }, "the waypoint is still touched")
		val touch = certified.legTouches.single().frame
		val frames = certified.plan.frames
		val slow = (touch - 10 until minOf(frames.size, touch + 10)).filter { frames[it].state.velocity.horizontalLength() <= 0.05 }
		assertTrue(slow.isEmpty(), "the refined plan still stands at the waypoint at frames $slow")
		val end = frames.last().state.position
		assertTrue(hypot(end.x - (goal.x + 0.5), end.z - (goal.z + 0.5)) <= MotionConstraints().goalRadius + 1e-6, "the plan ends at $end, not on the goal")
	}

	private companion object {
		const val IMPROVER_TRIES = 24
	}
}
