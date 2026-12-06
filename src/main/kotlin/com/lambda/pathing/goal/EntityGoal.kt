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

import com.lambda.Lambda.mc
import com.lambda.context.SafeContext
import com.lambda.pathing.core.Stance
import com.lambda.util.extension.tickDelta
import net.minecraft.entity.Entity
import net.minecraft.util.math.Vec3d

class EntityGoal(override val description: String, private val select: SafeContext.() -> Entity?, val closeEnough: Double = CLOSE_ENOUGH) : Goal {
	var entity: Entity? = null
		private set

	override val moves: Boolean get() = true

	override fun SafeContext.candidates(excluded: Set<Stance>): List<Stance> {
		val found = select() ?: return emptyList<Stance>().also { entity = null }
		entity = found
		return listOf(Stance.of(found.pos, found.isOnGround))
	}

	override fun SafeContext.satisfied(): Boolean {
		val found = select() ?: return false
		entity = found
		return player.squaredDistanceTo(found.pos) <= closeEnough * closeEnough
	}

	override fun GoalScene.draw() {
		val followed = entity?.takeIf { it.isAlive }
		if (followed == null) {
			marker(anchor)
			label(anchor)
			return
		}
		val at = followed.getLerpedPos(mc.tickDelta.toFloat())
		val feet = Vec3d(at.x, at.y + GoalScene.GROUND_Y, at.z)
		val radius = grown(followed.width * WIDTH_SCALE + RADIUS_MARGIN)
		disc(feet, radius)
		ring(feet, radius)
		ripples(feet, radius)
		label(feet.add(0.0, followed.height - LABEL_DROP, 0.0))
	}

	private companion object {
		const val CLOSE_ENOUGH = 2.5
		const val WIDTH_SCALE = 0.75
		const val RADIUS_MARGIN = 0.15
		const val LABEL_DROP = 0.6
	}
}
