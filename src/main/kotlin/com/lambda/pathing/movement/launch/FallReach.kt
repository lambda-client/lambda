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

package com.lambda.pathing.movement.launch

import com.lambda.pathing.physics.Vanilla
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToLong

internal object FallReach {
	private val profile = BallisticProfile.VANILLA

	class Flight(
		val airTicks: Int,
		val impactSpeed: Double,
		private val base: Double,
		private val slope: Double,
		val launchOffset: Double,
	) {
		fun reach(entrySpeed: Double): Double = launchOffset + base + slope * entrySpeed
	}

	class Plunge(val depth: Double, val ticks: Int)

	private val flights = ConcurrentHashMap<Long, Flight>()

	private val plunges = ConcurrentHashMap<Long, Plunge>()

	private val missing = Flight(0, 0.0, Double.NaN, 0.0, 0.0)

	fun flight(jumps: Boolean, drop: Double, sprint: Boolean = true): Flight? {
		val key = ((drop * KEY_STEPS).roundToLong() shl 2) or (if (jumps) 1L else 0L) or (if (sprint) 2L else 0L)
		val flight = flights[key] ?: (compute(jumps, drop, sprint) ?: missing).also {
			if (flights.size > CACHE_LIMIT) flights.clear()
			flights[key] = it
		}
		return flight.takeUnless { it === missing }
	}

	private fun compute(jumps: Boolean, drop: Double, sprint: Boolean): Flight? {
		val mode = LaunchMode.entries.first { it.jumps == jumps && it.sprint == sprint }
		val rise = -drop
		val still = profile.fly(mode, 0.0, rise, holdForward = true, maxTicks = MAX_FALL_TICKS) ?: return null
		val moving = profile.fly(mode, 1.0, rise, holdForward = true, maxTicks = MAX_FALL_TICKS) ?: return null
		return Flight(still.airTicks, impactSpeed(jumps, rise), still.distance, moving.distance - still.distance, LAUNCH_OFFSET)
	}

	private fun impactSpeed(jumps: Boolean, rise: Double): Double {
		var height = 0.0
		var velocity = if (jumps) profile.jumpVelocity else 0.0
		height += velocity
		velocity = (velocity - profile.gravity) * Vanilla.VERTICAL_DRAG
		repeat(MAX_FALL_TICKS) {
			if (velocity < 0.0 && height + velocity <= rise) return -velocity
			height += velocity
			velocity = (velocity - profile.gravity) * Vanilla.VERTICAL_DRAG
		}
		return -velocity
	}

	fun plunge(impactSpeed: Double, waterCells: Int): Plunge {
		val key = ((impactSpeed * KEY_STEPS).roundToLong() shl 8) or waterCells.toLong().coerceIn(0, 255)
		return plunges[key] ?: computePlunge(impactSpeed, waterCells).also {
			if (plunges.size > CACHE_LIMIT) plunges.clear()
			plunges[key] = it
		}
	}

	fun sink(velocity: Double): Double {
		var vertical = velocity
		var depth = 0.0
		repeat(MAX_PLUNGE_TICKS) {
			vertical += Vanilla.SWIM_UP_SPEED
			if (vertical >= 0.0) return depth
			depth -= vertical
			vertical = vertical * WATER_DRAG - WATER_GRAVITY
		}
		return depth
	}

	private fun computePlunge(impactSpeed: Double, waterCells: Int): Plunge {
		val floor = -(waterCells - WATER_SURFACE_GAP)
		var height = 0.0
		var velocity = -impactSpeed
		var deepest = 0.0
		for (tick in 1..MAX_PLUNGE_TICKS) {
			velocity += Vanilla.SWIM_UP_SPEED
			height += velocity
			if (height <= floor) {
				height = floor
				velocity = 0.0
			}
			deepest = minOf(deepest, height)
			velocity = velocity * WATER_DRAG - WATER_GRAVITY
			if (height >= 0.0 && velocity >= 0.0) return Plunge(-deepest, tick)
		}
		return Plunge(-deepest, MAX_PLUNGE_TICKS)
	}

	const val MAX_FALL_TICKS = 1200

	private const val MAX_PLUNGE_TICKS = 200

	private const val LAUNCH_OFFSET = 0.5 + BODY_HALF_WIDTH

	private const val WATER_SURFACE_GAP = 1.0 / 9.0

	private const val WATER_DRAG = Vanilla.WATER_DRAG.toDouble()

	private const val WATER_GRAVITY = Vanilla.GRAVITY / Vanilla.WATER_GRAVITY_DIVISOR

	const val MAX_WATER_CELLS = 5

	private const val KEY_STEPS = 64.0

	private const val CACHE_LIMIT = 50_000
}
