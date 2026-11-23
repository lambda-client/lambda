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

package com.lambda.gametest.interaction

import com.lambda.config.automation.AutomationConfig
import com.lambda.config.blocks.BreakConfig
import com.lambda.config.blocks.InteractConfig
import com.lambda.context.Automated
import com.lambda.gametest.framework.TestBed
import com.lambda.gametest.framework.expect
import com.lambda.gametest.framework.suite
import com.lambda.interaction.construction.simulation.context.BuildContext
import com.lambda.interaction.construction.simulation.sim
import com.lambda.interaction.construction.verify.TargetState
import com.lambda.interaction.managers.breaking.BreakRequest.Companion.breakRequest
import com.lambda.interaction.managers.interacting.InteractRequest.Companion.interactRequest
import com.lambda.threading.runSafeAutomated
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.block.DoorBlock
import net.minecraft.block.ObserverBlock
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import java.util.concurrent.ConcurrentLinkedQueue

private object VanillaLikeBuild : Automated by AutomationConfig.DEFAULT {
	override val breakConfig: BreakConfig = object : BreakConfig by AutomationConfig.DEFAULT.breakConfig {
		override val breakMode = BreakConfig.BreakMode.Vanilla
		override val breakThreshold = 1.0F
		override val fudgeFactor = 0
		override val doubleBreak = false
		override val rebreak = false
		override val breakDelay = 0
		override val rotate = true
		override val efficientOnly = false
		override val suitableToolsOnly = false
	}

	override val interactConfig: InteractConfig = object : InteractConfig by AutomationConfig.DEFAULT.interactConfig {
		override val rotate = true
		override val airPlace = InteractConfig.AirPlaceMode.None
	}
}

private object EarlyStopBuild : Automated by VanillaLikeBuild {
	override val breakConfig: BreakConfig = object : BreakConfig by VanillaLikeBuild.breakConfig {
		override val breakThreshold = 0.4F
	}
}

private val TARGET = BlockPos(0, 100, 2)
private const val ACK_TICKS = 3
private const val SETTLE_TICKS = 20

private fun TestBed.stateAt(pos: BlockPos = TARGET): BlockState = client { it.world!!.getBlockState(pos) }

private fun TestBed.standFacingTarget() {
	command("/gamemode survival ${TestBed.PLAYER}")
	stand(0.5, 100.0, 0.5, pitch = 30f)
}

private fun TestBed.submitUntil(limit: Int, pos: BlockPos = TARGET, done: (BlockState) -> Boolean, submit: () -> Unit): Int {
	var ticks = 0
	while (ticks < limit && !done(stateAt(pos))) {
		client { submit() }
		tick()
		ticks++
	}
	expect(done(stateAt(pos))) { "not done after $limit ticks, the block is ${stateAt(pos)}" }
	return ticks
}

private fun TestBed.expectLasting(limit: Int, done: (BlockState) -> Boolean, submit: () -> Unit) {
	val ticks = submitUntil(limit, done = done, submit = submit)
	tick(SETTLE_TICKS)
	expect(done(stateAt())) { "done after $ticks ticks, then rolled back to ${stateAt()}" }
	note("done after $ticks ticks")
}

private fun TestBed.openDoor(halves: List<BlockPos>) {
	arena.set(0, 100, 2, "oak_door[half=lower,facing=north,open=false]")
	arena.set(0, 101, 2, "oak_door[half=upper,facing=north,open=false]")
	standFacingTarget()
	val pending = ConcurrentLinkedQueue<BuildContext>()
	expectLasting(60, { it.isOf(Blocks.OAK_DOOR) && it.get(DoorBlock.OPEN) }) {
		VanillaLikeBuild.runSafeAutomated {
			halves.associateWith { TargetState.State(world.getBlockState(it).with(DoorBlock.OPEN, true)) }.sim().interactRequest(pending)?.submit()
		}
	}
}

internal val ManagerTests = suite("manager") {
	tearDown {
		command("/clear ${TestBed.PLAYER}")
	}

	scenario("break") {
		arena.set(0, 100, 2, "dirt")
		standFacingTarget()
		val pending = ConcurrentLinkedQueue<BuildContext>()
		expectLasting(100, { it.isAir }) {
			VanillaLikeBuild.runSafeAutomated { mapOf(TARGET to TargetState.Empty).sim().breakRequest(pending)?.submit() }
		}
	}

	scenario("break-stopped-early-is-rolled-back-then-finished-by-the-server") {
		arena.set(0, 100, 2, "dirt")
		standFacingTarget()
		val pending = ConcurrentLinkedQueue<BuildContext>()
		val predicted = submitUntil(60, done = { it.isAir }) {
			EarlyStopBuild.runSafeAutomated { mapOf(TARGET to TargetState.Empty).sim().breakRequest(pending)?.submit() }
		}
		val states = List(40) {
			tick()
			stateAt()
		}
		val restored = states.indexOfFirst { !it.isAir }
		val rebroken = states.withIndex().indexOfFirst { (index, state) -> index > restored && state.isAir }
		expect(restored in 0..ACK_TICKS) { "the rejected stop was not rolled back at the ack (restored at $restored)" }
		expect(rebroken >= 0 && states.last().isAir) { "the server never finished the rejected break" }
		note("predicted after $predicted ticks, rolled back after ${restored + 1}, broken by the server after ${rebroken + 1}")
	}

	scenario("place") {
		command("/give ${TestBed.PLAYER} minecraft:stone 8")
		standFacingTarget()
		val pending = ConcurrentLinkedQueue<BuildContext>()
		expectLasting(60, { it.isOf(Blocks.STONE) }) {
			VanillaLikeBuild.runSafeAutomated {
				mapOf(TARGET to TargetState.State(Blocks.STONE.defaultState)).sim().interactRequest(pending)?.submit()
			}
		}
	}

	scenario("place-predicts-the-facing-the-server-chooses") {
		val pos = BlockPos(2, 100, 0)
		val expected = Blocks.OBSERVER.defaultState.with(ObserverBlock.FACING, Direction.EAST)
		command("/clear ${TestBed.PLAYER}")
		command("/give ${TestBed.PLAYER} minecraft:observer 4")
		standFacingTarget()
		val pending = ConcurrentLinkedQueue<BuildContext>()
		submitUntil(60, pos, done = { !it.isAir }) {
			VanillaLikeBuild.runSafeAutomated { mapOf(pos to TargetState.State(expected)).sim().interactRequest(pending)?.submit() }
		}
		val predicted = stateAt(pos)
		tick(SETTLE_TICKS)
		val settled = stateAt(pos)
		expect(settled == expected) { "settled as $settled instead of $expected" }
		expect(predicted == settled) { "predicted $predicted, the server placed $settled" }
	}

	scenario("door") {
		openDoor(listOf(TARGET))
	}

	scenario("door-requested-by-both-halves") {
		openDoor(listOf(TARGET, TARGET.up()))
	}
}
