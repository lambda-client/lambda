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

package com.lambda.pathing.coarse.graph

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap

internal class NodeTable {
	private val index = Long2IntOpenHashMap().apply { defaultReturnValue(-1) }
	private var keys = LongArray(INITIAL)
	private var g = DoubleArray(INITIAL)
	private var rhs = DoubleArray(INITIAL)
	private var best = IntArray(INITIAL)

	var size = 0
		private set

	fun find(node: Long): Int = index.get(node)

	fun slot(node: Long): Int {
		val found = index.get(node)
		if (found >= 0) return found
		if (size == keys.size) grow()
		keys[size] = node
		g[size] = INF
		rhs[size] = INF
		best[size] = NONE
		index.put(node, size)
		return size++
	}

	fun key(slot: Int): Long = keys[slot]

	fun g(slot: Int): Double = g[slot]

	fun rhs(slot: Int): Double = rhs[slot]

	fun setG(slot: Int, value: Double) {
		g[slot] = value
	}

	fun setRhs(slot: Int, value: Double) {
		rhs[slot] = value
	}

	fun best(slot: Int): Int = best[slot]

	fun setBest(slot: Int, successor: Int) {
		best[slot] = successor
	}

	private fun grow() {
		val capacity = keys.size * 2
		keys = keys.copyOf(capacity)
		g = g.copyOf(capacity)
		rhs = rhs.copyOf(capacity)
		best = best.copyOf(capacity)
	}

	companion object {
		private const val INITIAL = 1024
		private const val INF = Double.POSITIVE_INFINITY
		const val NONE = -1
	}
}
