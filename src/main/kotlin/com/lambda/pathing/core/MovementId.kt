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

@JvmInline
value class MovementId(val key: String) {
	override fun toString(): String = key

	companion object {
		val WALK = MovementId("walk")
		val STEP_UP = MovementId("step_up")
		val WALK_OFF = MovementId("walk_off")
		val DROP = MovementId("drop")
		val JUMP = MovementId("jump")
		val CLIMB = MovementId("climb")
		val LADDER_CATCH = MovementId("ladder_catch")
		val BOUNCE = MovementId("bounce")
		val FALL = MovementId("fall")
		val SWIM = MovementId("swim")
		val ENTER_WATER = MovementId("enter_water")
		val EXIT_WATER = MovementId("exit_water")
		val DIVE = MovementId("dive")
		val HONEY_SLIDE = MovementId("honey_slide")
		val NEO = MovementId("neo")

		val AQUATIC = setOf(SWIM, ENTER_WATER, EXIT_WATER, DIVE)
	}
}
