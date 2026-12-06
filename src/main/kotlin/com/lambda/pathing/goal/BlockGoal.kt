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
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import kotlin.math.abs

class BlockGoal(val pos: BlockPos) : Goal {
	override val description: String get() = "the block at ${pos.toShortString()}"

	private var guessed = false

	override fun SafeContext.candidates(excluded: Set<Stance>): List<Stance> {
		guessed = !AccessStances.loaded(pos, world.chunkManager::isChunkLoaded)
		if (guessed) return listOf(Stance(pos.x, pos.y + 1, pos.z)) - excluded
		return listOfNotNull(AccessStances.clicked(liveView(pos), pos, player.pos)?.takeIf { it !in excluded })
	}

	override fun SafeContext.provisional(target: Stance): Boolean = guessed

	override fun GoalScene.draw() {
		val box = Box(pos).expand(OUTLINE_MARGIN)
		outline(box)
		face(faceToward(box, anchor))
		val standing = grown(STAND_RADIUS)
		disc(anchor, standing)
		ring(anchor, standing)
		val center = box.center
		val closest = Vec3d(anchor.x.coerceIn(box.minX, box.maxX), anchor.y.coerceIn(box.minY, box.maxY), anchor.z.coerceIn(box.minZ, box.maxZ))
		if (closest.distanceTo(anchor) > TETHER_MIN_BLOCKS) tether(anchor.add(0.0, TETHER_LIFT, 0.0), closest)
		val top = Vec3d(center.x, box.maxY, center.z)
		beacon(top)
		label(top)
	}

	private fun faceToward(box: Box, toward: Vec3d): List<Vec3d> {
		val center = box.center
		val dx = toward.x - center.x
		val dy = toward.y - center.y
		val dz = toward.z - center.z
		return when {
			abs(dy) >= abs(dx) && abs(dy) >= abs(dz) -> {
				val y = if (dy > 0) box.maxY else box.minY
				listOf(Vec3d(box.minX, y, box.minZ), Vec3d(box.maxX, y, box.minZ), Vec3d(box.maxX, y, box.maxZ), Vec3d(box.minX, y, box.maxZ))
			}
			abs(dx) >= abs(dz) -> {
				val x = if (dx > 0) box.maxX else box.minX
				listOf(Vec3d(x, box.minY, box.minZ), Vec3d(x, box.maxY, box.minZ), Vec3d(x, box.maxY, box.maxZ), Vec3d(x, box.minY, box.maxZ))
			}
			else -> {
				val z = if (dz > 0) box.maxZ else box.minZ
				listOf(Vec3d(box.minX, box.minY, z), Vec3d(box.maxX, box.minY, z), Vec3d(box.maxX, box.maxY, z), Vec3d(box.minX, box.maxY, z))
			}
		}
	}

	private companion object {
		const val OUTLINE_MARGIN = 0.004
		const val STAND_RADIUS = 0.22
		const val TETHER_MIN_BLOCKS = 0.3
		const val TETHER_LIFT = 0.05
	}
}
