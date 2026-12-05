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

import com.lambda.gametest.framework.TestBed
import com.lambda.gametest.framework.expect
import com.lambda.gametest.framework.suite
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.session.PathingSession.State

private val FAR_BANK = Stance(0, 100, 23)

private fun TestBed.buildPool() {
	arena.fill(-8, 95, 3, 8, 99, 20, "stone")
	arena.fill(-8, 100, 3, -8, 101, 20, "stone")
	arena.fill(8, 100, 3, 8, 101, 20, "stone")
	arena.fill(-7, 96, 4, 7, 99, 19, "water")
	arena.fill(-8, 99, 21, 8, 99, 24, "stone")
}

internal val WaterTests = suite("water") {
	scenario("swim-across-pool") {
		buildPool()
		standOnDeck()
		walk(FAR_BANK, within = 280).expectMovement(MovementId.SWIM)
	}

	scenario("dive-under-wall") {
		buildPool()
		arena.fill(-8, 97, 11, 8, 103, 12, "stone")
		standOnDeck()
		walk(FAR_BANK, within = 340).expectMovement(MovementId.DIVE)
	}

	scenario("start-afloat") {
		buildPool()
		teleport(0.5, 99.4, 10.5, settle = 10)
		expect(player { it.isTouchingWater && !it.isOnGround }) { "the player is not afloat" }
		walk(FAR_BANK, within = 280)
	}

	scenario("replan-while-swimming") {
		buildPool()
		standOnDeck()
		val walk = startWalk(FAR_BANK)
		walk.await(400, "swimming mid-pool") { state is State.Executing && player { it.isTouchingWater && it.z > 8.0 } }
		val at = player { it.blockPos }
		arena.fill(at.x - 1, 96, at.z + 2, at.x + 1, 101, at.z + 2, "stone")
		walk.await(40, "the pillar invalidating the tape") { telemetry.recoveries >= 1 }
		walk.finish(within = 400, drift = EXECUTOR_DRIFT, recoveries = ANY_RECOVERIES)
	}

	scenario("starts-afloat-in-a-current") {
		buildPool()
		command("/tick freeze")
		try {
			for ((row, level) in (5..10).zip(1..6)) arena.fill(-7, 99, row, 7, 99, row, "water[level=$level]")
			teleport(0.5, 98.6, 6.5)
			tick(5)
			expect(player { it.isTouchingWater && !it.isOnGround }) { "the player is not afloat" }
			walk(FAR_BANK, within = 400, drift = EXECUTOR_DRIFT)
		} finally {
			command("/tick unfreeze")
		}
	}

	scenario("wades-a-corridor-of-currents") {
		arena.fill(0, 98, 8, 16, 103, 12, "stone")
		arena.clear(1, 100, 9, 14, 102, 11)
		arena.clear(3, 99, 9, 3, 99, 9)
		arena.fill(2, 100, 9, 2, 100, 9, "stone")
		arena.fill(14, 100, 10, 14, 100, 10, "stone")
		for ((x, z) in listOf(3 to 8, 12 to 8, 10 to 12)) arena.fill(x, 100, z, x, 100, z, "water")
		arena.fill(10, 102, 9, 10, 102, 9, "water")
		arena.fill(8, 102, 11, 8, 102, 11, "water")
		tick(160)
		stand(1.5, 100.0, 10.5, yaw = -90f)
		walk(Stance(14, 101, 10), within = 600, drift = EXECUTOR_DRIFT)
	}

	scenario("breathing-stop-in-side-pocket", slow = true) {
		val start = 12
		val length = 54
		val side = 8
		val pocket = start + length / 2
		arena.fill(-4, 88, start - 6, side + 4, 96, start + length + 6, "stone")
		arena.clear(-2, 93, start - 6, 2, 96, start - 1)
		arena.clear(-2, 93, start + length, 2, 96, start + length + 6)
		for (pool in listOf(start, start + length - 2)) {
			arena.fill(-1, 90, pool, 1, 92, pool + 1, "water")
			arena.clear(-1, 93, pool, 1, 96, pool + 1)
		}
		arena.fill(0, 90, start + 2, 0, 91, start + length - 3, "water")
		arena.fill(1, 90, pocket, side, 91, pocket, "water")
		arena.clear(side, 92, pocket, side, 92, pocket)
		command("/gamemode survival ${TestBed.PLAYER}")
		stand(0.5, 93.0, start - 3.5)
		val result = walk(Stance(0, 93, start + length + 3), within = 1600, drift = EXECUTOR_DRIFT, recoveries = ANY_RECOVERIES)
		val deepest = result.samples.maxOf { it.position.x }
		expect(deepest > side - 0.5) { "the body never breathed in the side pocket, it reached x=$deepest" }
	}
}
