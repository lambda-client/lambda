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
import com.lambda.pathing.core.MovementKeys
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.Via

interface TrajectoryDecision {

	val movement: MovementId

	val step: Stance

	val delayFrames: Int? get() = null

	val seedsHazardOnFailure: Boolean get() = false

	val leavesGround: Boolean get() = false

	val entersWater: Boolean get() = false

	data class Walk(
		val sprint: Boolean,
		override val step: Stance,
		val lookAheadNodes: Int,
		val easeTurns: Boolean,
		override val movement: MovementId = MovementId.WALK,
		val via: Via? = null,
	) : TrajectoryDecision {
		override val seedsHazardOnFailure: Boolean get() = true
	}

	data class Heading(
		val sprint: Boolean,
		override val step: Stance,
		val yaw: Double,
		override val delayFrames: Int?,
		val keys: MovementKeys = MovementKeys.FORWARD,
		val airborneKeys: MovementKeys = keys,
		override val movement: MovementId = MovementId.WALK,
		val turnRate: Double = Double.POSITIVE_INFINITY,
		val descent: Double = 0.0,
		val pivot: Boolean = false,
		val doubtful: Boolean = false,
	) : TrajectoryDecision
}
