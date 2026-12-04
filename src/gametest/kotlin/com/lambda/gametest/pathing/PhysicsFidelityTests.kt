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
import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState

private val SOUTH = Rotation(0.0, 0.0)

private fun forward(sprint: Boolean = false, jump: Boolean = false, rotation: Rotation? = null) =
	MovementSimulationInput(forward = 1.0, sprint = sprint, jump = jump, rotation = rotation)

private fun TestBed.replayFromDeck(
	tape: List<MovementSimulationInput>,
	x: Double = 0.0,
	z: Double = 0.0,
	yaw: Float = 0f,
): List<MovementSimulationState> {
	teleport(x, 100.0, z, yaw)
	return replayAgainstVanilla(tape)
}

private const val MOB_SETTLE_TICKS = 10

private fun TestBed.buildPool() {
	arena.fill(-3, 96, 2, 3, 99, 9, "stone")
	arena.fill(-2, 97, 3, 2, 99, 8, "water")
}

internal val PhysicsFidelityTests = suite("physics") {
	scenario("walk-jump") {
		replayFromDeck(List(4) { forward() } + forward(jump = true) + List(6) { forward() })
	}

	scenario("walk-through-a-standing-mob") {
		command("/summon minecraft:cow 0.5 100 3.5 {NoAI:1b,Invulnerable:1b}")
		tick(MOB_SETTLE_TICKS)
		replayFromDeck(List(40) { forward(rotation = SOUTH) })
	}

	scenario("sprint-past-the-side-of-a-standing-mob") {
		command("/summon minecraft:cow 0.7 100 3.5 {NoAI:1b,Invulnerable:1b}")
		tick(MOB_SETTLE_TICKS)
		replayFromDeck(List(30) { forward(sprint = true, rotation = SOUTH) })
	}

	scenario("slab-auto-step") {
		arena.set(0, 100, 2, "stone_slab[type=bottom]")
		replayFromDeck(List(12) { forward() })
	}

	scenario("sprint-coast") {
		replayFromDeck(List(7) { forward(sprint = true) } + List(7) { MovementSimulationInput() })
	}

	scenario("slime-stride") {
		arena.fill(-2, 99, 3, 2, 99, 8, "slime_block")
		replayFromDeck(List(14) { forward(sprint = true, rotation = SOUTH) })
	}

	scenario("slime-under-carpet-stride") {
		arena.fill(-2, 99, 3, 2, 99, 8, "slime_block")
		arena.fill(-2, 100, 6, 2, 100, 8, "white_carpet")
		replayFromDeck(List(22) { forward(sprint = true, rotation = SOUTH) })
	}

	scenario("steered-turn") {
		replayFromDeck(listOf(0.0, 45.0, 90.0).flatMap { yaw -> List(4) { forward(rotation = Rotation(yaw, 0.0)) } })
	}

	scenario("sprint-toggled-while-turning") {
		replayFromDeck(buildList {
			repeat(5) { add(forward(rotation = SOUTH)) }
			add(forward(sprint = true, rotation = Rotation(30.0, 0.0)))
			repeat(5) { add(forward(sprint = true, rotation = Rotation(60.0, 0.0))) }
			repeat(4) { add(forward(rotation = Rotation(90.0, 0.0))) }
		})
	}

	scenario("full-block-wall") {
		arena.set(0, 100, 2, "stone")
		replayFromDeck(List(12) { forward() })
	}

	scenario("sprint-glancing-edge") {
		arena.fill(-1, 100, -2, -1, 101, 5, "stone")
		replayFromDeck(List(6) { forward(sprint = true, rotation = Rotation(0.7, 0.0)) }, x = 0.3001, z = 0.5, yaw = 0.7f)
	}

	scenario("sprint-jump-off-axis") {
		val facing = Rotation(37.0, 0.0)
		replayFromDeck(
			List(4) { forward(sprint = true, rotation = facing) } + forward(sprint = true, jump = true, rotation = facing) +
				List(10) { forward(sprint = true, rotation = facing) },
			yaw = 37f,
		)
	}

	scenario("ladder-through-open-trapdoor") {
		arena.fill(0, 100, 2, 0, 103, 2, "stone")
		arena.fill(0, 100, 1, 0, 102, 1, "ladder[facing=north]")
		arena.set(0, 103, 1, "oak_trapdoor[facing=north,half=bottom,open=true]")
		val states = replayFromDeck(List(45) { forward(rotation = SOUTH) }, x = 0.5, z = 0.5)
		expect(states.last().onGround && states.last().position.y >= 104.0) { "the body never climbed out through the trapdoor" }
	}

	scenario("water-walk-in") {
		buildPool()
		val states = replayFromDeck(List(30) { forward(rotation = SOUTH) })
		expect(states.any { it.touchingWater }) { "the body never reached the water" }
	}

	scenario("water-swim-across") {
		buildPool()
		val states = replayFromDeck(List(90) { forward(jump = true, rotation = SOUTH) })
		expect(states.any { it.onGround && it.position.y >= 100.0 && it.position.z > 8.7 }) { "the body never climbed out onto the far bank" }
	}

	scenario("water-sneak-sink") {
		buildPool()
		replayFromDeck(List(15) { forward(rotation = SOUTH) } + List(15) { MovementSimulationInput(sneak = true, rotation = SOUTH) })
	}

	scenario("water-sprint-dive") {
		buildPool()
		val states = replayFromDeck(List(15) { forward(rotation = SOUTH) } + List(30) { forward(sprint = true, rotation = Rotation(0.0, 30.0)) })
		expect(states.any { it.swimming }) { "the body never started swimming" }
	}

	scenario("water-current-drift") {
		buildPool()
		command("/tick freeze")
		try {
			for ((row, level) in (-3..2).zip(1..6)) arena.fill(-2, 100, row, 2, 100, row, "water[level=$level]")
			val states = replayFromDeck(List(30) { MovementSimulationInput(rotation = SOUTH) })
			val carried = states.first().position.distanceTo(states.last().position)
			expect(carried > 0.1) { "the current carried the body only $carried blocks" }
		} finally {
			command("/tick unfreeze")
		}
	}
}
