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

package com.lambda.pathing.coarse

import kotlin.math.cos
import kotlin.math.sin

class Heading(val originX: Double, val originZ: Double, val dirX: Double, val dirZ: Double, val reach: Double) {
	fun along(x: Double, z: Double): Double = (x - originX) * dirX + (z - originZ) * dirZ

	fun remaining(x: Int, z: Int): Double = (reach - along(x + 0.5, z + 0.5)).coerceAtLeast(0.0)

	companion object {
		fun direction(yawDegrees: Float): Pair<Double, Double> {
			val radians = Math.toRadians(yawDegrees.toDouble())
			return -sin(radians) to cos(radians)
		}
	}
}
