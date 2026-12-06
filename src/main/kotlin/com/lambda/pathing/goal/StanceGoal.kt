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
import com.lambda.pathing.core.Stance

class StanceGoal(val stance: Stance) : Goal {
	override val description: String get() = stance.toString()

	override fun SafeContext.candidates(excluded: Set<Stance>): List<Stance> = listOf(stance) - excluded

	override fun GoalScene.draw() {
		marker(anchor)
		beacon(anchor)
		label(anchor)
	}
}
