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

package com.lambda.pathing.movement.control

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.DEGENERATE_LENGTH
import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.alongEdge
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.launch.BallisticProfile
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

internal const val LIP_LOOKAHEAD_MARGIN = 0.05

internal const val CREEP_TAP_SPEED = 0.06

internal val GROUND_COAST_PER_SPEED = BallisticProfile.VANILLA.coastDistancePerSpeed

private const val AIRBORNE_STRAFE_DEADBAND = 0.08

private const val HOVER_CENTERING = 0.08

private const val HOVER_COAST_TICKS = 5.0

private const val HOVER_INPUT = 0.3

private const val HOLD_CENTERING = 0.1

private const val HOLD_COAST_TICKS = 4.0

internal fun lateralOffset(
	takeoff: HorizontalPoint,
	aim: HorizontalPoint,
	observed: MovementSimulationState,
): Double {
	val dx = aim.x - takeoff.x
	val dz = aim.z - takeoff.z
	val length = hypot(dx, dz)
	if (length <= DEGENERATE_LENGTH) return 0.0
	val px = observed.position.x - takeoff.x
	val pz = observed.position.z - takeoff.z
	return (dx * pz - dz * px) / length
}

internal fun airborneStrafe(
	takeoff: HorizontalPoint,
	aim: HorizontalPoint,
	observed: MovementSimulationState,
): Double {
	val offset = lateralOffset(takeoff, aim, observed)
	if (abs(offset) < AIRBORNE_STRAFE_DEADBAND) return 0.0
	return if (offset > 0.0) 1.0 else -1.0
}

internal fun yawTowards(target: HorizontalPoint, observed: MovementSimulationState): Double =
	Math.toDegrees(atan2(target.z - observed.position.z, target.x - observed.position.x)) - 90.0

internal fun brakeToStop(heldYaw: Double, turning: Turning) =
	ControlProgram { _, observed -> MovementSimulationInput(rotation = turning.turn(observed, Rotation(heldYaw, observed.rotation.pitch))) }

internal fun treadWater(heldYaw: Double, turning: Turning) =
	ControlProgram { _, observed -> MovementSimulationInput(jump = observed.touchingWater, rotation = turning.turn(observed, Rotation(heldYaw, observed.rotation.pitch))) }

internal fun holdInCurrent(center: HorizontalPoint, heldYaw: Double, turning: Turning) = ControlProgram { _, observed ->
	val rotation = turning.turn(observed, Rotation(heldYaw, observed.rotation.pitch))
	holdInput(center, observed, rotation)
}

internal fun holdInput(center: HorizontalPoint, observed: MovementSimulationState, rotation: Rotation): MovementSimulationInput {
	val offsetX = center.x - (observed.position.x + observed.velocity.x * HOLD_COAST_TICKS)
	val offsetZ = center.z - (observed.position.z + observed.velocity.z * HOLD_COAST_TICKS)
	val distance = hypot(offsetX, offsetZ)
	val jump = observed.touchingWater && (!observed.onGround || observed.eyeInWater)
	if (distance <= HOLD_CENTERING) return MovementSimulationInput(jump = jump, rotation = rotation)
	val radians = Math.toRadians(rotation.yaw)
	val towardX = offsetX / distance
	val towardZ = offsetZ / distance
	return MovementSimulationInput(
		forward = towardZ * cos(radians) - towardX * sin(radians),
		strafe = towardX * cos(radians) + towardZ * sin(radians),
		jump = jump,
		rotation = rotation,
	)
}

internal fun hover(center: HorizontalPoint, depth: Double, turning: Turning) = ControlProgram { _, observed ->
	val jump = observed.position.y + observed.velocity.y * HOVER_COAST_TICKS < depth
	val offsetX = center.x - (observed.position.x + observed.velocity.x * HOVER_COAST_TICKS)
	val offsetZ = center.z - (observed.position.z + observed.velocity.z * HOVER_COAST_TICKS)
	if (observed.swimming || hypot(offsetX, offsetZ) <= HOVER_CENTERING) {
		MovementSimulationInput(jump = jump, rotation = turning.turn(observed, Rotation(observed.rotation.yaw, 0.0)))
	} else {
		val aim = HorizontalPoint(observed.position.x + offsetX, observed.position.y, observed.position.z + offsetZ)
		MovementSimulationInput(forward = HOVER_INPUT, jump = jump, rotation = turning.turn(observed, Rotation(yawTowards(aim, observed), 0.0)))
	}
}

internal fun rotationToward(aim: HorizontalPoint, observed: MovementSimulationState, turning: Turning): Rotation =
	turning.yawTo(observed, yawTowards(aim, observed))

internal fun reachesLip(
	takeoff: HorizontalPoint,
	aim: HorizontalPoint,
	observed: MovementSimulationState,
	along: Double,
	lipAlong: Double,
): Boolean {
	val nextAlong = alongEdge(
		takeoff, aim,
		observed.position.x + observed.velocity.x,
		observed.position.z + observed.velocity.z,
	)
	val reach = (nextAlong - along).coerceAtLeast(0.0)
	return lipAlong - along <= reach + LIP_LOOKAHEAD_MARGIN
}

internal class PursuitTracker(val nodes: List<HorizontalPoint>) {
	var progressIndex = 0
		private set

	fun advance(observed: MovementSimulationState) {
		val limit = minOf(nodes.lastIndex, progressIndex + MAX_PROGRESS_ADVANCE)
		var best = progressIndex
		var bestSquared = distanceSquared(nodes[progressIndex], observed)
		for (index in progressIndex + 1..limit) {
			val squared = distanceSquared(nodes[index], observed)
			if (squared < bestSquared) {
				bestSquared = squared
				best = index
			}
		}
		progressIndex = best
	}

	fun target(lookAheadNodes: Int): HorizontalPoint =
		nodes[minOf(nodes.lastIndex, progressIndex + lookAheadNodes)]

	private fun distanceSquared(node: HorizontalPoint, observed: MovementSimulationState): Double {
		val dx = node.x - observed.position.x
		val dz = node.z - observed.position.z
		return dx * dx + dz * dz
	}

	companion object {

		internal const val DEFAULT_LOOK_AHEAD_NODES = 1
	}
}

private const val MAX_PROGRESS_ADVANCE = 2
