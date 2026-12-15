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

import it.unimi.dsi.fastutil.HashCommon

import it.unimi.dsi.fastutil.doubles.DoubleArrayList
import it.unimi.dsi.fastutil.longs.LongArrayList

fun interface LongEdgeProvider {
	fun edges(node: Long, sink: EdgeList)
}

fun interface ValuedEdgeProvider {
	fun edges(node: Long, sink: EdgeList, value: java.util.function.LongToDoubleFunction)
}

fun interface EdgeRelevance {
	fun relevant(node: Long, lowerBound: Double): Boolean
}

fun interface RelevantEdgeProvider {
	fun edges(node: Long, sink: EdgeList, relevance: EdgeRelevance)
}

class EdgeList(initialCapacity: Int = 16) {
	private val targets = LongArrayList(initialCapacity)
	private val costs = DoubleArrayList(initialCapacity)
	private var slots = IntArray(0)
	private var stamps = IntArray(0)
	private var stamp = 0
	private var hashed = false

	val size: Int get() = targets.size

	fun isEmpty(): Boolean = targets.isEmpty

	fun clear() {
		targets.clear()
		costs.clear()
		hashed = false
	}

	fun node(index: Int): Long = targets.getLong(index)

	fun cost(index: Int): Double = costs.getDouble(index)

	fun indexOf(node: Long): Int {
		if (hashed) return lookup(node)
		val elements = targets.elements()
		for (i in targets.indices) if (elements[i] == node) return i
		return -1
	}

	operator fun contains(node: Long): Boolean = indexOf(node) >= 0

	fun costOf(node: Long): Double {
		val index = indexOf(node)
		return if (index < 0) Double.POSITIVE_INFINITY else costs.getDouble(index)
	}

	fun add(node: Long, cost: Double) = put(node, cost, keepLower = false)

	fun addMin(node: Long, cost: Double) = put(node, cost, keepLower = true)

	fun append(node: Long, cost: Double) {
		checkCost(cost)
		targets.add(node)
		costs.add(cost)
		indexed(node)
	}

	private fun put(node: Long, cost: Double, keepLower: Boolean) {
		checkCost(cost)
		val index = indexOf(node)
		if (index < 0) {
			targets.add(node)
			costs.add(cost)
			indexed(node)
		} else if (!keepLower || cost < costs.getDouble(index)) {
			costs.set(index, cost)
		}
	}

	private fun indexed(node: Long) {
		if (!hashed) {
			if (targets.size >= HASHED_FROM) rehash()
			return
		}
		if (targets.size * 2 > slots.size) rehash() else insert(node, targets.size - 1)
	}

	private fun rehash() {
		val needed = Integer.highestOneBit(maxOf(MIN_SLOTS, targets.size * 4) - 1) shl 1
		if (slots.size < needed) {
			slots = IntArray(needed)
			stamps = IntArray(needed)
			stamp = 0
		}
		if (++stamp == Int.MAX_VALUE) {
			stamps.fill(0)
			stamp = 1
		}
		hashed = true
		for (i in targets.indices) insert(targets.getLong(i), i)
	}

	private fun slotOf(node: Long): Int = (HashCommon.mix(node) xor (HashCommon.mix(node) ushr 32)).toInt() and (slots.size - 1)

	private fun insert(node: Long, position: Int) {
		val mask = slots.size - 1
		var slot = slotOf(node)
		while (stamps[slot] == stamp) slot = (slot + 1) and mask
		stamps[slot] = stamp
		slots[slot] = position
	}

	private fun lookup(node: Long): Int {
		val mask = slots.size - 1
		var slot = slotOf(node)
		while (stamps[slot] == stamp) {
			val position = slots[slot]
			if (targets.getLong(position) == node) return position
			slot = (slot + 1) and mask
		}
		return -1
	}

	fun remove(node: Long): Boolean {
		val index = indexOf(node)
		if (index < 0) return false
		targets.removeLong(index)
		costs.removeDouble(index)
		hashed = false
		return true
	}

	fun dropNonFinite(): EdgeList {
		var write = 0
		for (read in targets.indices) {
			val cost = costs.getDouble(read)
			if (!cost.isFinite()) continue
			if (write != read) {
				targets.set(write, targets.getLong(read))
				costs.set(write, cost)
			}
			write++
		}
		if (write != targets.size) hashed = false
		targets.size(write)
		costs.size(write)
		return this
	}

	fun copy(): EdgeList {
		val out = EdgeList(maxOf(size, 1))
		out.targets.addAll(targets)
		out.costs.addAll(costs)
		return out
	}

	companion object {

		val EMPTY = EdgeList(0)

		private const val HASHED_FROM = 16

		private const val MIN_SLOTS = 64

		internal fun checkCost(cost: Double) {
			require(!cost.isNaN() && cost >= 0.0) {
				"D* Lite edge costs must be non-negative or +infinity: $cost"
			}
		}
	}
}
