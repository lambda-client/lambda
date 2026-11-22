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

import net.minecraft.util.math.Vec3d
import kotlin.math.floor

data class Stance(val x: Int, val y: Int, val z: Int) {
	fun offset(dx: Int, dy: Int, dz: Int) = Stance(x + dx, y + dy, z + dz)

	override fun toString() = "($x, $y, $z)"

	companion object {

		fun of(position: Vec3d, onGround: Boolean): Stance = Stance(
			floor(position.x).toInt(),
			if (onGround) floor(position.y - SURFACE_EPSILON).toInt() + 1
			else floor(position.y + SURFACE_EPSILON).toInt(),
			floor(position.z).toInt(),
		)

		private const val SURFACE_EPSILON = 1e-6
	}
}
