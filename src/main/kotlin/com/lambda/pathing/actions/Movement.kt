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

package com.lambda.pathing.actions

import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.Via
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.SimulationEnvironment
import com.lambda.pathing.world.CoarseVoxelView

interface BodyState {
	val state: MovementSimulationState

	val stance: Stance

	val hazardFrame: Int?

	val speed: Double
}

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
) {
	internal fun toTemplate(id: MotionTemplateId) =
		MotionTemplate(id, dx, dy, dz, movement, cost, listOfNotNull(departure?.let { CellCondition(0, 0, 0, it) }) + conditions, arc, strideCost, via, maxRise)
}

class MovementContext(
	val options: SimpleMoveOptions,
	val costs: CoarseMoveCosts,
)

class DecisionContext(
	val body: BodyState,
	val edge: CoarseEdge,
	val constraints: MotionConstraints,
	val view: CoarseVoxelView,
	val steering: SteeringField,
	val lastResort: Boolean = false,
) {
	private var bearings: HashMap<Double, Boolean>? = null

	internal fun landableAlong(bearing: Double, landable: (Double) -> Boolean): Boolean =
		(bearings ?: HashMap<Double, Boolean>(4).also { bearings = it }).getOrPut(bearing) { landable(bearing) }
}

interface SteeringField {
	fun chain(stance: Stance, firstStep: Stance?, length: Int): List<Stance>

	fun guide(stance: Stance): Double

	fun isMapped(stance: Stance): Boolean

	companion object {
		const val PURSUIT_CHAIN_LENGTH = 6
	}
}

class ProposalContext(
	val body: BodyState,
	val steps: List<CoarseEdge>,
	val constraints: MotionConstraints,
	val view: CoarseVoxelView,
	val steering: SteeringField,
)

class ProgramContext(
	val decision: TrajectoryDecision,
	val body: BodyState,
	val nodes: List<HorizontalPoint>,
	val constraints: MotionConstraints,
	val launch: LaunchTrigger?,
	val openLanding: Boolean,
	val world: SimulationEnvironment,
)

class CompletionContext(
	val decision: TrajectoryDecision,
	val body: BodyState,
	val frameIndex: Int,
	val observed: MovementSimulationState,
	val stance: Stance,
	val airborne: Boolean,
	val launch: LaunchTrigger?,
)

interface Movement {
	val id: MovementId

	fun templates(context: MovementContext): List<TemplateSpec>

	fun scans(options: SimpleMoveOptions): Boolean = false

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

data class DecisionPrice(
	val ticks: Double = 0.0,
	val difficulty: Double = 0.0,
) {
	init {
		require(ticks >= 0.0 && ticks.isFinite()) { "decision ticks must be finite and non-negative: $ticks" }
		require(difficulty in 0.0..1.0) { "difficulty is a 0..1 fraction: $difficulty" }
	}

	operator fun plus(other: DecisionPrice) = DecisionPrice(
		ticks = ticks + other.ticks,
		difficulty = maxOf(difficulty, other.difficulty),
	)

	companion object {
		val FREE = DecisionPrice()
	}
}

class PricedDecision(val decision: TrajectoryDecision, val price: DecisionPrice)
