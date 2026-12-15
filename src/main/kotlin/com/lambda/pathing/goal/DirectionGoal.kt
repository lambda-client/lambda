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
import com.lambda.pathing.goal.ColumnStances.heights
import com.lambda.pathing.goal.ColumnStances.loaded
import com.lambda.pathing.goal.GoalScene.Companion.scaleAlpha
import net.minecraft.client.MinecraftClient
import net.minecraft.util.math.MathHelper
import net.minecraft.util.math.Vec3d
import kotlin.math.abs
import kotlin.math.floor

class DirectionGoal(private val origin: Vec3d, val yaw: Float, val distance: Int? = null) : Goal {
	private val direction = Heading.direction(yaw).let { (x, z) -> Vec3d(x, 0.0, z) }

	override var heading: Heading? = null
		private set

	override val description: String get() {
		val bearing = "yaw ${"%.0f".format(MathHelper.wrapDegrees(yaw))}"
		return distance?.let { "a point $it blocks out at $bearing" } ?: "the horizon at $bearing"
	}

	override val endless: Boolean get() = distance == null

	private fun pointAt(blocks: Double): Pair<Int, Int> =
		floor(origin.x + direction.x * blocks).toInt() to floor(origin.z + direction.z * blocks).toInt()

	private fun alongOf(x: Double, z: Double): Double = (x - origin.x) * direction.x + (z - origin.z) * direction.z

	private fun SafeContext.farthest(): Double {
		val ahead = alongOf(player.x, player.z) + (MinecraftClient.getInstance().options.clampedViewDistance - LOAD_MARGIN_CHUNKS) * 16.0
		return distance?.let { minOf(it.toDouble(), ahead) } ?: ahead
	}

	override fun SafeContext.candidates(excluded: Set<Stance>): List<Stance> {
		val preferred = Stance.of(player.pos, player.isOnGround).y
		if (distance == null) return listOfNotNull(farAway(preferred)?.takeIf { it !in excluded })
		val nearest = alongOf(player.x, player.z) + MIN_AHEAD
		var blocks = farthest()
		while (blocks >= nearest) {
			val (x, z) = pointAt(blocks)
			if (loaded(x, z)) {
				val found = heights(x, z).sortedBy { abs(it - preferred) }.map { Stance(x, it, z) }.filter { it !in excluded }.take(CANDIDATES)
				if (found.isNotEmpty()) return found
			}
			blocks -= STEP_BACK
		}
		return emptyList()
	}

	private fun SafeContext.farAway(y: Int): Stance? {
		val here = alongOf(player.x, player.z)
		var blocks = here + ENDLESS_BLOCKS
		while (blocks >= here + MIN_AHEAD) {
			val (x, z) = pointAt(blocks)
			if (world.worldBorder.contains(x + 0.5, z + 0.5)) {
				heading = Heading(origin.x, origin.z, direction.x, direction.z, alongOf(x + 0.5, z + 0.5))
				return Stance(x, y, z)
			}
			blocks = if (blocks - here > BORDER_STEP_BACK * 2) here + (blocks - here) / 2 else blocks - BORDER_STEP_BACK
		}
		return null
	}

	override fun SafeContext.provisional(target: Stance): Boolean {
		if (distance == null) return false
		val further = alongOf(target.x + 0.5, target.z + 0.5) + RETARGET_AHEAD
		if (further > farthest()) return false
		val (x, z) = pointAt(further)
		return loaded(x, z)
	}

	override fun GoalScene.draw() {
		val from = player
		if (from != null) {
			val side = Vec3d(-direction.z, 0.0, direction.x)
			val travel = (seconds * CHEVRON_SPEED) % CHEVRON_SPACING
			for (index in 0 until CHEVRONS) {
				val along = CHEVRON_START + index * CHEVRON_SPACING + travel
				val tip = from.add(direction.multiply(along)).add(0.0, GoalScene.GROUND_Y + CHEVRON_LIFT, 0.0)
				val back = tip.subtract(direction.multiply(CHEVRON_DEPTH))
				val fadeIn = ((along - CHEVRON_START) / CHEVRON_SPACING).coerceIn(0.0, 1.0)
				val fadeOut = 1.0 - (along - CHEVRON_START) / (CHEVRONS * CHEVRON_SPACING)
				val color = base.scaleAlpha(CHEVRON_ALPHA * grow * fadeIn * fadeOut)
				line(listOf(back.add(side.multiply(CHEVRON_HALF_WIDTH)), tip, back.subtract(side.multiply(CHEVRON_HALF_WIDTH))), { color }, ringWidth * CHEVRON_WIDTHS)
			}
		}
		if (distance == null) return
		marker(anchor)
		beacon(anchor)
		label(anchor)
	}

	private companion object {
		const val MIN_AHEAD = 4.0
		const val ENDLESS_BLOCKS = 100_000.0
		const val BORDER_STEP_BACK = 64.0
		const val STEP_BACK = 4.0
		const val RETARGET_AHEAD = 24.0
		const val LOAD_MARGIN_CHUNKS = 2
		const val CANDIDATES = 4
		const val CHEVRONS = 4
		const val CHEVRON_START = 1.2
		const val CHEVRON_SPACING = 1.1
		const val CHEVRON_SPEED = 1.2
		const val CHEVRON_DEPTH = 0.3
		const val CHEVRON_HALF_WIDTH = 0.28
		const val CHEVRON_LIFT = 0.02
		const val CHEVRON_ALPHA = 0.8
		const val CHEVRON_WIDTHS = 0.7f
	}
}
