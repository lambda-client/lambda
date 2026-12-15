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

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap

internal class NodeTable {
	private class Section {
		var locals = ShortArray(INITIAL_SECTION)
		var slots = IntArray(INITIAL_SECTION)
		var shift = Int.SIZE_BITS - INITIAL_SECTION.countTrailingZeroBits()
		var count = 0

		fun find(local: Int): Int {
			val mask = locals.size - 1
			var index = (local * MIX) ushr shift
			val stored = (local + 1).toShort()
			while (true) {
				val at = locals[index]
				if (at == stored) return slots[index]
				if (at.toInt() == 0) return NONE
				index = (index + 1) and mask
			}
		}

		fun put(local: Int, slot: Int) {
			if ((count + 1) * 2 > locals.size) grow()
			insert(local, slot)
			count++
		}

		private fun insert(local: Int, slot: Int) {
			val mask = locals.size - 1
			var index = (local * MIX) ushr shift
			while (locals[index].toInt() != 0) index = (index + 1) and mask
			locals[index] = (local + 1).toShort()
			slots[index] = slot
		}

		private fun grow() {
			val oldLocals = locals
			val oldSlots = slots
			locals = ShortArray(oldLocals.size * 2)
			slots = IntArray(oldLocals.size * 2)
			shift--
			for (i in oldLocals.indices) if (oldLocals[i].toInt() != 0) insert(oldLocals[i] - 1, oldSlots[i])
		}
	}

	private val sections = Long2ObjectOpenHashMap<Section>()
	private val recentKeys = LongArray(RECENT) { NO_SECTION }
	private val recent = arrayOfNulls<Section>(RECENT)
	private var keys = LongArray(INITIAL)
	private var g = DoubleArray(INITIAL)
	private var rhs = DoubleArray(INITIAL)
	private var best = IntArray(INITIAL)

	var size = 0
		private set

	fun find(node: Long): Int = section(node and SECTION_MASK, create = false)?.find(local(node)) ?: NONE

	fun slot(node: Long): Int {
		val section = section(node and SECTION_MASK, create = true)!!
		val local = local(node)
		val found = section.find(local)
		if (found >= 0) return found
		if (size == keys.size) grow()
		keys[size] = node
		g[size] = INF
		rhs[size] = INF
		best[size] = NONE
		section.put(local, size)
		return size++
	}

	private fun section(key: Long, create: Boolean): Section? {
		val cached = (((key ushr 5) xor (key ushr 31) xor (key ushr 57)).toInt()) and (RECENT - 1)
		if (recentKeys[cached] == key) return recent[cached]
		val section = sections.get(key) ?: if (create) Section().also { sections.put(key, it) } else return null
		recentKeys[cached] = key
		recent[cached] = section
		return section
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
		private const val INITIAL_SECTION = 16
		private const val RECENT = 64
		private const val MIX = -0x61c88647
		private const val NO_SECTION = -1L
		private const val SECTION_MASK = (1L or (0xFL shl 1) or (0xFL shl 27) or (0xFL shl 53)).inv()
		private const val INF = Double.POSITIVE_INFINITY
		const val NONE = -1

		private fun local(node: Long): Int =
			((((node ushr 1) and 0xFL) or (((node ushr 27) and 0xFL) shl 4) or (((node ushr 53) and 0xFL) shl 8)).toInt() shl 1) or (node and 1L).toInt()
	}
}
