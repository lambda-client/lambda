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

package com.lambda.pathing.movement.families.water

import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.physics.SimulationEnvironment
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.physics.WaterContact
import com.lambda.pathing.physics.waterAcceleration
import net.minecraft.util.math.MathHelper
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

internal class CurrentSteering(private val world: SimulationEnvironment, private val profile: PlayerPhysicsProfile) {
	private val contact = WaterContact()

	fun pullsDown(observed: MovementSimulationState): Boolean {
		val water = contact.measure(world, observed.boundingBox, observed.velocity)
		return water.pushed && water.push.y < 0.0
	}

	fun heading(courseYaw: Double, observed: MovementSimulationState): Double {
		val water = contact.measure(world, observed.boundingBox, observed.velocity)
		if (!water.pushed) return courseYaw
		val reach = (waterAcceleration(profile, observed.onGround, observed.isSprinting) * Vanilla.INPUT_DAMPING).toDouble()
		return crab(courseYaw, water.push.x, water.push.z, reach)
	}

	companion object {
		private const val NO_SIDE_PUSH = 1.0e-9

		fun crab(courseYaw: Double, pushX: Double, pushZ: Double, reach: Double): Double {
			val radians = Math.toRadians(courseYaw)
			val courseX = -sin(radians)
			val courseZ = cos(radians)
			val along = pushX * courseX + pushZ * courseZ
			val sideX = pushX - along * courseX
			val sideZ = pushZ - along * courseZ
			val side = hypot(sideX, sideZ)
			if (side < NO_SIDE_PUSH || reach <= 0.0) return courseYaw
			val headX: Double
			val headZ: Double
			if (side >= reach) {
				headX = -sideX / side
				headZ = -sideZ / side
			} else {
				val forward = sqrt(1.0 - (side / reach) * (side / reach))
				headX = -sideX / reach + forward * courseX
				headZ = -sideZ / reach + forward * courseZ
			}
			val yaw = Math.toDegrees(atan2(headZ, headX)) - 90.0
			return courseYaw + MathHelper.wrapDegrees(yaw - courseYaw)
		}
	}
}
