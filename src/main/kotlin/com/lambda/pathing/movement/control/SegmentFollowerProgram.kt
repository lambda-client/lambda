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
import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.alongEdge
import com.lambda.pathing.core.horizontalDistance
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.LaunchTrigger
import com.lambda.pathing.movement.launch.AirPlan
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import kotlin.math.abs

private const val EASE_TURN_DEGREES = 50.0

private const val VIA_RELEASE_LEAD = 0.45

internal class SegmentFollowerProgram(
	nodes: List<HorizontalPoint>,
	private val sprint: Boolean,
	private val lookAheadNodes: Int,
	private val launch: LaunchTrigger?,
	private val turning: Turning,
	private val easeTurns: Boolean = false,
	private val holdTicks: Int = Int.MAX_VALUE,
	private val airPlan: AirPlan? = null,
	private val holdJumpInFlight: Boolean = false,
	private var via: HorizontalPoint? = null,
) : ControlProgram {
	private var airborneTicks = 0
	private val pursuit = PursuitTracker(nodes)
	private val origin = nodes.first()

	override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput {
		pursuit.advance(observed)
		via = via?.takeIf { alongEdge(origin, it, observed.position.x, observed.position.z) < horizontalDistance(origin, it) - VIA_RELEASE_LEAD }

		val desiredYaw = yawTowards(via ?: pursuit.target(lookAheadNodes), observed)
		val yawError = Rotation.wrap(desiredYaw - observed.rotation.yaw)
		val rotation = turning.yawTo(observed, desiredYaw)
		val turningAway = easeTurns && abs(yawError) > EASE_TURN_DEGREES
		val jump = !(turningAway && launch?.hasFired == false) && launch?.press(observed) == true

		val flying = jump || (launch?.hasFired == true && !observed.onGround)
		val jumpKey = jump || (holdJumpInFlight && flying)
		if (flying) airborneTicks++ else airborneTicks = 0
		val coasting = flying && airborneTicks > holdTicks

		val steered = if (via == null && flying && !observed.onGround) airPlan?.steer(observed, rotation.yaw, airborneTicks) else null

		return MovementSimulationInput(
			forward = when {
				steered != null -> steered.forward
				coasting -> 0.0
				turningAway -> 0.0
				else -> 1.0
			},
			strafe = steered?.strafe ?: 0.0,
			sprint = sprint,
			jump = jumpKey,
			rotation = rotation,
		)
	}
}
