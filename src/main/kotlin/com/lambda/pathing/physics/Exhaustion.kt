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


package com.lambda.pathing.physics

import kotlin.math.hypot
import kotlin.math.sqrt

object Exhaustion {
	const val WALK_JUMP = 0.05
	const val SPRINT_JUMP = 0.2
	const val SPRINT_PER_BLOCK = 0.1
	const val WATER_PER_BLOCK = 0.01
	const val PER_FOOD_POINT = 4.0

	fun jump(sprinting: Boolean): Double = if (sprinting) SPRINT_JUMP else WALK_JUMP

	fun step(before: MovementSimulationState, after: MovementSimulationState): Double {
		val dx = after.position.x - before.position.x
		val dy = after.position.y - before.position.y
		val dz = after.position.z - before.position.z
		val jumped = if (before.onGround && !after.onGround && dy > 0.0) jump(after.isSprinting) else 0.0
		return jumped + when {
			after.swimming || after.submergedInWater -> WATER_PER_BLOCK * sqrt(dx * dx + dy * dy + dz * dz)
			after.touchingWater -> WATER_PER_BLOCK * hypot(dx, dz)
			after.onGround && after.isSprinting -> SPRINT_PER_BLOCK * hypot(dx, dz)
			else -> 0.0
		}
	}
}
