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

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.control.yawTowards
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.Vanilla
import net.minecraft.util.math.Box
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

internal class DiveProgram(decision: DiveDecision, context: ProgramContext) : ControlProgram {
	private val detour = decision.detour
	private val surface = decision.surface
	private var breathing = decision.breathe && !decision.detour
	private val turning = context.constraints.turning
	private val sprint = context.constraints.waterSprintModes.first()
	private val targetX = decision.aim.x + 0.5
	private val targetY = decision.aim.y + BODY_CENTER
	private val targetZ = decision.aim.z + 0.5
	private val pocketX = (if (detour) decision.step.x else context.body.stance.x) + 0.5
	private val pocketY = decision.step.y.toDouble()
	private val pocketZ = (if (detour) decision.step.z else context.body.stance.z) + 0.5
	private val nodes = context.nodes
	private val world = context.world
	private val current = CurrentSteering(context.world, context.profile)

	override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput {
		if (detour) {
			if (observed.air >= Vanilla.MAX_AIR || reachedPocket(observed)) return breathe(observed)
		} else if (breathing && observed.air < Vanilla.MAX_AIR) return breathe(observed)
		breathing = false
		val dx = targetX - observed.position.x
		val dz = targetZ - observed.position.z
		val dy = targetY - (observed.position.y + BODY_CENTER)
		val shaft = abs(dy) > SHAFT_DEPTH
		val yaw = when {
			hypot(dx, dz) > COLUMN_RADIUS || shaft && hypot(dx, dz) > CENTERED -> current.heading(Math.toDegrees(atan2(dz, dx)) - 90.0, observed)
			shaft -> observed.rotation.yaw
			else -> current.heading(aheadYaw(observed), observed)
		}
		val pitch = (-Math.toDegrees(atan2(dy, maxOf(hypot(dx, dz), MIN_HORIZONTAL)))).coerceIn(-MAX_PITCH, MAX_PITCH)
		val coast = COAST_TICKS * observed.velocity.y
		val falling = dy > 0.0 && current.pullsDown(observed)
		return MovementSimulationInput(
			forward = 1.0,
			sprint = sprint,
			jump = if (observed.swimming) (!surface || shaft) && dy > (if (falling) 0.0 else maxOf(SWIM_MARGIN, coast)) else dy > (if (falling) 0.0 else RISE_WITH_JUMP),
			sneak = (if (observed.swimming) dy < minOf(-SWIM_MARGIN, coast) else if (sprint) dy <= 0.0 && !observed.onGround else dy < -SWIM_MARGIN && !observed.onGround) && !clippedOverDrop(observed),
			rotation = turning.turn(observed, Rotation(yaw, pitch)),
		)
	}

	private fun clippedOverDrop(observed: MovementSimulationState): Boolean {
		val box = observed.boundingBox
		return !world.isSpaceEmpty(underfoot(box)) && world.isSpaceEmpty(underfoot(box.offset(targetX - observed.position.x, 0.0, targetZ - observed.position.z)))
	}

	private fun underfoot(box: Box): Box = Box(
		box.minX + Vanilla.COLLISION_EPSILON, box.minY - Vanilla.STEP_HEIGHT - Vanilla.COLLISION_EPSILON, box.minZ + Vanilla.COLLISION_EPSILON,
		box.maxX - Vanilla.COLLISION_EPSILON, box.minY, box.maxZ - Vanilla.COLLISION_EPSILON,
	)

	private fun aheadYaw(observed: MovementSimulationState): Double {
		val ahead = nodes.firstOrNull { hypot(it.x - observed.position.x, it.z - observed.position.z) > AHEAD_RADIUS } ?: return observed.rotation.yaw
		return yawTowards(ahead, observed)
	}

	private fun reachedPocket(observed: MovementSimulationState): Boolean =
		hypot(pocketX - observed.position.x, pocketZ - observed.position.z) <= POCKET_REACHED && observed.position.y >= pocketY - POCKET_REACHED

	private fun breathe(observed: MovementSimulationState): MovementSimulationInput {
		val dx = pocketX - observed.position.x
		val dz = pocketZ - observed.position.z
		if (hypot(dx, dz) <= POCKET_CENTERING) return MovementSimulationInput(jump = true, rotation = turning.turn(observed, observed.rotation))
		val yaw = Math.toDegrees(atan2(dz, dx)) - 90.0
		return MovementSimulationInput(
			forward = CENTERING_INPUT,
			jump = true,
			rotation = turning.yawTo(observed, yaw),
		)
	}

	private companion object {
		const val BODY_CENTER = 0.3
		const val POCKET_CENTERING = 0.15
		const val POCKET_REACHED = 0.6
		const val CENTERING_INPUT = 0.3
		const val MAX_PITCH = 75.0
		const val MIN_HORIZONTAL = 0.35
		const val RISE_WITH_JUMP = 0.4
		const val SWIM_MARGIN = 0.4
		const val COLUMN_RADIUS = 0.3
		const val AHEAD_RADIUS = 0.75
		const val COAST_TICKS = 4.0
		const val SHAFT_DEPTH = 1.5
		const val CENTERED = 0.05
	}
}
