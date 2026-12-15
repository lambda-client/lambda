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

package com.lambda.pathing.movement.families.jump

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.fixtures.resting
import com.lambda.pathing.fixtures.walkFrom
import com.lambda.pathing.movement.BodyState
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SteeringField
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WalkingJumpTest {
	init {
		MinecraftBootstrap.ensure()
	}

	@Test
	fun `without sprint a diagonal two-gap is crossed with a walking jump`() {
		val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -3..0) for (z in -3..0) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (x in 3..6) for (z in 3..6) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
		for (x in -6..9) for (z in -6..9) blocks[BlockPos(x, 58, z)] = SnapshotBlockPhysics.FULL_CUBE
		val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-8, 54, -8, 12, 75, 12), blocks)
		val start = Stance(-1, 64, -1)
		val goal = Stance(4, 64, 4)
		val planner = CoarsePlanner(environment, moveLibrary(SimpleMoveOptions(allowSprint = false)), start, goal)
		assertTrue(planner.repair().converged, "the coarse search must converge")
		planner.expandSearchField()
		val route = assertNotNull(planner.routePlan(0L), "the gap must carry a route")
		assertTrue(route.edges.any { it.movement == MovementId.JUMP }, "the route must jump the gap: ${route.edges}")
		val jump = route.edges.first { it.movement == MovementId.JUMP }
		val body = object : BodyState {
			override val state = resting(Vec3d(jump.from.x + 0.5, jump.from.y.toDouble(), jump.from.z + 0.5), -45.0)
			override val stance = jump.from
			override val hazardFrame: Int? = null
			override val speed = 0.0
		}
		val steering = object : SteeringField {
			override fun chain(stance: Stance, firstStep: Stance?, length: Int): List<Stance> = listOfNotNull(stance, firstStep)
			override fun guide(stance: Stance): Double = 0.0
			override fun isMapped(stance: Stance): Boolean = true
		}
		val walking = MotionConstraints(sprintModes = listOf(false))
		val launches = JumpMovement.decisions(DecisionContext(body, jump, walking, environment.cursor(), steering)).filterIsInstance<LaunchDecision>()
		assertTrue(launches.isNotEmpty() && launches.none { it.solution.sprint }, "the jump family must offer walking launches: $launches")
		val outcome = walkFrom(route, planner, resting(Vec3d(-0.5, 64.0, -0.5), -45.0), environment, walking)
		val path = assertNotNull((outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial }, "a walking jump must be certified, got $outcome")
		assertTrue(path.plan.frames.none { it.input.sprint }, "the tape must not sprint")
		assertEquals(goal, Stance.of(path.plan.frames.last().state.position, onGround = true))
	}
}
