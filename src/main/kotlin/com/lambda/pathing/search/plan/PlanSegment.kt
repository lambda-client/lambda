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

package com.lambda.pathing.search.plan

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState

sealed interface PlanSegment {
	val entry: MovementSimulationState
	val exit: MovementSimulationState
	val inputs: List<MovementSimulationInput>

	val startFrame: Int

	val movement: MovementId

	val frameCount: Int get() = inputs.size

	val endFrame: Int get() = startFrame + inputs.size

	val settledExit: Boolean
		get() = exit.onGround && exit.velocity.horizontalLength() > MotionConstraints.STOPPED_SPEED

	class Move(
		val decision: TrajectoryDecision,
		override val entry: MovementSimulationState,
		override val exit: MovementSimulationState,
		override val inputs: List<MovementSimulationInput>,
		override val startFrame: Int,
		val chain: List<Stance> = emptyList(),
	) : PlanSegment {
		override val movement: MovementId get() = decision.movement
	}

	class Terminal(
		override val entry: MovementSimulationState,
		override val exit: MovementSimulationState,
		override val inputs: List<MovementSimulationInput>,
		override val startFrame: Int,
	) : PlanSegment {
		override val movement: MovementId get() = MovementId.WALK
	}
}

internal fun List<PlanSegment>.repairFrame(firstAffectedFrame: Int, cursorFrame: Int, minLeadFrames: Int): Int? =
	lastOrNull { it.exit.onGround && it.endFrame < firstAffectedFrame && it.endFrame >= cursorFrame + minLeadFrames }?.endFrame
