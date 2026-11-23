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

import com.lambda.config.blocks.PathingConfig
import com.lambda.gametest.framework.TestBed
import com.lambda.gametest.framework.expect
import com.lambda.gametest.framework.suite
import com.lambda.pathing.core.Stance
import net.minecraft.state.property.Properties
import net.minecraft.util.math.BlockPos

private fun usingDoors(close: Boolean = false) = settings { base ->
	object : PathingConfig by base {
		override val openDoors = true
		override val closeDoors = close
		override val hazards = base.hazards.copy(openDoors = true)
	}
}

private fun TestBed.buildDoor(z: Int) {
	arena.set(0, 100, z, "oak_door[facing=north,half=lower]")
	arena.set(0, 101, z, "oak_door[facing=north,half=upper]")
}

private fun TestBed.expectToggles(result: WalkResult, uses: IntRange, closes: IntRange, open: Map<BlockPos, Boolean>) {
	val tapes = result.publications.map { publication -> publication.plan.tape.asList().mapNotNull { it.use } }
	val used = tapes.maxOfOrNull { it.size } ?: 0
	val closed = tapes.maxOfOrNull { tape -> tape.count { !it.open } } ?: 0
	val states = client { client ->
		open.keys.associateWith { client.world?.getBlockState(it)?.getOrEmpty(Properties.OPEN)?.orElse(false) == true }
	}
	note("uses=$used closes=$closed open=${states.values}")
	expect(used in uses) { "the tape used blocks $used times, expected $uses" }
	expect(closed in closes) { "the tape closed blocks $closed times, expected $closes" }
	expect(states == open) { "the blocks ended as $states, expected $open" }
}

internal val DoorTests = suite("doors") {
	scenario("opens-door-and-gate-while-camera-looks-away") {
		arena.fill(-8, 100, 3, 8, 102, 3, "stone")
		buildDoor(z = 3)
		arena.fill(-8, 100, 5, 8, 100, 5, "oak_fence")
		arena.set(0, 100, 5, "oak_fence_gate[facing=north]")
		standOnDeck(pitch = 35f)
		val walk = startWalk(Stance(0, 100, 7), usingDoors())
		player { it.yaw = 90f }
		val result = walk.finish(within = 160)
		expectToggles(result, uses = 2..2, closes = 0..0, open = mapOf(BlockPos(0, 100, 3) to true, BlockPos(0, 100, 5) to true))
	}

	scenario("closes-door-behind") {
		arena.fill(-8, 100, 3, 8, 102, 3, "stone")
		buildDoor(z = 3)
		standOnDeck()
		val result = walk(Stance(0, 100, 8), within = 160, settings = usingDoors(close = true))
		expectToggles(result, uses = 2..2, closes = 1..1, open = mapOf(BlockPos(0, 100, 3) to false))
	}

	scenario("closes-trapdoors-to-bridge-a-pit") {
		arena.fill(-1, 100, -2, -1, 101, 10, "stone")
		arena.fill(1, 100, -2, 1, 101, 10, "stone")
		arena.fill(0, 99, 2, 0, 99, 6, "oak_trapdoor[half=top,open=true,facing=north]")
		standOnDeck()
		val result = walk(Stance(0, 100, 8), within = 180, settings = usingDoors())
		expectToggles(result, uses = 1..5, closes = 1..5, open = emptyMap())
	}

	scenario("door-gate-and-trapdoor-step-course") {
		arena.fill(0, 99, -2, 0, 99, 16, "stone")
		arena.fill(-1, 100, -2, -1, 103, 16, "stone")
		arena.fill(1, 100, -2, 1, 103, 16, "stone")
		buildDoor(z = 4)
		arena.set(0, 100, 5, "oak_fence_gate[facing=north]")
		arena.set(0, 100, 8, "oak_trapdoor[half=bottom,open=false,facing=north]")
		arena.fill(0, 100, 9, 0, 101, 9, "stone")
		arena.fill(0, 101, 10, 0, 101, 14, "stone")
		standOnDeck()
		val result = walk(Stance(0, 102, 13), within = 260, settings = usingDoors(close = true))
		expectToggles(
			result, uses = 6..12, closes = 3..6,
			open = mapOf(BlockPos(0, 100, 4) to false, BlockPos(0, 100, 5) to false, BlockPos(0, 100, 8) to false),
		)
	}
}
