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

package com.lambda.pathing.movement.launch

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.movement.families.jump.JumpTemplates
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.MovementSimulator
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TouchdownWindowTest {
	init {
		MinecraftBootstrap.ensure()
	}

	@Test
	fun `aimed jump windows start where the simulated body first lands`() {
		for ((dx, dz) in listOf(0 to 4, 1 to 4, 0 to 5)) {
			val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
			for (x in -2..2) for (z in -6..0) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
			blocks[BlockPos(dx, 63, dz)] = SnapshotBlockPhysics.FULL_CUBE
			for (x in -14..14) for (z in -14..dz + 14) blocks.putIfAbsent(BlockPos(x, 40, z), SnapshotBlockPhysics.FULL_CUBE)
			val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-16, 30, -16, 16, 90, dz + 16), blocks)
			val to = Stance(dx, 64, dz)
			val length = hypot(dx.toDouble(), dz.toDouble())
			val unitX = dx / length
			val unitZ = dz / length
			val yaw = Math.toDegrees(atan2(-unitX, unitZ))

			fun lands(along: Double, speed: Double): Boolean {
				val start = MovementSimulationState.synthetic(
					ProbeScenarios.PROFILE, Vec3d(0.5 + unitX * along, 64.0, 0.5 + unitZ * along), Rotation(yaw, 0.0),
					Vec3d(unitX * speed, -0.0784, unitZ * speed), onGround = true, isSprinting = true,
				)
				val simulator = MovementSimulator(ProbeScenarios.PROFILE, environment, start)
				for (tick in 0 until 40) {
					val state = simulator.tickMovement(MovementSimulationInput(forward = 1.0, sprint = true, jump = tick == 0, rotation = Rotation(yaw, 0.0)))
					if (tick > 0 && state.onGround) return Stance.of(state.position, onGround = true) == to
				}
				return false
			}

			val solutions = LaunchSolver.solve(Stance(0, 64, 0), to, JumpTemplates.MODES.filter { it.sprint }, everyLaunch = true, exact = false, touchdown = true)
				.filter { it.holdForward && it.minSpeed > 0.03 && it.launchOffset <= 0.8 }
			assertTrue(solutions.isNotEmpty(), "${dx}x$dz must have aimed solutions")
			for (solution in solutions) {
				assertFalse(lands(solution.launchOffset, solution.minSpeed - 0.02), "${dx}x$dz from ${solution.launchOffset}: the window starts below what lands")
				assertTrue(lands(solution.launchOffset, minOf(solution.minSpeed + 0.02, solution.maxSpeed)), "${dx}x$dz from ${solution.launchOffset}: the window's low end must land")
			}
		}
	}
}
