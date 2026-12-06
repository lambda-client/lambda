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

package com.lambda.gametest

import com.lambda.gametest.framework.ScenarioRunner
import com.lambda.gametest.framework.Selection
import com.lambda.gametest.framework.TestBed
import com.lambda.gametest.framework.expect
import com.lambda.gametest.framework.suite
import com.lambda.gametest.interaction.ManagerTests
import com.lambda.gametest.pathing.DistanceTests
import com.lambda.gametest.pathing.DoorTests
import com.lambda.gametest.pathing.GoalTests
import com.lambda.gametest.pathing.GroundMovementTests
import com.lambda.gametest.pathing.JumpTests
import com.lambda.gametest.pathing.PhysicsFidelityTests
import com.lambda.gametest.pathing.RenderShots
import com.lambda.gametest.pathing.SessionTests
import com.lambda.gametest.pathing.StreamingTests
import com.lambda.gametest.pathing.WaterTests
import com.lambda.threading.runSafe
import com.lambda.util.combat.DamageUtils.isFallDeadly
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.gui.screen.world.WorldCreator
import net.minecraft.sound.SoundCategory
import java.nio.file.Path

private val UtilityTests = suite("util") {
	scenario("fall-damage-prediction") {
		teleport(0.5, 130.0, 0.5, settle = 1)
		expect(client { runSafe { isFallDeadly() } } == true) { "a 30 block fall was not predicted deadly" }
		teleport(0.5, 104.0, 0.5, settle = 1)
		expect(client { runSafe { isFallDeadly() } } == false) { "a 4 block fall was predicted deadly" }
	}
}

@Suppress("UnstableApiUsage", "unused")
object LambdaGameTest : FabricClientGameTest {
	private val suites = listOf(
		UtilityTests, PhysicsFidelityTests, ManagerTests,
		GroundMovementTests, JumpTests, WaterTests, DoorTests, SessionTests, DistanceTests, StreamingTests, GoalTests,
	) + if (System.getProperty("lambda.gametest.filter")?.contains("shots/") == true) listOf(RenderShots) else emptyList()

	override fun runTest(context: ClientGameTestContext) {
		System.setProperty("lambda.pathing.dumpFailures", "true")
		context.runOnClient<RuntimeException> { it.options.getSoundVolumeOption(SoundCategory.MASTER).value = 0.0 }
		val runner = context.worldBuilder()
			.adjustSettings { it.gameMode = WorldCreator.Mode.CREATIVE }
			.create()
			.use { world ->
				world.clientWorld.waitForChunksDownload()
				ScenarioRunner(TestBed(context, world.server), Selection.fromSystemProperties()).also { it.run(suites) }
			}
		runner.report(System.getProperty("lambda.gametest.report")?.let(Path::of))
	}
}
