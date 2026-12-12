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

import com.lambda.config.automation.AutomationConfig
import com.lambda.config.blocks.RotationConfig
import com.lambda.gametest.framework.TestBed
import com.lambda.gametest.framework.expect
import com.lambda.gametest.framework.fail
import com.lambda.gametest.framework.suite
import com.lambda.interaction.manager.managers.rotating.MouseLook
import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.api.PathingService
import com.lambda.pathing.core.Stance
import com.lambda.pathing.search.plan.TrajectoryPlan
import com.lambda.pathing.session.PathingSession.State
import net.minecraft.util.math.Vec3d
import kotlin.math.hypot

private val HUMAN_HAND = object : RotationConfig by AutomationConfig.DEFAULT.rotationConfig {
	override val turnSpeed = 20.0
	override val turnAcceleration = 6.0
	override val turnNoise = 3.0
}

private const val NOISE_SIGMAS = 5
private const val COUNT_SLACK = 1.5
private const val COW = "minecraft:cow 0.5 100 4.5 {NoAI:1b,Invulnerable:1b}"
private const val MOB_SETTLE_TICKS = 10
private const val FAR_COW = "minecraft:cow 0.5 100 25.5 {NoAI:1b,Invulnerable:1b}"
private const val ARENA_SYNC_TICKS = 10
private const val REFINE_TICKS = 40

private fun TestBed.startRehearsal(goal: Stance): Walk {
	val stale = PathingService.telemetry.published
	val request = client {
		PathingService.clear()
		PathingService.rehearse(AutomationConfig.DEFAULT, listOf(goal)) ?: fail("the rehearsal was not accepted")
	}
	return Walk(this, goal, AutomationConfig.DEFAULT.pathingConfig, request, stale)
}

private fun TestBed.expectHumanTurns(plan: TrajectoryPlan) {
	val look = client { MouseLook(MouseLook.factor(it.options.mouseSensitivity.value)) }
	val rotations = listOf(plan.initialState.rotation) + plan.frames.map { it.state.rotation }
	val steps = rotations.zipWithNext { a, b -> Rotation(Rotation.wrap(b.yaw - a.yaw), b.pitch - a.pitch) }
	val slack = look.degreesPerCount * COUNT_SLACK
	val fastest = steps.maxOf { hypot(it.yaw, it.pitch) }
	val jerk = steps.zipWithNext { a, b -> hypot(b.yaw - a.yaw, b.pitch - a.pitch) }.maxOrNull() ?: 0.0
	val offLattice = rotations.zipWithNext().count { (a, b) ->
		look.turn(a, look.countsX(Rotation.wrap(b.yaw - a.yaw)), look.countsY(b.pitch - a.pitch)) != b
	}
	note("fastest=%.2f jerk=%.2f offLattice=%d".format(fastest, jerk, offLattice))
	expect(offLattice == 0) { "$offLattice turns were not whole mouse counts" }
	expect(fastest <= HUMAN_HAND.turnSpeed + NOISE_SIGMAS * HUMAN_HAND.turnNoise + slack) { "turned %.2f degrees in one tick".format(fastest) }
	expect(jerk <= HUMAN_HAND.turnAcceleration + slack) { "changed turn speed by %.2f degrees in one tick".format(jerk) }
}

