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

package com.lambda.pathing.movement.families.climb

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.bearingBetween
import com.lambda.pathing.core.center
import com.lambda.pathing.movement.CellCondition
import com.lambda.pathing.movement.CellPredicate
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.CompletionContext
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.Movement
import com.lambda.pathing.movement.MovementContext
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.StanceRules
import com.lambda.pathing.movement.TemplateSpec
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.Medium

object ClimbMovement : Movement {
	override val id = MovementId.CLIMB

	override fun templates(context: MovementContext): List<TemplateSpec> {
		if (!context.options.allowClimbing) return emptyList()
		return buildList {
			add(
				spec(
					0, 1, 0,
					CellCondition(0, 0, 0, CellPredicate.CLIMBABLE),
					CellCondition(0, 1, 0, CellPredicate.CLIMBABLE),
					CellCondition(0, 2, 0, CellPredicate.CENTER_HEAD),
				)
			)
			add(spec(0, -1, 0, CellCondition(0, 0, 0, CellPredicate.CLIMBABLE), CellCondition(0, -1, 0, CellPredicate.CLIMBABLE)))
			for ((dx, dz) in StanceRules.CARDINALS) {
				add(spec(dx, -1, dz, CellCondition(dx, -1, dz, CellPredicate.CLIMBABLE), CellCondition(dx, 0, dz, CellPredicate.CENTER_HEAD)))
			}
			for ((dx, dz) in StanceRules.CARDINALS) {
				add(spec(dx, 0, dz, CellCondition(dx, 0, dz, CellPredicate.CLIMBABLE), CellCondition(dx, 1, dz, CellPredicate.CENTER_HEAD)))
				add(spec(dx, 0, dz, CellCondition(0, 0, 0, CellPredicate.CLIMBABLE), *StanceRules.stanceConditions(dx, 0, dz).toTypedArray()))
				add(
					spec(
						dx, 1, dz,
						CellCondition(0, 0, 0, CellPredicate.CLIMBABLE),
						CellCondition(0, -1, 0, CellPredicate.FULL_HEAD),
						CellCondition(0, -1, 0, CellPredicate.LAUNCHABLE),
						CellCondition(0, 1, 0, CellPredicate.CENTER_HEAD),
						*StanceRules.stanceConditions(dx, 1, dz).toTypedArray(),
					)
				)
			}
		}
	}

	private fun spec(dx: Int, dy: Int, dz: Int, vararg conditions: CellCondition) = TemplateSpec(
		dx = dx, dy = dy, dz = dz,
		movement = id,
		cost = CoarseMoveRates.CLIMB_TICKS_PER_BLOCK,
		conditions = conditions.toList(),
	)

	override fun occupies(view: CoarseVoxelView, stance: Stance): Boolean =
		view.medium(stance.x, stance.y, stance.z) == Medium.CLIMBABLE

	override fun decisions(context: DecisionContext): List<TrajectoryDecision> {
		val edge = context.edge
		val vertical = edge.from.x == edge.to.x && edge.from.z == edge.to.z

		if (!vertical) {
			val enteringOverLip = edge.to.y < edge.from.y
			val yaw = bearingBetween(edge.from.center(), edge.to.center())
			val along = ClimbDecision(
				step = edge.to,
				holdForward = true,
				holdWhileClimbing = !enteringOverLip,
				climbWithJump = false,
				yaw = yaw,
			)
			if (edge.to.y != edge.from.y || context.view.medium(edge.to.x, edge.to.y, edge.to.z) != Medium.CLIMBABLE) return listOf(along)
			return listOf(along, along.copy(climbWithJump = true), along.copy(sneak = true))
		}

		val hold = supportBearing(context.view, edge.from, edge.to)
		val ascending = edge.to.y > edge.from.y
		return listOf(
			ClimbDecision(
				step = edge.to,
				holdForward = ascending && hold != null,
				holdWhileClimbing = ascending && hold != null,
				climbWithJump = ascending,
				yaw = hold,
			)
		)
	}

	private fun supportBearing(
		view: CoarseVoxelView,
		from: Stance,
		to: Stance,
	): Double? {
		val support = StanceRules.CARDINALS.firstOrNull { (dx, dz) ->
			view.medium(from.x + dx, from.y, from.z + dz) == Medium.SOLID &&
					view.medium(to.x + dx, to.y, to.z + dz) == Medium.SOLID
		} ?: return null
		val (dx, dz) = support
		return bearingBetween(from.center(), from.offset(dx, 0, dz).center())
	}

	override fun program(context: ProgramContext): ControlProgram =
		ClimbProgram(context.decision as ClimbDecision, context)

	override fun completed(context: CompletionContext): Boolean = context.stance == context.decision.step

	override val inMedium: Boolean get() = true
}

data class ClimbDecision(
	override val step: Stance,
	val holdForward: Boolean,
	val holdWhileClimbing: Boolean,
	val climbWithJump: Boolean,
	val yaw: Double?,
	override val movement: MovementId = MovementId.CLIMB,
	val sneak: Boolean = false,
) : TrajectoryDecision
