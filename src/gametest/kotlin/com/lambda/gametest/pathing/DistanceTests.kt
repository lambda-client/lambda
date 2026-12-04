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

@file:Suppress("UnstableApiUsage")

package com.lambda.gametest.pathing

import com.lambda.gametest.framework.TestBed
import com.lambda.gametest.framework.expect
import com.lambda.gametest.framework.suite
import com.lambda.pathing.core.Stance
import net.minecraft.block.Blocks
import net.minecraft.util.math.BlockPos
import pathing.BedrockFieldLayout

private const val STREAMING_VIEW_DISTANCE = 2
private const val VIEW_DISTANCE_TICKS = 40
private const val TERRAIN_SYNC_TICKS = 10
private const val GAP_FROM_Z = 84
private const val GAP_TO_Z = 95

private fun TestBed.buildRunway(toZ: Int) = arena.remote(-2, 99, -8, 2, 99, toZ, Blocks.STONE.defaultState)

private fun TestBed.crossBedrockField(length: Int, within: Int) {
	val cells = BedrockFieldLayout.solidCells(length = length, halfWidth = BedrockFieldLayout.HALF_WIDTH, seed = BedrockFieldLayout.SEED)
	arena.cells(cells.map { BlockPos(it.x, it.y, it.z) }, Blocks.BEDROCK.defaultState)
	tick(TERRAIN_SYNC_TICKS)
	stand(1.5, BedrockFieldLayout.SURFACE_Y.toDouble(), 0.5, yaw = -90f)
	walk(Stance(length - 2, BedrockFieldLayout.SURFACE_Y, 0), within, drift = EXECUTOR_DRIFT)
}

internal val DistanceTests = suite("distance") {
	scenario("long-haul-while-camera-looks-away", slow = true) {
		arena.fill(-2, 99, -8, 2, 99, 70, "stone")
		standOnDeck()
		val walk = startWalk(Stance(0, 100, 64))
		player { it.yaw = 90f }
		walk.finish(within = 340, drift = EXECUTOR_DRIFT)
	}

	scenario("bedrock-field") {
		crossBedrockField(length = 40, within = 320)
	}
}

internal val StreamingTests = suite("streaming") {
	var viewDistance = 0

	setUp {
		viewDistance = client { it.options.viewDistance.value }
		client { it.options.viewDistance.value = STREAMING_VIEW_DISTANCE }
		tick(VIEW_DISTANCE_TICKS)
	}

	tearDown {
		client { it.options.viewDistance.value = viewDistance }
		tick(VIEW_DISTANCE_TICKS)
	}

	scenario("goal-beyond-view-distance", slow = true) {
		buildRunway(toZ = 86)
		tick(TERRAIN_SYNC_TICKS)
		standOnDeck()
		walk(Stance(0, 100, 80), within = 560, drift = EXECUTOR_DRIFT)
	}

	scenario("bedrock-field-beyond-view-distance", slow = true) {
		crossBedrockField(length = 80, within = 640)
	}

	scenario("holds-at-a-gap-until-it-is-bridged", slow = true) {
		arena.remote(-2, 99, -8, 2, 99, GAP_FROM_Z - 1, Blocks.STONE.defaultState)
		arena.remote(-2, 99, GAP_TO_Z + 1, 2, 99, 116, Blocks.STONE.defaultState)
		tick(TERRAIN_SYNC_TICKS)
		command("/gamemode survival ${TestBed.PLAYER}")
		standOnDeck()
		val walk = startWalk(Stance(0, 100, 110))
		walk.await(500, "a hold at the end of the planned path") { telemetry.holds >= 1 }
		arena.remote(-2, 99, GAP_FROM_Z, 2, 99, GAP_TO_Z, Blocks.STONE.defaultState)
		val result = walk.finish(within = 700, drift = EXECUTOR_DRIFT, recoveries = ANY_RECOVERIES)
		expect(result.telemetry.holds >= 1) { "the walk never held at a tape end" }
	}

	scenario("replans-after-teleporting-away", slow = true) {
		val goal = Stance(0, 100, 5)
		buildRunway(toZ = 104)
		tick(TERRAIN_SYNC_TICKS)
		standOnDeck()
		walk(goal, within = 120)
		teleport(0.5, 100.0, 96.5, yaw = 180f, settle = VIEW_DISTANCE_TICKS)
		startWalk(goal, fresh = false).finish(within = 700, drift = EXECUTOR_DRIFT)
	}
}
