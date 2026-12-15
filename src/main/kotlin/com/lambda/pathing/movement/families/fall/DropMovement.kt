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

package com.lambda.pathing.movement.families.fall

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.movement.CompletionContext
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.DecisionPrice
import com.lambda.pathing.movement.MotionTemplate
import com.lambda.pathing.movement.Movement
import com.lambda.pathing.movement.MovementContext
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.StanceRules
import com.lambda.pathing.movement.TemplateSpec
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.movement.launch.LaunchMode
import com.lambda.pathing.movement.launch.LaunchSolution
import com.lambda.pathing.movement.launch.LaunchSolver
import com.lambda.pathing.movement.launch.landingRisk
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.Medium
import kotlin.math.abs
import kotlin.math.hypot

object DropMovement : Movement {
	override val id = MovementId.DROP

	override fun templates(context: MovementContext): List<TemplateSpec> = buildList {
		val options = context.options
		for ((dx, dz) in StanceRules.CARDINALS) {
			for (depth in 2..options.maxWalkOffDepth) spec(dx, dz, depth, context)?.let(::add)
			for (span in 2..options.maxDropSpan) {
				for (depth in 1..options.maxWalkOffDepth) if (reachable(span * dx, span * dz, depth)) spec(span * dx, span * dz, depth, context)?.let(::add)
			}
		}
		if (!options.allowDiagonal) return@buildList
		for (dx in -options.maxDropSpan..options.maxDropSpan) for (dz in -options.maxDropSpan..options.maxDropSpan) {
			if (dx == 0 || dz == 0 || abs(dx) != abs(dz) && !options.allowOffAxisJumps) continue
			for (depth in 1..options.maxWalkOffDepth) if (reachable(dx, dz, depth)) spec(dx, dz, depth, context)?.let(::add)
		}
	}

	private fun reachable(dx: Int, dz: Int, depth: Int): Boolean =
		maxOf(abs(dx), abs(dz)) <= ALWAYS_REACHED_SPAN || LaunchSolver.solve(Stance(0, 0, 0), Stance(dx, 0, dz), MODES, rise = -depth - 1.0).isNotEmpty()

	private fun spec(dx: Int, dz: Int, depth: Int, context: MovementContext): TemplateSpec? = TemplateSpec(
		dx = dx, dy = -depth, dz = dz,
		movement = id,
		cost = context.costs.dropCost(hypot(dx.toDouble(), dz.toDouble()), depth) ?: return null,
		conditions = StanceRules.stanceConditions(dx, -depth, dz, CoarseVoxel.sides(-dx, -dz)) + StanceRules.leaving(CoarseVoxel.sides(dx, dz), 0) +
				StanceRules.targetCorner(dx, 0, dz, hop = false) + (if (abs(dx) > 1) StanceRules.targetCorner(dx, -depth, dz, hop = false) else emptyList()),
		arc = MotionTemplate.ArcSpec(MODES),
	)

	override fun offersFor(edge: CoarseEdge): Boolean =
		edge.to.y < edge.from.y && edge.movement !in MovementId.AQUATIC && edge.movement != MovementId.FALL && edge.movement != MovementId.NEO

	override fun decisions(context: DecisionContext): List<TrajectoryDecision> {
		val ideal = context.edge.launch
		val drops = listOfNotNull(ideal, walkOff(context))
			.filter { context.constraints.sprintModes.contains(it.sprint) }
			.distinctBy { it.mode to it.holdForward }
			.sortedWith(LaunchSolution.BEST_FIRST)
			.map { DropDecision(context.edge.to, it) }
		val from = context.edge.from
		if (context.view.medium(from.x, from.y, from.z) != Medium.CLIMBABLE) return drops
		return drops + drops.map { it.copy(climbOut = true) }
	}

	fun walkOff(context: DecisionContext): LaunchSolution? = LaunchSolver.solve(
		context.edge.from, context.edge.to,
		modes = MODES.filter { it.sprint in context.constraints.sprintModes },
		maxEntrySpeed = { context.body.speed },
		preferredEntrySpeed = { context.body.speed },
		exact = false,
	).firstOrNull()

	override fun price(decision: TrajectoryDecision, context: DecisionContext): DecisionPrice {
		val drop = decision as DropDecision
		return DecisionPrice(difficulty = context.landingRisk(drop.solution))
	}

	override fun program(context: ProgramContext): ControlProgram =
		DropProgram(context.decision as DropDecision, context)

	override fun completed(context: CompletionContext): Boolean = context.airborne

	private val MODES = LaunchMode.entries.filter { it.drops }

	private const val ALWAYS_REACHED_SPAN = 2
}

data class DropDecision(
	override val step: Stance,
	val solution: LaunchSolution,
	val climbOut: Boolean = false,
	override val movement: MovementId = MovementId.DROP,
) : TrajectoryDecision {
	override val leavesGround: Boolean get() = true
}
