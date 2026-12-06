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

package com.lambda.pathing.api

import com.lambda.config.automation.AutomationConfig
import com.lambda.config.blocks.PathingRenderConfig
import com.lambda.context.Automated
import com.lambda.context.SafeContext
import com.lambda.pathing.core.Stance
import com.lambda.pathing.debug.PlanningDiagnostics
import com.lambda.pathing.find.AccessStances
import com.lambda.pathing.find.AccessStances.liveView
import com.lambda.pathing.find.BlockFinder
import com.lambda.pathing.goal.BlockGoal
import com.lambda.pathing.goal.EntityGoal
import com.lambda.pathing.goal.Goal
import com.lambda.pathing.goal.GoalWalker
import com.lambda.pathing.session.PathingManager
import com.lambda.pathing.session.PathingRequest
import com.lambda.pathing.session.PathingSession.State
import com.lambda.pathing.session.Telemetry
import com.lambda.pathing.world.streaming.PathingWorld
import net.minecraft.block.pattern.CachedBlockPosition
import net.minecraft.entity.Entity
import net.minecraft.util.math.BlockPos
import java.util.function.Predicate

object PathingService {

	fun route(automated: Automated, waypoints: List<Stance>): PathingRequest? {
		BlockFinder.cancel()
		GoalWalker.cancel()
		return PathingManager.route(automated, waypoints)
	}

	fun SafeContext.walkTo(block: BlockPos): Stance? {
		val stance = AccessStances.clicked(liveView(block), block, player.pos) ?: return null
		BlockFinder.cancel()
		GoalWalker.cancel()
		PathingManager.route(AutomationConfig.DEFAULT, listOf(stance), display = BlockGoal(block))
		return stance
	}

	fun walk(goal: Goal) {
		BlockFinder.cancel()
		GoalWalker.walk(goal)
	}

	fun rehearse(automated: Automated, waypoints: List<Stance>): PathingRequest? {
		BlockFinder.cancel()
		GoalWalker.cancel()
		return PathingManager.rehearse(automated, waypoints)
	}

	fun find(description: String, predicate: Predicate<CachedBlockPosition>, follow: Boolean = false) {
		GoalWalker.cancel()
		BlockFinder.find(description, predicate, follow)
	}

	fun follow(description: String, select: SafeContext.() -> Entity?) {
		BlockFinder.cancel()
		GoalWalker.walk(EntityGoal(description, select))
	}

	val findStatus: String get() = GoalWalker.status() ?: BlockFinder.status()

	val displayGoal: Goal? get() = PathingManager.displayGoal

	val requestedGoal: Stance? get() = PathingManager.requestedGoal

	fun cancel() {
		GoalWalker.cancel()
		BlockFinder.cancel()
		PathingManager.cancel()
	}

	fun clear() {
		GoalWalker.cancel()
		BlockFinder.cancel()
		PathingManager.clear()
	}

	val status: State get() = PathingManager.status

	val telemetry: Telemetry get() = PathingManager.telemetry

	val diagnostics: PlanningDiagnostics? get() = PathingManager.diagnostics

	var hudWatching: Boolean
		get() = PathingManager.hudWatching
		set(value) {
			PathingManager.hudWatching = value
		}

	val isRouting: Boolean get() = PathingManager.isRouting

	val renderConfig: PathingRenderConfig get() = PathingManager.renderConfig

	val world: PathingWorld? get() = PathingManager.world
}
