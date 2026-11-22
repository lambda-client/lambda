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

import com.lambda.gametest.framework.suite
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance

internal val GroundMovementTests = suite("walk") {
	scenario("already-there") {
		standOnDeck()
		walk(Stance(0, 100, 0), within = 60)
	}

	scenario("straight") {
		standOnDeck()
		walk(Stance(0, 100, 5), within = 80)
	}

	scenario("diagonal") {
		standOnDeck()
		walk(Stance(5, 100, 5), within = 80)
	}

	scenario("step-up") {
		arena.fill(-2, 100, 2, 2, 100, 8, "stone")
		standOnDeck()
		walk(Stance(0, 101, 6), within = 80)
	}

	scenario("walk-off-ledge") {
		arena.fill(-8, 96, -8, 8, 96, 8, "stone")
		arena.clear(-8, 99, 3, 8, 99, 8)
		standOnDeck()
		walk(Stance(0, 97, 6), within = 80)
	}

	scenario("descending-drops") {
		arena.clear(-8, 99, 3, 8, 99, 12)
		arena.fill(-2, 96, 3, 2, 96, 3, "stone")
		arena.fill(-2, 93, 4, 2, 93, 4, "stone")
		arena.fill(-2, 90, 5, 2, 90, 5, "stone")
		arena.fill(-2, 87, 6, 2, 87, 12, "stone")
		standOnDeck()
		walk(Stance(0, 88, 10), within = 200, drift = EXECUTOR_DRIFT)
	}

	scenario("slabs-and-stairs") {
		arena.fill(-2, 100, 3, 2, 100, 4, "stone_slab[type=bottom]")
		arena.fill(-2, 100, 5, 2, 100, 6, "stone_stairs[facing=north,half=bottom]")
		arena.fill(-2, 100, 7, 2, 100, 8, "stone")
		arena.fill(-2, 101, 7, 2, 101, 8, "stone_slab[type=bottom]")
		standOnDeck()
		walk(Stance(0, 102, 8), within = 100)
	}

	scenario("ladder-climb") {
		arena.fill(-2, 100, 4, 2, 103, 8, "stone")
		arena.fill(0, 100, 3, 0, 103, 3, "ladder[facing=north]")
		standOnDeck()
		walk(Stance(0, 104, 6), within = 200).expectMovement(MovementId.CLIMB)
	}

	scenario("ladder-climb-through-open-trapdoor") {
		arena.fill(-2, 100, 4, 2, 103, 8, "stone")
		arena.fill(0, 100, 3, 0, 102, 3, "ladder[facing=north]")
		arena.set(0, 103, 3, "oak_trapdoor[facing=north,half=bottom,open=true]")
		standOnDeck()
		walk(Stance(0, 104, 6), within = 200).expectMovement(MovementId.CLIMB)
	}

	scenario("slime-floor") {
		arena.fill(-2, 99, 3, 2, 99, 8, "slime_block")
		arena.fill(-2, 100, 6, 2, 100, 8, "white_carpet")
		standOnDeck()
		walk(Stance(0, 100, 7), within = 140)
	}

	scenario("slime-bounce") {
		arena.fill(-6, 99, -2, 0, 99, 2, "stone")
		arena.clear(1, 99, -3, 7, 105, 3)
		arena.fill(1, 93, -3, 7, 93, 3, "slime_block")
		arena.fill(8, 96, -2, 11, 96, 2, "stone")
		standOnDeck(yaw = -90f)
		walk(Stance(9, 97, 0), within = 160).expectMovement(MovementId.BOUNCE)
	}
}

