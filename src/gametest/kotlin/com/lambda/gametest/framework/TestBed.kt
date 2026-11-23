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

package com.lambda.gametest.framework

import com.lambda.pathing.api.PathingService
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.client.MinecraftClient
import net.minecraft.client.network.ClientPlayerEntity
import kotlin.math.abs

@Suppress("UnstableApiUsage")
internal class TestBed(val context: ClientGameTestContext, val server: TestServerContext) {
	val arena = Arena(server)

	var ticks = 0
		private set

	private val notes = ArrayList<String>()

	fun tick(count: Int = 1) {
		repeat(count) {
			context.waitTick()
			ticks++
		}
	}

	fun <T> client(block: (MinecraftClient) -> T): T {
		var result: Result<T>? = null
		context.runOnClient<RuntimeException> { result = Result.success(block(it)) }
		return result!!.getOrThrow()
	}

	fun <T> player(block: (ClientPlayerEntity) -> T): T = client { block(it.player ?: fail("the client has no player")) }

	fun command(command: String) = server.runCommand(command)

	fun note(text: String) {
		notes += text
	}

	fun takeNotes(): String = notes.joinToString("; ").also { notes.clear() }

	fun teleport(x: Double, y: Double, z: Double, yaw: Float = 0f, pitch: Float = 0f, settle: Int = TELEPORT_TICKS) {
		command("/tp $PLAYER $x $y $z $yaw $pitch")
		tick(settle)
	}

	fun stand(x: Double, y: Double, z: Double, yaw: Float = 0f, pitch: Float = 0f) {
		command("/tp $PLAYER $x $y $z $yaw $pitch")
		var settled = 0
		repeat(STAND_LIMIT_TICKS) {
			tick()
			val resting = player {
				it.isOnGround && it.velocity.horizontalLengthSquared() <= RESTING_SPEED_SQUARED &&
					abs(it.x - x) < ARRIVED_DISTANCE && abs(it.z - z) < ARRIVED_DISTANCE
			}
			settled = if (resting) settled + 1 else 0
			if (settled >= RESTING_TICKS) return
		}
		fail("the player did not come to rest at ($x, $y, $z)")
	}

	fun restore() {
		client { PathingService.clear() }
		command("/gamemode creative $PLAYER")
		command("/kill @e[type=!minecraft:player]")
		player {
			if (it.abilities.flying) {
				it.abilities.flying = false
				it.sendAbilitiesUpdate()
			}
		}
		arena.reset()
	}

	companion object {
		const val PLAYER = "Steve"

		private const val TELEPORT_TICKS = 5
		private const val STAND_LIMIT_TICKS = 60
		private const val RESTING_TICKS = 3
		private const val RESTING_SPEED_SQUARED = 1.0E-12
		private const val ARRIVED_DISTANCE = 0.01
	}
}
