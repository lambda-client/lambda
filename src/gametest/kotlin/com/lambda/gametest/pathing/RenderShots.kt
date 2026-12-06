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
import com.lambda.pathing.api.PathingService
import com.lambda.pathing.goal.BlockGoal
import com.lambda.pathing.goal.ColumnGoal
import com.lambda.pathing.goal.DirectionGoal
import com.lambda.pathing.goal.EntityGoal
import com.lambda.pathing.goal.NearGoal
import com.lambda.pathing.goal.YLevelGoal
import com.lambda.pathing.core.Stance
import com.lambda.pathing.session.PathingSession.State
import net.minecraft.client.option.Perspective
import net.minecraft.entity.passive.CowEntity
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d

internal val RenderShots = suite("shots") {
	scenario("tape") {
		arena.fill(-3, 99, 9, 3, 99, 40, "stone")
		arena.clear(-3, 99, 14, 3, 99, 16)
		arena.fill(-3, 100, 21, 0, 101, 21, "stone")
		arena.fill(0, 100, 28, 3, 101, 28, "stone")
		arena.fill(-1, 100, 34, 1, 100, 34, "stone")
		tick(SHOT_SETTLE_TICKS)
		command("/summon minecraft:cow 2.5 100 24.5 {NoAI:1b,Invulnerable:1b}")
		tick(SHOT_SETTLE_TICKS)
		standOnDeck(pitch = 32f)
		client { it.options.hudHidden = true }
		val walk = startWalk(Stance(0, 100, 38))
		walk.await(200, "execution starting") { state is State.Executing }
		for (shot in 1..SHOTS) {
			client { it.options.perspective = if (shot % 2 == 0) Perspective.THIRD_PERSON_BACK else Perspective.FIRST_PERSON }
			walk.run(if (shot == 1) FIRST_SHOT_TICKS else SHOT_SPACING_TICKS)
			player {
				it.yaw = 0f
				it.pitch = if (shot % 2 == 0) 50f else 40f
			}
			tick()
			context.takeScreenshot("pathing-$shot")
		}
		client {
			it.options.perspective = Perspective.FIRST_PERSON
			it.options.hudHidden = false
		}
		walk.finish(within = 400, recoveries = 0..100)
	}

	scenario("bends") {
		arena.fill(-3, 99, 9, 3, 99, 24, "stone")
		arena.fill(-3, 100, 11, 0, 101, 11, "stone")
		arena.fill(0, 100, 13, 3, 101, 13, "stone")
		arena.fill(-3, 100, 15, 0, 101, 15, "stone")
		arena.fill(0, 100, 17, 3, 101, 17, "stone")
		tick(SHOT_SETTLE_TICKS)
		stand(0.5, 100.0, 9.5, pitch = 60f)
		client { it.options.hudHidden = true }
		val walk = startWalk(Stance(0, 100, 20))
		walk.await(200, "execution starting") { state is State.Executing }
		for (shot in 1..BEND_SHOTS) {
			client { it.options.perspective = if (shot % 2 == 0) Perspective.THIRD_PERSON_BACK else Perspective.FIRST_PERSON }
			walk.run(if (shot == 1) 2 else BEND_SPACING_TICKS)
			player {
				it.yaw = 0f
				it.pitch = if (shot % 2 == 0) 75f else 55f
			}
			tick()
			context.takeScreenshot("bends-$shot")
		}
		client {
			it.options.perspective = Perspective.FIRST_PERSON
			it.options.hudHidden = false
		}
		walk.finish(within = 400, recoveries = 0..100)
	}

	scenario("close") {
		arena.fill(-3, 99, 9, 3, 99, 24, "stone")
		for (step in 1..CLOSE_STEPS) arena.fill(-1, 99 + step, 10 + step, 1, 99 + step, 24, "stone")
		tick(SHOT_SETTLE_TICKS)
		stand(0.5, 100.0, 9.5, pitch = 10f)
		client { it.options.hudHidden = true }
		val walk = startWalk(Stance(0, 100 + CLOSE_STEPS, 20))
		walk.await(200, "execution starting") { state is State.Executing }
		for (shot in 1..CLOSE_SHOTS) {
			walk.run(if (shot == 1) 1 else CLOSE_SPACING_TICKS)
			player {
				it.yaw = 0f
				it.pitch = if (shot % 2 == 0) 25f else 5f
			}
			tick()
			context.takeScreenshot("close-$shot")
		}
		client { it.options.hudHidden = false }
		walk.finish(within = 400, recoveries = 0..100)
	}

	scenario("goal") {
		arena.fill(-4, 99, 9, 4, 99, 26, "stone")
		tick(SHOT_SETTLE_TICKS)
		stand(0.5, 100.0, 9.5, pitch = 25f)
		client {
			it.options.hudHidden = true
			it.options.perspective = Perspective.THIRD_PERSON_BACK
		}
		val walk = startWalk(Stance(0, 100, 20))
		walk.await(200, "execution starting") { state is State.Executing }
		for (shot in 1..GOAL_SHOTS) {
			walk.run(if (shot == 1) 1 else GOAL_SPACING_TICKS)
			player {
				it.yaw = 0f
				it.pitch = 25f
			}
			tick()
			context.takeScreenshot("goal-$shot")
		}
		walk.finish(within = 400, recoveries = 0..100)
		player {
			it.yaw = 0f
			it.pitch = 40f
		}
		context.takeScreenshot("goal-arrived")
		client {
			it.options.perspective = Perspective.FIRST_PERSON
			it.options.hudHidden = false
		}
	}

	scenario("goals") {
		arena.fill(-6, 99, 4, 6, 99, 30, "stone")
		arena.fill(2, 100, 14, 2, 100, 14, "gold_block")
		arena.fill(-6, 100, 12, -3, 100, 20, "stone")
		arena.fill(4, 100, 19, 4, 100, 19, "stone")
		tick(SHOT_SETTLE_TICKS)
		command("/summon minecraft:cow -1.5 100 22.5 {NoAI:1b,Invulnerable:1b}")
		tick(SHOT_SETTLE_TICKS)
		client {
			it.options.hudHidden = true
			it.options.perspective = Perspective.THIRD_PERSON_BACK
		}
		val goals = listOf(
			"block" to { BlockGoal(BlockPos(2, 100, 14)) },
			"near" to { NearGoal(BlockPos(0, 100, 18), 2.5) },
			"y" to { YLevelGoal(101) },
			"xz" to { ColumnGoal(4, 19) },
			"direction" to { DirectionGoal(Vec3d(0.5, 100.0, 5.5), 0f, 14) },
			"entity" to { EntityGoal("the cow", { world.entities.firstOrNull { it is CowEntity } }) },
		)
		for ((name, goal) in goals) {
			stand(0.5, 100.0, 5.5, pitch = 30f)
			tick(2)
			client { PathingService.walk(goal()) }
			tick(GOALS_LEAD_TICKS)
			player {
				it.yaw = 0f
				it.pitch = 30f
			}
			tick()
			context.takeScreenshot("goal-$name")
			client { PathingService.cancel() }
			tick(4)
		}
		client {
			it.options.perspective = Perspective.FIRST_PERSON
			it.options.hudHidden = false
		}
	}

	scenario("swap") {
		arena.fill(-3, 99, 9, 3, 99, 40, "stone")
		tick(SHOT_SETTLE_TICKS)
		standOnDeck(pitch = 50f)
		client {
			it.options.hudHidden = true
			it.options.perspective = Perspective.THIRD_PERSON_BACK
		}
		val walk = startWalk(Stance(0, 100, 30))
		walk.await(200, "execution starting") { state is State.Executing }
		walk.run(SWAP_LEAD_TICKS)
		arena.fill(-3, 100, 16, 1, 101, 16, "stone")
		for (shot in 1..SWAP_SHOTS) {
			walk.run(1)
			player {
				it.yaw = 0f
				it.pitch = 50f
			}
			context.takeScreenshot("swap-%02d".format(shot))
		}
		client {
			it.options.perspective = Perspective.FIRST_PERSON
			it.options.hudHidden = false
		}
		walk.finish(within = 400, recoveries = 0..100)
	}
}

private const val SWAP_LEAD_TICKS = 6
private const val GOAL_SHOTS = 4
private const val GOALS_LEAD_TICKS = 14
private const val GOAL_SPACING_TICKS = 10
private const val SWAP_SHOTS = 14
private const val SHOT_SETTLE_TICKS = 10
private const val SHOTS = 6
private const val BEND_SHOTS = 6
private const val CLOSE_STEPS = 5
private const val CLOSE_SHOTS = 6
private const val CLOSE_SPACING_TICKS = 4
private const val BEND_SPACING_TICKS = 9
private const val FIRST_SHOT_TICKS = 6
private const val SHOT_SPACING_TICKS = 14
