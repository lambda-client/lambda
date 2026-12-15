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

package com.lambda.pathing.movement.families.walk

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.MovementKeys
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.launch.BallisticProfile
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.canStandAt
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

internal class GroundReach(
	private val view: CoarseVoxelView,
	private val state: MovementSimulationState,
	private val stance: Stance,
	private val lowest: Int,
	private val maxYawPerFrame: Double,
) {
	class Reach(val supported: Int, val blocked: Int, val judged: Boolean) {
		fun hitsWall(ticks: Int): Boolean = judged && blocked <= ticks && blocked <= supported + 1
	}

	private val usable: Boolean = state.onGround && !state.touchingWater

	fun along(yaw: Double, keys: MovementKeys, sprint: Boolean, ticks: Int): Reach {
		if (!usable) return UNJUDGED
		val profile = BallisticProfile.VANILLA
		val length = hypot(keys.forward, keys.strafe)
		if (length == 0.0) return UNJUDGED
		val scale = if (length > 1.0) 1.0 / length else 1.0
		val acceleration = profile.groundAcceleration(sprint && keys.forward > 0.0)
		val friction = profile.groundFriction
		var x = state.position.x
		var z = state.position.z
		var vx = state.velocity.x
		var vz = state.velocity.z
		var facing = state.rotation.yaw
		for (tick in 1..ticks) {
			facing += Rotation.wrap(yaw - facing).coerceIn(-maxYawPerFrame, maxYawPerFrame)
			val radians = Math.toRadians(facing)
			val strafe = keys.strafe * scale * acceleration
			val forward = keys.forward * scale * acceleration
			vx += strafe * cos(radians) - forward * sin(radians)
			vz += forward * cos(radians) + strafe * sin(radians)
			x += vx
			z += vz
			vx *= friction
			vz *= friction
			if (walled(x, z)) return Reach(tick - 1, tick, judged = true)
			when (cellsUnder(x, z)) {
				Footing.LEVEL -> {}
				Footing.DESCENT, Footing.UNKNOWN -> return UNJUDGED
				Footing.NONE -> return Reach(tick - 1, Int.MAX_VALUE, judged = true)
			}
		}
		return Reach(ticks, Int.MAX_VALUE, judged = true)
	}

	private enum class Footing { LEVEL, DESCENT, UNKNOWN, NONE }

	private fun cellsUnder(x: Double, z: Double): Footing {
		var result = Footing.NONE
		forEachCell(x, z) { cx, cz ->
			if (!view.isKnown(cx, stance.y - 1, cz) || !view.isKnown(cx, stance.y, cz)) return Footing.UNKNOWN
			if (view.canStandAt(cx, stance.y, cz)) result = Footing.LEVEL
			else if (result == Footing.NONE && (lowest until stance.y).any { y -> view.canStandAt(cx, y, cz) }) result = Footing.DESCENT
		}
		return result
	}

	private fun walled(x: Double, z: Double): Boolean {
		forEachCell(x, z) { cx, cz ->
			if (!view.voxel(cx, stance.y + 1, cz).centerPassable) return true
			val feet = view.voxel(cx, stance.y, cz)
			if (!feet.centerPassable && (view.standingSurface(cx, stance.y, cz) ?: Double.POSITIVE_INFINITY) > STEP) return true
		}
		return false
	}

	private inline fun forEachCell(x: Double, z: Double, visit: (Int, Int) -> Unit) {
		val minX = floor(x - HALF).toInt()
		val maxX = floor(x + HALF).toInt()
		val minZ = floor(z - HALF).toInt()
		val maxZ = floor(z + HALF).toInt()
		for (cx in minX..maxX) for (cz in minZ..maxZ) visit(cx, cz)
	}

	companion object {
		private val UNJUDGED = Reach(Int.MAX_VALUE, Int.MAX_VALUE, judged = false)

		private const val HALF = Vanilla.PLAYER_HALF_WIDTH - 1.0E-3

		private const val STEP = Vanilla.STEP_HEIGHT.toDouble()

		fun lowestAlong(chain: List<Stance>, from: Stance): Int = minOf(from.y, chain.minOfOrNull { it.y } ?: from.y)
	}
}