internal val SessionTests = suite("session") {
	scenario("start-while-drifting") {
		standOnDeck()
		player { it.velocity = Vec3d(0.18, 0.0, 0.12) }
		walk(Stance(0, 100, 6), within = 100)
	}

	scenario("start-while-flying") {
		teleport(0.5, 104.0, 0.5)
		player {
			it.abilities.flying = true
			it.sendAbilitiesUpdate()
		}
		tick(10)
		expect(player { it.abilities.flying && !it.isOnGround }) { "the player is not hovering" }
		walk(Stance(0, 100, 5), within = 200)
	}

	scenario("turns-like-a-human-hand") {
		standOnDeck()
		val result = walk(Stance(-5, 100, 2), within = 160, settings = settings(rotation = HUMAN_HAND))
		expectHumanTurns(result.publications.last().plan)
	}

	scenario("replans-when-a-wall-appears") {
		standOnDeck()
		val walk = startWalk(Stance(0, 100, 7))
		walk.await(200, "execution starting") { state is State.Executing }
		arena.fill(-8, 100, 4, 8, 101, 4, "stone")
		walk.await(40, "the wall invalidating the tape") { telemetry.recoveries + telemetry.absorbed >= 1 }
		expect(walk.telemetry.recoveries + walk.telemetry.absorbed == 1) { "reacted ${walk.telemetry.recoveries + walk.telemetry.absorbed} times to one change" }
		arena.clear(-8, 100, 4, 8, 101, 4)
		walk.finish(within = 300, recoveries = ANY_RECOVERIES)
	}

	scenario("stops-everything-when-the-player-dies") {
		standOnDeck()
		val walk = startWalk(Stance(0, 100, 7))
		walk.await(200, "execution starting") { state is State.Executing }
		command("/gamerule immediate_respawn true")
		command("/kill @a")
		walk.await(40, "the death stopping the walk") { state is State.Failed }
		val reason = (walk.state as State.Failed).reason
		expect(reason.startsWith("the player died")) { "stopped for $reason" }
		tick(40)
		command("/gamerule immediate_respawn false")
		expect(walk.state is State.Failed) { "pathing resumed after the death: ${walk.state}" }
		expect(player { it.isAlive }) { "the player did not respawn" }
	}

	scenario("rehearses-then-walks-the-plan") {
		arena.fill(-2, 99, 9, 2, 99, 14, "stone")
		arena.clear(-8, 99, 3, 8, 99, 4)
		arena.clear(-8, 99, 9, 8, 99, 10)
		standOnDeck()
		val goal = Stance(0, 100, 13)
		val walk = startRehearsal(goal)
		walk.await(200, "a rehearsed spine") { (state as? State.Rehearsing)?.bestFrames != null }
		val spine = (walk.state as State.Rehearsing).bestFrames
		walk.run(REFINE_TICKS)
		client { PathingService.route(AutomationConfig.DEFAULT, listOf(goal)) }
		val result = walk.finish(within = 200)
		note("spine=$spine walked=${result.publications.last().plan.tape.frameCount}")
		expect(result.publications.last().plan.tape.frameCount <= checkNotNull(spine)) { "the walked plan is longer than the spine of $spine frames" }
	}

	scenario("walks-through-a-mob-filling-a-corridor") {
		arena.fill(-2, 99, 9, 2, 99, 34, "stone")
		arena.fill(-2, 100, 24, -1, 101, 27, "stone")
		arena.fill(1, 100, 24, 2, 101, 27, "stone")
		tick(ARENA_SYNC_TICKS)
		command("/summon $FAR_COW")
		standOnDeck()
		val result = walk(Stance(0, 100, 31), within = 500)
		expect(result.telemetry.pushes == 0) { "the push of a standing mob was not predicted: ${result.telemetry.pushes} surprises" }
	}

	scenario("walks-around-a-mob") {
		command("/summon $COW")
		tick(MOB_SETTLE_TICKS)
		standOnDeck()
		walk(Stance(0, 100, 8), within = 140)
	}

	scenario("passes-a-mob-blocking-the-only-gap") {
		arena.fill(-8, 100, 2, -1, 101, 6, "stone")
		arena.fill(1, 100, 2, 8, 101, 6, "stone")
		command("/summon $COW")
		tick(MOB_SETTLE_TICKS)
		standOnDeck()
		val result = walk(Stance(0, 100, 8), within = 300)
		expect(result.telemetry.pushes == 0) { "the push of a standing mob was not predicted: ${result.telemetry.pushes} surprises" }
	}
}
