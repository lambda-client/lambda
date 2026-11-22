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

package com.lambda.pathing.session

import com.lambda.context.SafeContext
import com.lambda.interaction.managers.rotating.Rotation
import com.lambda.interaction.managers.rotating.RotationManager
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.search.PublishedPath
import com.lambda.pathing.session.PathingSession.Companion.ALIGNMENT_INPUT
import com.lambda.pathing.session.PathingSession.Companion.PATHING_SOURCE
import com.lambda.pathing.session.PathingSession.State
import com.lambda.util.CommunicationUtils.warn
import com.lambda.util.player.MovementUtils.moveYaw
import kotlin.math.abs
import kotlin.math.ceil

internal class AlignmentController(private val walk: PathingSession) {
	var pendingPath: PublishedPath? = null
		private set

	var planningYaw: Double? = null

	private var settleTicks = 0
	private var fallingTicks = 0
	private var alignmentTicks = 0
	private var settleSpeed = Double.POSITIVE_INFINITY
	private var restSample: MovementSimulationState? = null
	private var previousRestSample: MovementSimulationState? = null
	private var restSampleAge = Int.MIN_VALUE

	fun beginSettling() {
		settleTicks = 0
		fallingTicks = 0
		settleSpeed = Double.POSITIVE_INFINITY
	}

	fun beginAligning(path: PublishedPath) {
		pendingPath = path
		alignmentTicks = 0
	}

	fun installed() {
		planningYaw = null
		pendingPath = null
		alignmentTicks = 0
	}

	fun reset() {
		installed()
		settleTicks = 0
	}

	fun SafeContext.settle() {
		if (with(walk) { afloat() }) return with(walk.launcher) { capturePlan() }
		if (atRest()) return with(walk) { startAtRest() }
		val falling = with(walk) { airborne() }
		if (falling && (player.velocity.y < 0.0 || ++fallingTicks <= MAX_FALLING_TICKS)) return
		if (!falling && !slowing() && ++settleTicks > MAX_SETTLE_TICKS || fallingTicks > MAX_FALLING_TICKS) {
			with(walk) {
				fail(
					"could not settle to a stable start (%.3f b/t, ground %s, water %s after %d ticks)".format(
						player.velocity.horizontalLength(), player.isOnGround, player.isTouchingWater, settleTicks,
					)
				)
			}
		}
	}

	private fun SafeContext.slowing(): Boolean {
		val speed = player.velocity.horizontalLength()
		return (speed < settleSpeed).also { settleSpeed = speed }
	}

	private val alignmentLimit: Int
		get() = MAX_ALIGNMENT_TICKS + ceil(HALF_TURN_DEGREES / walk.request.rotationConfig.turnSpeed.coerceAtLeast(MIN_TURN_DEGREES_PER_TICK)).toInt()

	fun holdPlanningYaw() {
		walk.face(planningYaw ?: return)
	}

	fun SafeContext.align() {
		val path = pendingPath ?: return with(walk) { fail("lost the certified plan while aligning") }
		val positionDrift = startDrift(path)
		if (positionDrift > START_DRIFT_TOLERANCE) {
			return with(walk) { recoverOrFail("moved %.2f blocks while aligning to the plan".format(positionDrift)) }
		}

		walk.faceStart(path.plan)
		val yawDrift = launchLookError(path)
		if (yawDrift <= FIRST_FRAME_LOOK_EPSILON && atRest()) {
			with(walk.admission) { install(path) }
			return
		}

		walk.state = State.Aligning(walk.leg + 1, yawDrift)
		if (++alignmentTicks > alignmentLimit) {
			warn(
				"Installing with %.2f° of launch look error; the rotation could not settle exactly."
					.format(yawDrift),
				PATHING_SOURCE,
			)
			with(walk.admission) { install(path) }
		}
	}

	fun SafeContext.realignBeforeLaunch(current: PublishedPath): Boolean {
		val yawError = launchLookError(current)
		if (yawError > FIRST_FRAME_LOOK_EPSILON && alignmentTicks <= alignmentLimit) {
			walk.faceStart(current.plan)
			walk.tickInput = ALIGNMENT_INPUT
			if (++alignmentTicks > alignmentLimit) {
				warn(
					"Replaying with %.2f° of launch look error; the rotation could not settle exactly."
						.format(yawError),
					PATHING_SOURCE,
				)
			}
			return true
		}
		return false
	}

	fun SafeContext.startDrift(path: PublishedPath): Double = player.pos.distanceTo(path.plan.initialState.position)

	fun SafeContext.launchLookError(path: PublishedPath): Double {
		val start = path.plan.initialState.rotation
		val yaw = abs(Rotation.wrap(player.moveYaw - start.yaw))
		return if (path.plan.usesBlocks) maxOf(yaw, abs(RotationManager.serverRotation.pitch - start.pitch)) else yaw
	}

	fun SafeContext.atRest(): Boolean {
		val age = player.age
		if (age != restSampleAge) {
			previousRestSample = restSample.takeIf { restSampleAge == age - 1 }
			restSample = MovementSimulationState.from(player)
			restSampleAge = age
		}
		val current = restSample ?: return false
		val previous = previousRestSample ?: return false
		return current.velocity.horizontalLength() <= SETTLED_SPEED && current.onGround && current.restsLike(previous)
	}

	private fun MovementSimulationState.restsLike(other: MovementSimulationState): Boolean =
		position == other.position && velocity == other.velocity && boundingBox == other.boundingBox &&
				onGround == other.onGround && horizontalCollision == other.horizontalCollision &&
				verticalCollision == other.verticalCollision && collidedSoftly == other.collidedSoftly &&
				isSprinting == other.isSprinting && isSneaking == other.isSneaking &&
				jumpingCooldown == other.jumpingCooldown && supportingBlockPos == other.supportingBlockPos

	companion object {
		const val START_DRIFT_TOLERANCE = 0.35

		const val FIRST_FRAME_LOOK_EPSILON = 2.5e-4

		const val SETTLED_SPEED = 1e-6

		private const val MAX_ALIGNMENT_TICKS = 40

		private const val MAX_SETTLE_TICKS = 40

		private const val MAX_FALLING_TICKS = 400

		private const val HALF_TURN_DEGREES = 180.0

		private const val MIN_TURN_DEGREES_PER_TICK = 1.0
	}
}
