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

package com.lambda.pathing.world

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap

internal class WaterRuns(private val view: CoarseVoxelView) : CoarseVoxelView by view {
	private val columns = Long2LongOpenHashMap().apply { defaultReturnValue(NONE) }

	fun clear() = columns.clear()

	override fun waterTop(x: Int, y: Int, z: Int): Int {
		val key = (x.toLong() shl 32) xor (z.toLong() and 0xffffffffL)
		val run = columns.get(key)
		if (run != NONE) {
			val low = (run ushr 32).toInt()
			val top = run.toInt()
			if (y in low until top) return top
			if (y < low) {
				var at = y
				while (at < low && view.medium(x, at, z) == Medium.WATER) at++
				if (at == low) {
					columns.put(key, pack(y, top))
					return top
				}
				if (at > y) columns.put(key, pack(y, at))
				return at
			}
		}
		val found = view.waterTop(x, y, z)
		if (found > y) columns.put(key, pack(y, found))
		return found
	}

	private fun pack(low: Int, top: Int): Long = (low.toLong() shl 32) or (top.toLong() and 0xffffffffL)

	private companion object {
		const val NONE = Long.MIN_VALUE
	}
}
