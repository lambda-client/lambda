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

package com.lambda.pathing.movement

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.Via
import com.lambda.pathing.world.CoarseVoxelView



data class TemplateSpec(
	val dx: Int,
	val dy: Int,
	val dz: Int,
	val movement: MovementId,
	val cost: Double,
	val conditions: List<CellCondition>,
	val arc: MotionTemplate.ArcSpec? = null,
	val strideCost: Double? = null,
	val via: Via? = null,
	val departure: CellPredicate? = CellPredicate.DRY,
	val maxRise: Double = Double.POSITIVE_INFINITY,
	val heuristicTicks: Double? = null,
	val jumpFoodTicks: Double = 0.0,
) {
	internal fun toTemplate(id: MotionTemplateId) =
		MotionTemplate(id, dx, dy, dz, movement, cost, listOfNotNull(departure?.let { CellCondition(0, 0, 0, it) }) + conditions, arc, strideCost, via, maxRise, heuristicTicks, jumpFoodTicks)
}

interface Movement {
	val id: MovementId

	fun templates(context: MovementContext): List<TemplateSpec>

	val scans: Boolean get() = false

	fun decisions(context: DecisionContext): List<TrajectoryDecision> = emptyList()

	fun price(decision: TrajectoryDecision, context: DecisionContext): DecisionPrice =
		DecisionPrice.FREE

	fun proposals(context: ProposalContext): List<TrajectoryDecision> = emptyList()

	fun offersFor(edge: CoarseEdge): Boolean = false

	fun occupies(view: CoarseVoxelView, stance: Stance): Boolean = false

	val inMedium: Boolean get() = false

	val allowsWallContact: Boolean get() = false

	fun descentAllowance(decision: TrajectoryDecision): Double = 0.0

	fun transitionFrames(decision: TrajectoryDecision): Int = 0

	fun program(context: ProgramContext): ControlProgram

	fun completed(context: CompletionContext): Boolean
}
