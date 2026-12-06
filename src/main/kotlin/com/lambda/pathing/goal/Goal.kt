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

package com.lambda.pathing.goal

import com.lambda.context.SafeContext
import com.lambda.pathing.coarse.Heading
import com.lambda.pathing.core.Stance
import kotlin.math.abs

interface Goal {
	val description: String

	val moves: Boolean get() = false

	val endless: Boolean get() = false

	val heading: Heading? get() = null

	fun SafeContext.candidates(excluded: Set<Stance>): List<Stance>

	fun SafeContext.provisional(target: Stance): Boolean = false

	fun SafeContext.satisfied(): Boolean = false

	fun GoalScene.draw()
}

internal fun Sequence<Stance>.spread(count: Int, spacing: Int): List<Stance> {
	val picked = ArrayList<Stance>()
	for (stance in this) {
		if (picked.none { abs(it.x - stance.x) < spacing && abs(it.y - stance.y) < spacing && abs(it.z - stance.z) < spacing }) picked += stance
		if (picked.size == count) break
	}
	return picked
}
