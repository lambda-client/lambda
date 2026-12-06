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
import com.lambda.pathing.find.AccessStances
import com.lambda.pathing.find.AccessStances.liveView
import com.lambda.pathing.goal.GoalScene.Companion.scaleAlpha
import com.lambda.pathing.world.Footing
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import kotlin.math.ceil

class NearGoal(val center: BlockPos, val radius: Double) : Goal {
	override val description: String get() = "within ${"%.1f".format(radius)} blocks of ${center.toShortString()}"

	private val point: Vec3d get() = Vec3d(center.x + 0.5, center.y.toDouble(), center.z + 0.5)

	private var guessed = false

	override fun SafeContext.satisfied(): Boolean = player.isOnGround && player.pos.squaredDistanceTo(point) <= radius * radius

	override fun SafeContext.candidates(excluded: Set<Stance>): List<Stance> {
		guessed = !AccessStances.loaded(center, world.chunkManager::isChunkLoaded)
		if (guessed) return listOf(Stance(center.x, center.y, center.z)) - excluded
		val reach = ceil(radius).toInt()
		val view = liveView(center, reach + 1, reach + 1, reach + 2)
		val inside = ArrayList<Stance>()
		for (dx in -reach..reach) for (dy in -reach..reach) for (dz in -reach..reach) {
			val stance = Stance(center.x + dx, center.y + dy, center.z + dz)
			if (Vec3d(stance.x + 0.5, stance.y.toDouble(), stance.z + 0.5).squaredDistanceTo(point) <= radius * radius) inside += stance
		}
		return inside.asSequence()
			.sortedBy { player.pos.squaredDistanceTo(it.x + 0.5, it.y.toDouble(), it.z + 0.5) }
			.filter { it !in excluded && Footing.standsAt(view, it) }
			.spread(CANDIDATES, SPACING)
	}

	override fun SafeContext.provisional(target: Stance): Boolean = guessed

	override fun GoalScene.draw() {
		val middle = point.add(0.0, SPHERE_LIFT, 0.0)
		val shown = grown(radius)
		val shell = base.scaleAlpha(SHELL_ALPHA * grow)
		val width = ringWidth * SHELL_WIDTHS
		ring(middle, shown, shell, width, glowing = false)
		ring(middle, shown, shell, width, glowing = false, axis = Direction.Axis.X)
		ring(middle, shown, shell, width, glowing = false, axis = Direction.Axis.Z)
		ring(middle, grown(CENTER_RADIUS), color, width)
		marker(anchor, STAND_RADIUS)
		label(middle)
	}

	private companion object {
		const val CANDIDATES = 12
		const val SPACING = 2
		const val SPHERE_LIFT = 0.5
		const val SHELL_ALPHA = 0.55
		const val SHELL_WIDTHS = 0.6f
		const val CENTER_RADIUS = 0.1
		const val STAND_RADIUS = 0.3
	}
}
