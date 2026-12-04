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

package com.lambda.gametest.pathing

import com.lambda.pathing.physics.live.entityBodiesAround
import net.minecraft.client.world.ClientWorld
import com.lambda.gametest.framework.TestBed
import com.lambda.gametest.framework.expect
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.MovementSimulator
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.physics.live.LiveSimulationEnvironment
import com.lambda.pathing.world.block.BlockPhysicsCapture
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import com.lambda.util.player.MovementUtils.buildMovementInput
import net.minecraft.block.ShapeContext
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.util.math.BlockPos
import java.util.concurrent.CompletableFuture
import kotlin.jvm.optionals.getOrNull
import kotlin.math.abs

private const val AXIS_TOLERANCE = 1.0E-6

internal fun TestBed.replayAgainstVanilla(tape: List<MovementSimulationInput>): List<MovementSimulationState> {
	val predicted = player { player ->
		expect(player.isOnGround) { "the player is not standing when the replay starts" }
		val initial = MovementSimulationState.from(player)
		val profile = PlayerPhysicsProfile.capture(player)
		val snapshot = captureAround(player)
		val live = MovementSimulator(profile, LiveSimulationEnvironment(player.entityWorld, player), initial).let { simulator -> tape.map(simulator::tickMovement) }
		val captured = CompletableFuture.supplyAsync {
			MovementSimulator(profile, snapshot, initial).let { simulator -> tape.map(simulator::tickMovement) }
		}.join()
		live.zip(captured).forEachIndexed { frame, (fromWorld, fromSnapshot) ->
			val where = "world against snapshot simulation, frame $frame"
			near(fromWorld.position.x, fromSnapshot.position.x, "$where position.x")
			near(fromWorld.position.y, fromSnapshot.position.y, "$where position.y")
			near(fromWorld.position.z, fromSnapshot.position.z, "$where position.z")
			near(fromWorld.velocity.x, fromSnapshot.velocity.x, "$where velocity.x")
			near(fromWorld.velocity.y, fromSnapshot.velocity.y, "$where velocity.y")
			near(fromWorld.velocity.z, fromSnapshot.velocity.z, "$where velocity.z")
			same(fromWorld.onGround, fromSnapshot.onGround, "$where onGround")
		}
		captured
	}

	val previousInput = player { it.input }
	try {
		tape.forEachIndexed { frame, input ->
			player { player ->
				input.rotation?.let {
					player.yaw = it.yawF
					player.pitch = it.pitchF
				}
				player.input = buildMovementInput(
					forward = input.forward,
					strafe = input.strafe,
					jump = input.jump,
					sneak = input.sneak,
					sprint = input.sprint,
				)
			}
			tick()
			player { compare(predicted[frame], it, "simulation against vanilla, frame $frame") }
		}
	} finally {
		player { it.input = previousInput }
	}
	return predicted
}

private fun compare(expected: MovementSimulationState, player: ClientPlayerEntity, where: String) {
	near(expected.position.x, player.x, "$where position.x")
	near(expected.position.y, player.y, "$where position.y")
	near(expected.position.z, player.z, "$where position.z")
	near(expected.velocity.x, player.velocity.x, "$where velocity.x")
	near(expected.velocity.y, player.velocity.y, "$where velocity.y")
	near(expected.velocity.z, player.velocity.z, "$where velocity.z")
	near(expected.boundingBox.maxY, player.boundingBox.maxY, "$where pose height")
	same(expected.onGround, player.isOnGround, "$where onGround")
	same(expected.isSprinting, player.isSprinting, "$where sprinting")
	same(expected.collidedSoftly, player.collidedSoftly, "$where collidedSoftly")
	same(expected.supportingBlockPos, player.supportingBlockPos.getOrNull(), "$where supportingBlockPos")
	same(expected.velocityAffectingPos, player.velocityAffectingPos, "$where velocityAffectingPos")
	same(expected.touchingWater, player.isTouchingWater, "$where touchingWater")
	same(expected.submergedInWater, player.isSubmergedInWater, "$where submergedInWater")
}

private fun captureAround(player: ClientPlayerEntity): SnapshotSimulationEnvironment {
	val center = player.blockPos
	val bounds = SimulationSnapshotBounds(
		minX = center.x - 6, minY = center.y - 5, minZ = center.z - 6,
		maxX = center.x + 6, maxY = center.y + 6, maxZ = center.z + 14,
	)
	val world = player.entityWorld
	val shapes = ShapeContext.of(player)
	val blocks = buildMap {
		for (x in bounds.minX..bounds.maxX) for (y in bounds.minY..bounds.maxY) for (z in bounds.minZ..bounds.maxZ) {
			val pos = BlockPos(x, y, z)
			put(pos, BlockPhysicsCapture.capture(world.getBlockState(pos), world, pos, shapes))
		}
	}
	return SnapshotSimulationEnvironment.synthetic(bounds, blocks).also { it.entityBodies(entityBodiesAround(world as ClientWorld, player)) }
}

private fun near(expected: Double, actual: Double, what: String) =
	expect(abs(expected - actual) <= AXIS_TOLERANCE) { "$what: expected $expected, got $actual" }

private fun same(expected: Any?, actual: Any?, what: String) =
	expect(expected == actual) { "$what: expected $expected, got $actual" }
