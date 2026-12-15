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

import it.unimi.dsi.fastutil.booleans.BooleanArrayList
import it.unimi.dsi.fastutil.doubles.DoubleArrayList
import it.unimi.dsi.fastutil.ints.IntArrayList
import it.unimi.dsi.fastutil.longs.LongArrayList

internal class PredecessorTape {
	private val templates = IntArrayList()
	private val ticks = DoubleArrayList()
	private val standing = BooleanArrayList()
	private val others = LongArrayList()
	private val otherCosts = DoubleArrayList()

	val templateCount: Int get() = templates.size

	val otherCount: Int get() = others.size

	fun clear() {
		templates.clear()
		ticks.clear()
		standing.clear()
		others.clear()
		otherCosts.clear()
	}

	fun template(id: Int, slowedTicks: Double, standingStart: Boolean) {
		templates.add(id)
		ticks.add(slowedTicks)
		standing.add(standingStart)
	}

	fun other(node: Long, cost: Double) {
		others.add(node)
		otherCosts.add(cost)
	}

	fun templateAt(index: Int): Int = templates.getInt(index)

	fun ticksAt(index: Int): Double = ticks.getDouble(index)

	fun standingAt(index: Int): Boolean = standing.getBoolean(index)

	fun otherNode(index: Int): Long = others.getLong(index)

	fun otherCost(index: Int): Double = otherCosts.getDouble(index)
}
