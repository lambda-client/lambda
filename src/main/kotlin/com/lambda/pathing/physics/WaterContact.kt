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

package com.lambda.pathing.physics

import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.MathHelper
import net.minecraft.util.math.Vec3d
import kotlin.math.abs

internal class WaterContact {
	var depth = 0.0
		private set
	var touching = false
		private set
	var pushed = false
		private set
	var push: Vec3d = Vec3d.ZERO
		private set

	private val cell = BlockPos.Mutable()

	fun measure(environment: SimulationEnvironment, box: Box, velocity: Vec3d): WaterContact {
		depth = 0.0
		touching = false
		pushed = false
		push = Vec3d.ZERO
		val bottom = box.minY + Vanilla.FLUID_BOX_CONTRACTION
		val x0 = MathHelper.floor(box.minX + Vanilla.FLUID_BOX_CONTRACTION)
		val x1 = MathHelper.ceil(box.maxX - Vanilla.FLUID_BOX_CONTRACTION)
		val y0 = MathHelper.floor(bottom)
		val y1 = MathHelper.ceil(box.maxY - Vanilla.FLUID_BOX_CONTRACTION)
		val z0 = MathHelper.floor(box.minZ + Vanilla.FLUID_BOX_CONTRACTION)
		val z1 = MathHelper.ceil(box.maxZ - Vanilla.FLUID_BOX_CONTRACTION)
		if (!environment.mayContainWater(x0, y0, z0, x1 - 1, y1 - 1, z1 - 1)) return this

		var deepest = 0.0
		var sum = Vec3d.ZERO
		var cells = 0
		for (x in x0 until x1) {
			for (y in y0 until y1) {
				for (z in z0 until z1) {
					val water = environment.water(cell.set(x, y, z)) ?: continue
					val surface = (y + water.height).toDouble()
					if (surface < bottom) continue
					touching = true
					deepest = maxOf(surface - bottom, deepest)
					sum = sum.add(if (deepest < Vanilla.SHALLOW_PUSH_DEPTH) water.flow.multiply(deepest) else water.flow)
					cells++
				}
			}
		}
		if (sum.length() > 0.0) {
			if (cells > 0) sum = sum.multiply(1.0 / cells)
			sum = sum.multiply(Vanilla.WATER_PUSH_SPEED)
			if (abs(velocity.x) < Vanilla.WATER_MIN_PUSH_SPEED && abs(velocity.z) < Vanilla.WATER_MIN_PUSH_SPEED && sum.length() < Vanilla.WATER_MIN_PUSH) {
				sum = sum.normalize().multiply(Vanilla.WATER_MIN_PUSH)
			}
			push = sum
			pushed = true
		}
		depth = deepest
		return this
	}
}

internal fun movementSpeed(profile: PlayerPhysicsProfile, sprinting: Boolean): Float =
	(if (sprinting) profile.movementSpeed * Vanilla.SPRINT_SPEED_MULTIPLIER else profile.movementSpeed).toFloat()

internal fun waterAcceleration(profile: PlayerPhysicsProfile, onGround: Boolean, sprinting: Boolean): Float {
	var acceleration = Vanilla.WATER_ACCELERATION
	var efficiency = profile.waterMovementEfficiency.toFloat()
	if (!onGround) efficiency *= Vanilla.AIRBORNE_WATER_EFFICIENCY
	if (efficiency > 0.0F) acceleration += (movementSpeed(profile, sprinting) - acceleration) * efficiency
	return acceleration
}

internal fun inCurrent(environment: SimulationEnvironment, state: MovementSimulationState): Boolean {
	if (!state.touchingWater) return false
	val water = WaterContact().measure(environment, state.boundingBox, state.velocity)
	return water.pushed && (water.push.x != 0.0 || water.push.z != 0.0)
}
