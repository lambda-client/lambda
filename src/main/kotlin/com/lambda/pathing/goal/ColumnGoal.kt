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
import com.lambda.pathing.goal.ColumnStances.heights
import com.lambda.pathing.goal.ColumnStances.loaded
import com.lambda.pathing.goal.GoalScene.Companion.scaleAlpha
import net.minecraft.util.math.Vec3d
import kotlin.math.abs

class ColumnGoal(val x: Int, val z: Int) : Goal {
	override val description: String get() = "column ($x, $z)"

	private var standable: List<Int> = emptyList()

	private var guessed = false

	override fun SafeContext.candidates(excluded: Set<Stance>): List<Stance> {
		val preferred = Stance.of(player.pos, player.isOnGround).y
		guessed = !loaded(x, z)
		if (guessed) return listOf(Stance(x, preferred, z)) - excluded
		standable = heights(x, z)
		return standable.sortedBy { abs(it - preferred) }.map { Stance(x, it, z) }.filter { it !in excluded }.take(CANDIDATES)
	}

	override fun SafeContext.provisional(target: Stance): Boolean = guessed

	override fun SafeContext.satisfied(): Boolean = player.isOnGround && player.blockX == x && player.blockZ == z

	override fun GoalScene.draw() {
		val column = Vec3d(x + 0.5, anchor.y, z + 0.5)
		val points = (0..SHAFT_POINTS).map { column.add(0.0, -SHAFT_BELOW + (SHAFT_BELOW + SHAFT_ABOVE) * it / SHAFT_POINTS, 0.0) }
		val shaftWidth = (config.tapeWidth * SHAFT_WIDTHS).toFloat()
		line(points, { index ->
			val t = index.toDouble() / SHAFT_POINTS
			val edge = minOf(t, 1.0 - t) * 2.0
			base.scaleAlpha(SHAFT_ALPHA * grow * edge)
		}, shaftWidth, glowing = false)
		for (y in standable) {
			val at = Vec3d(x + 0.5, y + GoalScene.GROUND_Y, z + 0.5)
			if (abs(at.y - anchor.y) < 0.5 || abs(at.y - anchor.y) > SHAFT_ABOVE) continue
			ring(at, grown(OTHER_RADIUS), base.scaleAlpha(OTHER_ALPHA * grow), ringWidth * OTHER_WIDTHS, glowing = false)
		}
		marker(anchor)
		label(anchor)
	}

	private companion object {
		const val CANDIDATES = 8
		const val SHAFT_POINTS = 16
		const val SHAFT_BELOW = 12.0
		const val SHAFT_ABOVE = 16.0
		const val SHAFT_WIDTHS = 3.0
		const val SHAFT_ALPHA = 0.22
		const val OTHER_RADIUS = 0.2
		const val OTHER_ALPHA = 0.4
		const val OTHER_WIDTHS = 0.5f
	}
}
