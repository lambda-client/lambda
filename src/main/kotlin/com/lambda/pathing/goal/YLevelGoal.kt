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

import com.lambda.graphics.mc.builder.line
import com.lambda.context.SafeContext
import com.lambda.pathing.core.Stance
import com.lambda.pathing.find.AccessStances.liveView
import com.lambda.pathing.goal.GoalScene.Companion.scaleAlpha
import com.lambda.pathing.world.Footing
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.math.floor

class YLevelGoal(val y: Int, val searchRadius: Int = SEARCH_RADIUS) : Goal {
	override val description: String get() = "y $y"

	override fun SafeContext.satisfied(): Boolean = player.isOnGround && Stance.of(player.pos, true).y == y

	override fun SafeContext.candidates(excluded: Set<Stance>): List<Stance> {
		val view = liveView(BlockPos(player.blockX, y, player.blockZ), searchRadius, READ_BELOW, READ_ABOVE)
		return offsets(searchRadius).asSequence()
			.map { (dx, dz) -> Stance(player.blockX + dx, y, player.blockZ + dz) }
			.filter { it !in excluded && Footing.standsAt(view, it) }
			.spread(CANDIDATES, SPACING)
	}

	override fun GoalScene.draw() {
		val around = player ?: anchor
		val plane = y + GoalScene.GROUND_Y
		val cx = floor(around.x)
		val cz = floor(around.z)
		val width = -GRID_PIXELS * PIXEL
		for (line in -GRID_RADIUS..GRID_RADIUS) for (step in -GRID_RADIUS until GRID_RADIUS) {
			val xAlong = Vec3d(cx + step, plane, cz + line) to Vec3d(cx + step + 1, plane, cz + line)
			val zAlong = Vec3d(cx + line, plane, cz + step) to Vec3d(cx + line, plane, cz + step + 1)
			for ((from, to) in listOf(xAlong, zAlong)) {
				val middle = from.add(to).multiply(0.5)
				val fade = 1.0 - (Vec3d(middle.x - around.x, 0.0, middle.z - around.z).length() / GRID_RADIUS).coerceIn(0.0, 1.0)
				if (fade <= 0.0) continue
				builder.line(from, to, base.scaleAlpha(GRID_ALPHA * grow * fade * fade), width)
			}
		}
		marker(anchor)
		label(anchor, "y $y")
	}

	private companion object {
		const val SEARCH_RADIUS = 48
		const val CANDIDATES = 16
		const val SPACING = 4
		const val READ_BELOW = 2
		const val READ_ABOVE = 3
		const val GRID_RADIUS = 6
		const val GRID_ALPHA = 0.45
		const val GRID_PIXELS = 8
		const val PIXEL = 0.00005f

		private val cached = HashMap<Int, List<Pair<Int, Int>>>()

		fun offsets(radius: Int): List<Pair<Int, Int>> = cached.getOrPut(radius) {
			(-radius..radius).flatMap { dx -> (-radius..radius).map { dz -> dx to dz } }
				.filter { (dx, dz) -> dx * dx + dz * dz <= radius * radius }
				.sortedBy { (dx, dz) -> dx * dx + dz * dz }
		}
	}
}
