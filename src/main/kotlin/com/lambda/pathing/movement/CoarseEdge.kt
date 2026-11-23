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
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.launch.BounceSolution
import com.lambda.pathing.movement.launch.LaunchSolution

@JvmInline
value class MotionTemplateId(val value: Int)

data class CoarseEdge(
	val template: MotionTemplateId,
	val from: Stance,
	val to: Stance,
	val movement: MovementId,
	val lowerBoundTicks: Double,
	val readSet: Set<VoxelPos>,
	val launch: LaunchSolution? = null,
	val bounce: BounceSolution? = null,
	val standingStart: Boolean = true,
	val via: Via? = null,
	val flips: Map<VoxelPos, Boolean> = emptyMap(),
)
