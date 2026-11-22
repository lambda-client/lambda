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

package com.lambda.pathing.core

data class MovementKeys(val forward: Double, val strafe: Double) {
	companion object {
		val NONE = MovementKeys(0.0, 0.0)
		val FORWARD = MovementKeys(1.0, 0.0)
		val FORWARD_LEFT = MovementKeys(1.0, -1.0)
		val FORWARD_RIGHT = MovementKeys(1.0, 1.0)
	}
}
