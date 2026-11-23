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

package com.lambda.pathing.movement

data class DecisionPrice(
	val ticks: Double = 0.0,
	val difficulty: Double = 0.0,
) {
	init {
		require(ticks >= 0.0 && ticks.isFinite()) { "decision ticks must be finite and non-negative: $ticks" }
		require(difficulty in 0.0..1.0) { "difficulty is a 0..1 fraction: $difficulty" }
	}

	operator fun plus(other: DecisionPrice) = DecisionPrice(
		ticks = ticks + other.ticks,
		difficulty = maxOf(difficulty, other.difficulty),
	)

	companion object {
		val FREE = DecisionPrice()
	}
}

class PricedDecision(val decision: TrajectoryDecision, val price: DecisionPrice)
