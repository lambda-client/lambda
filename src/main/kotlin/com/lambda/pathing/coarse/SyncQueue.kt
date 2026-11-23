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
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongOpenHashSet

internal class SyncQueue {
	enum class Mode { CHANGED, LOCAL, ARRIVED }

	private val pending = Array(Mode.entries.size) { LongOpenHashSet() }

	val isEmpty: Boolean get() = pending.all { it.isEmpty() }

	val size: Int get() = pending.sumOf { it.size }

	fun add(mode: Mode, key: Long) {
		pending[mode.ordinal].add(key)
	}

	fun poll(mode: Mode, budget: Int): LongArray {
		val keys = pending[mode.ordinal]
		if (keys.isEmpty() || budget <= 0) return EMPTY
		val ordered = keys.toLongArray()
		ordered.sort()
		val chosen = ordered.copyOf(minOf(budget, ordered.size))
		for (key in chosen) keys.remove(key)
		return chosen
	}

	fun pollNearest(near: Stance, budget: Int): Array<LongArray> {
		val keys = LongArray(size)
		val modes = IntArray(keys.size)
		var count = 0
		for (mode in Mode.entries) {
			val iterator = pending[mode.ordinal].iterator()
			while (iterator.hasNext()) {
				modes[count] = mode.ordinal
				keys[count++] = iterator.nextLong()
			}
		}
		val order = LongArray(count) { index ->
			val key = keys[index]
			val dx = (PackedStance.unpackX(key) - near.x).toLong()
			val dy = (PackedStance.unpackY(key) - near.y).toLong()
			val dz = (PackedStance.unpackZ(key) - near.z).toLong()
			(minOf(dx * dx + dy * dy + dz * dz, Int.MAX_VALUE.toLong()) shl 32) or index.toLong()
		}
		order.sort()
		val chosen = Array(Mode.entries.size) { LongArrayList() }
		for (position in 0 until minOf(budget, count)) {
			val index = order[position].toInt()
			chosen[modes[index]].add(keys[index])
			pending[modes[index]].remove(keys[index])
		}
		return Array(chosen.size) { chosen[it].toLongArray().apply { sort() } }
	}

	private companion object {
		val EMPTY = LongArray(0)
	}
}