internal val JumpTests = suite("jump") {
	scenario("flat-gap-2") {
		arena.clear(-8, 99, 3, 8, 99, 4)
		standOnDeck()
		walk(Stance(0, 100, 7), within = 80).expectJumpEdge(rise = 0).expectJumps(atLeast = 1)
	}

	scenario("flat-gap-3") {
		arena.clear(-8, 99, 3, 8, 99, 5)
		standOnDeck()
		walk(Stance(0, 100, 8), within = 80).expectJumpEdge(rise = 0).expectJumps(atLeast = 1)
	}

	scenario("rising-gap") {
		arena.clear(-8, 99, 3, 8, 99, 3)
		arena.fill(-8, 100, 4, 8, 100, 8, "stone")
		standOnDeck()
		walk(Stance(0, 101, 6), within = 80).expectJumpEdge(rise = 1).expectJumps(atLeast = 1)
	}

	scenario("descending-gap-1") {
		arena.clear(-8, 99, 3, 8, 99, 8)
		arena.fill(-8, 98, 4, 8, 98, 8, "stone")
		standOnDeck()
		walk(Stance(0, 99, 6), within = 80).expectJumpEdge(rise = -1)
	}

	scenario("descending-gap-2") {
		arena.clear(-8, 99, 3, 8, 99, 8)
		arena.fill(-8, 98, 5, 8, 98, 8, "stone")
		standOnDeck()
		walk(Stance(0, 99, 7), within = 80).expectJumpEdge(rise = -1).expectJumps(atLeast = 1)
	}

	scenario("off-axis-gap") {
		arena.clear(-8, 99, 3, 8, 99, 6)
		arena.set(1, 99, 5, "stone")
		arena.fill(-2, 99, 6, 2, 99, 10, "stone")
		standOnDeck()
		walk(Stance(0, 100, 8), within = 80).expectJumps(atLeast = 1)
	}

	scenario("diagonal-gap") {
		arena.clear(1, 99, 1, 1, 99, 2)
		arena.clear(2, 99, 1, 2, 99, 1)
		standOnDeck()
		walk(Stance(3, 100, 3), within = 80).expectJumps(atLeast = 1)
	}

	scenario("two-gaps-in-a-row") {
		arena.fill(-2, 99, 9, 2, 99, 14, "stone")
		arena.clear(-8, 99, 3, 8, 99, 4)
		arena.clear(-8, 99, 9, 8, 99, 10)
		standOnDeck()
		walk(Stance(0, 100, 13), within = 110).expectJumps(atLeast = 2)
	}

	scenario("staircase-over-a-peak") {
		arena.clear(-8, 99, 3, 8, 99, 8)
		arena.fill(-2, 100, 3, 2, 100, 4, "stone")
		arena.fill(-2, 101, 5, 2, 101, 6, "stone")
		arena.fill(-2, 102, 7, 2, 102, 8, "stone")
		arena.fill(-2, 102, 11, 2, 102, 14, "stone")
		arena.fill(-2, 101, 15, 2, 101, 16, "stone")
		arena.fill(-2, 99, 17, 2, 99, 24, "stone")
		standOnDeck()
		walk(Stance(0, 100, 22), within = 160).expectJumps(atLeast = 1)
	}

	scenario("short-horizon-step-up") {
		arena.fill(-2, 99, 9, 2, 99, 22, "stone")
		arena.fill(-2, 100, 10, 2, 100, 14, "stone")
		standOnDeck()
		walk(Stance(0, 100, 20), within = 140, settings = horizon(frames = 40), drift = EXECUTOR_DRIFT)
			.expectJumps(atLeast = 1).expectMovingSplices()
	}

	scenario("short-horizon-ascent-then-gap") {
		arena.fill(-8, 100, 3, 8, 100, 5, "stone")
		arena.fill(-8, 101, 6, 8, 101, 8, "stone")
		arena.fill(-8, 102, 9, 8, 102, 12, "stone")
		arena.fill(-8, 101, 16, 8, 101, 24, "stone")
		standOnDeck()
		walk(Stance(0, 102, 20), within = 140, settings = horizon(frames = 53), drift = EXECUTOR_DRIFT)
			.expectJumps(atLeast = 1).expectMovingSplices()
	}

	scenario("short-horizon-descending-gaps") {
		arena.clear(-8, 99, 3, 8, 99, 20)
		arena.fill(-2, 98, 5, 2, 98, 7, "stone")
		arena.fill(-2, 97, 10, 2, 97, 12, "stone")
		arena.fill(-2, 96, 15, 2, 96, 20, "stone")
		standOnDeck()
		walk(Stance(0, 97, 17), within = 120, settings = horizon(frames = 40), drift = EXECUTOR_DRIFT)
			.expectJumps(atLeast = 3).expectMovingSplices()
	}
}
