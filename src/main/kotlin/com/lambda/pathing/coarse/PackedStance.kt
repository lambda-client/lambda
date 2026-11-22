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

import com.lambda.pathing.core.Stance

object PackedStance {
	private const val Y_BITS = 10
	private const val XZ_BITS = 26

	private const val Z_SHIFT = 1
	private const val X_SHIFT = Z_SHIFT + XZ_BITS
	private const val Y_SHIFT = X_SHIFT + XZ_BITS

	private const val Y_BIAS = 1 shl (Y_BITS - 1)
	private const val XZ_BIAS = 1 shl (XZ_BITS - 1)

	val Y_RANGE: IntRange = -Y_BIAS until Y_BIAS
	val XZ_RANGE: IntRange = -XZ_BIAS until XZ_BIAS

	private const val Y_MASK = (1L shl Y_BITS) - 1
	private const val XZ_MASK = (1L shl XZ_BITS) - 1
	private const val SPEED_MASK = 1L

	fun pack(stance: Stance, speed: SpeedClass): Long = pack(stance.x, stance.y, stance.z, speed)

	fun pack(x: Int, y: Int, z: Int, speed: SpeedClass): Long {
		require(y in Y_RANGE) { "y out of packed range: $y" }
		require(x in XZ_RANGE) { "x out of packed range: $x" }
		require(z in XZ_RANGE) { "z out of packed range: $z" }
		return ((y + Y_BIAS).toLong() shl Y_SHIFT) or
				((x + XZ_BIAS).toLong() shl X_SHIFT) or
				((z + XZ_BIAS).toLong() shl Z_SHIFT) or
				speed.ordinal.toLong()
	}

	fun unpackX(node: Long): Int = ((node ushr X_SHIFT) and XZ_MASK).toInt() - XZ_BIAS

	fun unpackY(node: Long): Int = ((node ushr Y_SHIFT) and Y_MASK).toInt() - Y_BIAS

	fun unpackZ(node: Long): Int = ((node ushr Z_SHIFT) and XZ_MASK).toInt() - XZ_BIAS

	fun speed(node: Long): SpeedClass = if (node and SPEED_MASK == 0L) SpeedClass.STOPPED else SpeedClass.MOVING

	fun stance(node: Long): Stance = Stance(unpackX(node), unpackY(node), unpackZ(node))

	fun withSpeed(node: Long, speed: SpeedClass): Long = (node and SPEED_MASK.inv()) or speed.ordinal.toLong()

	fun stanceKey(node: Long): Long = node and SPEED_MASK.inv()

	fun sameStance(a: Long, b: Long): Boolean = stanceKey(a) == stanceKey(b)

	fun describe(node: Long): String =
		"(${unpackX(node)}, ${unpackY(node)}, ${unpackZ(node)}, ${speed(node)})"
}
