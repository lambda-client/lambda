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

import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.Stance
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.physics.SimulationEnvironment
import com.lambda.pathing.world.CoarseVoxelView

interface BodyState {
	val state: MovementSimulationState

	val stance: Stance

	val hazardFrame: Int?

	val speed: Double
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
	val profile: PlayerPhysicsProfile,
)

class CompletionContext(
	val decision: TrajectoryDecision,
	val body: BodyState,
	val frameIndex: Int,
	val observed: MovementSimulationState,
	val stance: Stance,
	val airborne: Boolean,
	val launch: LaunchTrigger?,
	val view: CoarseVoxelView? = null,
)
