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

import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.entity.attribute.EntityAttributes
import net.minecraft.entity.effect.StatusEffects
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.MathHelper
import kotlin.math.floor

fun ClientPlayerEntity.fallLimits(acceptedDamage: Int, roundsUp: Boolean = false): FallLimits {
	if (abilities.allowFlying || hasStatusEffect(StatusEffects.SLOW_FALLING)) return FallLimits.IMMUNE
	return FallLimits(
		acceptedDamage = acceptedDamage,
		safeFallDistance = getAttributeValue(EntityAttributes.SAFE_FALL_DISTANCE),
		fallDamageMultiplier = getAttributeValue(EntityAttributes.FALL_DAMAGE_MULTIPLIER),
		roundsUp = roundsUp,
	)
}

data class FallRule(val distanceScale: Double, val damagePerDistance: Double, val tramples: Boolean = false, val addedDistance: Double = 0.0) {
	val cushions: Boolean get() = addedDistance <= 0.0 && (distanceScale < NORMAL.distanceScale || damagePerDistance < NORMAL.damagePerDistance)

	companion object {
		val NORMAL = FallRule(1.0, 1.0)

		val HAY = FallRule(1.0, 0.2F.toDouble())

		val BED = FallRule(0.5, 1.0)

		val NONE = FallRule(1.0, 0.0)

		val FARMLAND = FallRule(1.0, 1.0, tramples = true)

		val STALAGMITE = FallRule(1.0, 2.0, addedDistance = 2.5)

		const val TRAMPLE_FALL_DISTANCE = 0.5
	}
}

const val FALL_DISTANCE_TOLERANCE = 1.0E-3

fun SimulationEnvironment.landingRule(state: MovementSimulationState): FallRule {
	val below = MathHelper.floor(state.position.y - LANDING_PROBE_DEPTH)
	val support = state.supportingBlockPos
	val pos = when {
		support == null -> BlockPos(MathHelper.floor(state.position.x), below, MathHelper.floor(state.position.z))
		isFenceLike(support) -> support
		else -> BlockPos(support.x, below, support.z)
	}
	return try {
		fallRule(pos)
	} catch (_: SimulationEnvironmentException) {
		FallRule.NORMAL
	}
}

private const val LANDING_PROBE_DEPTH = Vanilla.LANDING_POS_OFFSET.toDouble()

data class FallLimits(
	val acceptedDamage: Int = 0,
	val safeFallDistance: Double = DEFAULT_SAFE_FALL_DISTANCE,
	val fallDamageMultiplier: Double = 1.0,
	val roundsUp: Boolean = false,
) {
	init {
		require(acceptedDamage >= 0 && safeFallDistance >= 0.0 && fallDamageMultiplier >= 0.0)
	}

	fun maxFallOnto(rule: FallRule): Double {
		val perDistance = rule.damagePerDistance * fallDamageMultiplier
		if (perDistance <= 0.0) return Double.POSITIVE_INFINITY
		if (roundsUp) return (safeFallDistance + acceptedDamage / perDistance - rule.addedDistance) / rule.distanceScale - FALL_DISTANCE_TOLERANCE
		return (safeFallDistance + (acceptedDamage + 1) / perDistance - Vanilla.UNSAFE_FALL_EPSILON - rule.addedDistance) / rule.distanceScale - FALL_DISTANCE_TOLERANCE
	}

	val maxSafeFallDistance: Double get() = maxFallOnto(FallRule.NORMAL)

	companion object {
		const val DEFAULT_SAFE_FALL_DISTANCE = Vanilla.SAFE_FALL_DISTANCE

		val IMMUNE = FallLimits(fallDamageMultiplier = 0.0)

		fun acceptingFallsOf(distance: Double): FallLimits =
			if (distance.isInfinite()) IMMUNE
			else FallLimits(acceptedDamage = floor(distance + Vanilla.UNSAFE_FALL_EPSILON - DEFAULT_SAFE_FALL_DISTANCE).toInt().coerceAtLeast(0))

	}
}
