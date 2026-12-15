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

package com.lambda.pathing.search.expansion

import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.Stance
import com.lambda.pathing.world.Footing
import com.lambda.pathing.world.center
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment

internal class RoutePoints(private val environment: SnapshotSimulationEnvironment) {
	private val cache = object : LinkedHashMap<List<Stance>, List<HorizontalPoint>>(256, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Stance>, List<HorizontalPoint>>) = size > CAPACITY
	}
	private var revision: Any? = environment.revision

	private class Last(val chain: List<Stance>, val revision: Any?, val points: List<HorizontalPoint>)

	@Volatile
	private var last: Last? = null

	fun of(chain: List<Stance>): List<HorizontalPoint> {
		val current = environment.revision
		last?.takeIf { it.chain === chain && it.revision === current }?.let { return it.points }
		return points(chain).also { last = Last(chain, current, it) }
	}

	private fun points(chain: List<Stance>): List<HorizontalPoint> {
		if (chain.none { partial(it) }) return chain.map { it.center(environment) }
		synchronized(cache) {
			val current = environment.revision
			if (current !== revision) {
				cache.clear()
				segments.clear()
				revision = current
			}
			cache[chain]?.let { return it }
		}
		val points = route(chain)
		synchronized(cache) { cache[chain] = points }
		return points
	}

	private fun route(chain: List<Stance>): List<HorizontalPoint> {
		val points = ArrayList<HorizontalPoint>(chain.size)
		var previous = chain.first().center(environment)
		points += previous
		for (i in 1 until chain.size) {
			val stance = chain[i]
			val path = if (partial(chain[i - 1]) || partial(stance)) segment(previous, stance, if (stance.y > chain[i - 1].y) Footing.JUMP_RISE else Footing.WALK_RISE) else null
			if (path != null && path.size >= 2) {
				points += path.subList(1, path.size)
				previous = path.last()
			} else {
				previous = stance.center(environment)
				points += previous
			}
		}
		return points
	}

	private class Segment(val from: HorizontalPoint, val to: Stance, val rise: Double) {
		override fun equals(other: Any?): Boolean = other is Segment && from == other.from && to == other.to && rise.toRawBits() == other.rise.toRawBits()

		override fun hashCode(): Int = (from.hashCode() * 31 + to.hashCode()) * 31 + rise.hashCode()
	}

	private val segments = object : LinkedHashMap<Segment, List<HorizontalPoint>>(256, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Segment, List<HorizontalPoint>>) = size > CAPACITY
	}

	private fun segment(from: HorizontalPoint, to: Stance, rise: Double): List<HorizontalPoint>? {
		val key = Segment(from, to, rise)
		synchronized(cache) { segments[key]?.let { return it.takeIf { path -> path.isNotEmpty() } } }
		val path = Footing.route(environment, from, to, rise)
		synchronized(cache) { segments[key] = path ?: emptyList() }
		return path
	}

	private fun partial(stance: Stance): Boolean = Footing.involvesPartial(environment, stance.x, stance.y, stance.z)

	private companion object {
		const val CAPACITY = 4096
	}
}
