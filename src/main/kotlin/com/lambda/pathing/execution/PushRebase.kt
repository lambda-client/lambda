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

package com.lambda.pathing.execution

import com.lambda.context.SafeContext
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.InputTape
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.planning.planned
import com.lambda.pathing.rollout.SimulatedTrajectoryFrame
import com.lambda.pathing.rollout.TrajectoryRolloutEngine
import com.lambda.pathing.search.plan.PlanSegment
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.search.plan.TrajectoryPlan
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import kotlin.math.abs
import kotlin.math.hypot

internal fun SafeContext.pushedByEntity(): Boolean =
	world.getOtherEntities(player, player.boundingBox.expand(PUSH_CONTACT_MARGIN)) {
		it.isAlive && it.isPushable && !it.isSpectator && !it.isConnectedThroughVehicle(player)
	}.isNotEmpty()

internal fun rebased(
	path: PublishedPath,
	from: Int,
	observed: MovementSimulationState,
	terrain: SnapshotSimulationEnvironment,
	revision: Long,
	profile: PlayerPhysicsProfile = path.plan.physicsProfile,
): PublishedPath? {
	val plan = path.plan
	if (from >= plan.tape.frameCount) return null
	val start = observed.copy(isJumping = false)
	val inputs = plan.tape.asList().subList(from, plan.tape.frameCount)
	val tracked = terrain.trackingView()
	val dependencies = ArrayList<Set<VoxelPos>>(inputs.size)
	val rollout = TrajectoryRolloutEngine.rollout(
		initialState = start,
		profile = profile,
		environment = tracked,
		program = InputTape(inputs),
		frameCount = inputs.size,
		observer = { _ ->
			dependencies += tracked.takeFrameDependencies()
			false
		},
	)
	var kept = rollout.frames.size
	for (index in rollout.frames.indices) {
		val actual = rollout.frames[index].state.position
		val planned = plan.frames[from + index].state.position
		if (hypot(actual.x - planned.x, actual.z - planned.z) > MAX_PUSH_DRIFT_BLOCKS || abs(actual.y - planned.y) > MAX_PUSH_RISE_BLOCKS) {
			kept = index
			break
		}
	}
	var frames: List<SimulatedTrajectoryFrame> = rollout.frames.subList(0, kept)
	var reads: List<Set<VoxelPos>> = dependencies.subList(0, kept)
	if (kept < inputs.size) {
		var stop: Pair<List<SimulatedTrajectoryFrame>, List<Set<VoxelPos>>>? = null
		while (kept > 0) {
			stop = coastToRest(rollout.frames[kept - 1].state, profile, terrain)
			if (stop != null) break
			kept--
		}
		val (coast, coastReads) = stop ?: return null
		val base = kept
		frames = rollout.frames.subList(0, kept) + coast.map { it.copy(index = base + it.index) }
		reads = dependencies.subList(0, kept) + coastReads
	}
	val bridge = runCatching {
		TrajectoryPlan(
			snapshotRevision = revision,
			physicsProfile = profile,
			initialState = start,
			frameDependencies = reads,
			tape = InputTape(frames.map { it.input }),
			frames = frames,
			segments = listOf(PlanSegment.Terminal(start, frames.last().state, frames.map { it.input }, startFrame = 0)),
			edits = rollout.edits.filter { it.frame < kept },
		)
	}.getOrNull() ?: return null
	return path.copy(
		plan = bridge,
		partial = true,
		safeAnchorFrame = maxOf(0, path.safeAnchorFrame - from),
		legTouches = path.legTouches.mapNotNull { touch -> touch.copy(frame = touch.frame - from).takeIf { it.frame >= 0 } },
	)
}

private fun coastToRest(
	state: MovementSimulationState,
	profile: PlayerPhysicsProfile,
	terrain: SnapshotSimulationEnvironment,
): Pair<List<SimulatedTrajectoryFrame>, List<Set<VoxelPos>>>? {
	if (!state.onGround || state.touchingWater) return null
	val tracked = terrain.trackingView()
	val reads = ArrayList<Set<VoxelPos>>(MAX_COAST_FRAMES)
	var still = 0
	var airborne = false
	val coast = TrajectoryRolloutEngine.rollout(
		initialState = state.copy(isJumping = false),
		profile = profile,
		environment = tracked,
		program = InputTape(List(MAX_COAST_FRAMES) { MovementSimulationInput(rotation = state.rotation) }),
		frameCount = MAX_COAST_FRAMES,
		observer = { frame ->
			reads += tracked.takeFrameDependencies()
			if (!frame.state.onGround) airborne = true
			still = if (frame.state.velocity.horizontalLength() <= MotionConstraints.STOPPED_SPEED) still + 1 else 0
			airborne || still >= STILL_FRAMES
		},
	)
	if (airborne || still < STILL_FRAMES || coast.frames.size != reads.size) return null
	return coast.frames to reads
}

private const val MAX_COAST_FRAMES = 30

private const val STILL_FRAMES = 3

private const val PUSH_CONTACT_MARGIN = 0.1

private const val MAX_PUSH_DRIFT_BLOCKS = 0.5

private const val MAX_PUSH_RISE_BLOCKS = 0.25
