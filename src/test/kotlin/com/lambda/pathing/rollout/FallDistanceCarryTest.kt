/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.lambda.pathing.rollout

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.HorizontalPoint
import minecraft.MinecraftBootstrap
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.MovementSimulator
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FallDistanceCarryTest {
	private fun body(y: Double, grounded: Boolean, fallen: Double = 0.0) =
		MovementSimulationState.synthetic(ProbeScenarios.PROFILE, Vec3d(0.5, y, 0.5), Rotation(0.0, 0.0), onGround = grounded).copy(fallDistance = fallen)

	@Test
	fun `a plan starting mid-fall counts the fall the body has already taken`() {
		val centre = HorizontalPoint(0.5, 5.0, 0.5)
		fun verdict(from: MovementSimulationState) =
			RolloutEvaluator(from, listOf(centre), centre, MotionConstraints(), climbing = { false }).observe(1, body(5.0, grounded = true))

		assertEquals(RolloutVerdict.Continue, verdict(body(6.0, grounded = false)), "one block is a safe fall")
		assertIs<RolloutVerdict.Failed>(verdict(body(6.0, grounded = false, fallen = 3.5)), "one more block after 3.5 already fallen hurts")
	}

	@Test
	fun `the simulator accumulates the descent and clears it on landing`() {
		MinecraftBootstrap.ensure()
		val environment = SnapshotSimulationEnvironment.synthetic(
			SimulationSnapshotBounds(-8, 0, -8, 8, 16, 8),
			mapOf(BlockPos(0, 4, 0) to SnapshotBlockPhysics.FULL_CUBE),
		)
		val simulator = MovementSimulator(ProbeScenarios.PROFILE, environment, body(9.0, grounded = false, fallen = 0.5))
		var previous = simulator.state
		while (true) {
			val state = simulator.tickMovement(MovementSimulationInput(rotation = Rotation(0.0, 0.0)))
			if (state.onGround) {
				assertEquals(0.0, state.fallDistance)
				break
			}
			assertEquals(0.5 + 9.0 - state.position.y, state.fallDistance, 1.0E-5)
			previous = state
		}
		assertEquals(true, previous.fallDistance > 3.5)
	}
}
