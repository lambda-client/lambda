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
import com.lambda.pathing.rollout.FrameEdit
import com.lambda.pathing.rollout.SimulatedTrajectoryFrame
import com.lambda.pathing.rollout.TrajectoryRolloutEngine
import com.lambda.pathing.search.plan.PlanSegment
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.search.plan.TrajectoryPlan
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.Vec3d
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
	if (from >= path.plan.tape.frameCount) return null
	return bridgeOf(path, from, track(path.plan, from, observed.copy(isJumping = false), terrain, profile, catchUp = 0), terrain, revision, profile)
}

internal fun rewound(
	path: PublishedPath,
	from: Int,
	observed: MovementSimulationState,
	terrain: SnapshotSimulationEnvironment,
	revision: Long,
	profile: PlayerPhysicsProfile = path.plan.physicsProfile,
): PublishedPath? {
	if (from >= path.plan.tape.frameCount) return null
	val start = observed.copy(isJumping = false)
	var best: Tracked? = null
	for (catchUp in 0..MAX_CATCH_UP_FRAMES) {
		val tracked = track(path.plan, from, start, terrain, profile, catchUp, MAX_SETBACK_LAG_BLOCKS)
		if (best == null || tracked.progress > best.progress) best = tracked
		if (tracked.kept == tracked.total) break
	}
	return bridgeOf(path, from, checkNotNull(best), terrain, revision, profile)
}

private class Tracked(
	val start: MovementSimulationState,
	val frames: List<SimulatedTrajectoryFrame>,
	val reads: List<Set<VoxelPos>>,
	val edits: List<FrameEdit>,
	val kept: Int,
	val total: Int,
	val catchUp: Int,
) {
	val progress: Int get() = kept - catchUp
}

private fun track(
	plan: TrajectoryPlan,
	from: Int,
	start: MovementSimulationState,
	terrain: SnapshotSimulationEnvironment,
	profile: PlayerPhysicsProfile,
	catchUp: Int,
	lag: Double = 0.0,
): Tracked {
	val tail = plan.tape.asList().subList(from, plan.tape.frameCount)
	val filler = tail.first().copy(jump = false)
	val inputs = if (catchUp == 0) tail else List(catchUp) { filler } + tail
	val tracked = terrain.trackingView()
	val dependencies = ArrayList<Set<VoxelPos>>(inputs.size)
	var kept = inputs.size
	var index = 0
	val rollout = TrajectoryRolloutEngine.rollout(
		initialState = start,
		profile = profile,
		environment = tracked,
		program = InputTape(inputs),
		frameCount = inputs.size,
		observer = { frame ->
			dependencies += tracked.takeFrameDependencies()
			val planned = plan.frames[from + maxOf(0, index - catchUp)].state
			val drifted = abs(frame.state.position.y - planned.position.y) > MAX_PUSH_RISE_BLOCKS ||
					index >= catchUp && !tracks(frame.state.position, planned, lag)
			if (drifted) kept = index
			index++
			drifted
		},
	)
	return Tracked(start, rollout.frames, dependencies, rollout.edits, minOf(kept, rollout.frames.size), inputs.size, catchUp)
}

private fun tracks(actual: Vec3d, planned: MovementSimulationState, lag: Double): Boolean {
	val dx = actual.x - planned.position.x
	val dz = actual.z - planned.position.z
	val speed = hypot(planned.velocity.x, planned.velocity.z)
	if (lag <= 0.0 || speed < MIN_TRACK_SPEED) return hypot(dx, dz) <= MAX_PUSH_DRIFT_BLOCKS
	val along = (dx * planned.velocity.x + dz * planned.velocity.z) / speed
	val across = (dz * planned.velocity.x - dx * planned.velocity.z) / speed
	return abs(across) <= MAX_PUSH_DRIFT_BLOCKS && along <= MAX_PUSH_DRIFT_BLOCKS && along >= -lag
}

private fun bridgeOf(
	path: PublishedPath,
	from: Int,
	tracked: Tracked,
	terrain: SnapshotSimulationEnvironment,
	revision: Long,
	profile: PlayerPhysicsProfile,
): PublishedPath? {
	var kept = tracked.kept
	var frames: List<SimulatedTrajectoryFrame> = tracked.frames.subList(0, kept)
	var reads: List<Set<VoxelPos>> = tracked.reads.subList(0, kept)
	if (kept < tracked.total) {
		var stop: Pair<List<SimulatedTrajectoryFrame>, List<Set<VoxelPos>>>? = null
		while (kept > 0) {
			stop = coastToRest(tracked.frames[kept - 1].state, profile, terrain)
			if (stop != null) break
			kept--
		}
		val (coast, coastReads) = stop ?: return null
		val base = kept
		frames = tracked.frames.subList(0, kept) + coast.map { it.copy(index = base + it.index) }
		reads = tracked.reads.subList(0, kept) + coastReads
	}
	val shift = tracked.catchUp - from
	val bridge = runCatching {
		TrajectoryPlan(
			snapshotRevision = revision,
			physicsProfile = profile,
			initialState = tracked.start,
			frameDependencies = reads,
			tape = InputTape(frames.map { it.input }),
			frames = frames,
			segments = listOf(PlanSegment.Terminal(tracked.start, frames.last().state, frames.map { it.input }, startFrame = 0)),
			edits = tracked.edits.filter { it.frame < kept },
		)
	}.getOrNull() ?: return null
	return path.copy(
		plan = bridge,
		partial = true,
		safeAnchorFrame = maxOf(0, path.safeAnchorFrame + shift),
		legTouches = path.legTouches.mapNotNull { touch -> touch.copy(frame = touch.frame + shift).takeIf { it.frame >= 0 } },
	)
}

internal fun setbackStart(
	plan: TrajectoryPlan,
	frame: Int,
	position: Vec3d,
	history: Iterable<Pair<Int, MovementSimulationState>> = emptyList(),
): Int? {
	var best: Int? = null
	var nearest = Double.POSITIVE_INFINITY
	fun consider(start: Int, state: MovementSimulationState) {
		if (start !in 0..minOf(frame, plan.tape.frameCount - 1)) return
		val distance = state.position.distanceTo(position)
		val reach = if (frame - start <= LOOSE_SETBACK_FRAMES) LOOSE_SETBACK_BLOCKS else SETBACK_MATCH_BLOCKS
		if (distance > reach) return
		if (distance < nearest - TIE_BLOCKS || distance <= nearest + TIE_BLOCKS && start > (best ?: -1)) {
			nearest = minOf(nearest, distance)
			best = start
		}
	}
	consider(0, plan.initialState)
	for (start in 1..minOf(frame, plan.frames.size)) consider(start, plan.frames[start - 1].state)
	for ((observedFrame, state) in history) if (observedFrame < frame) consider(observedFrame + 1, state)
	return best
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

private const val MAX_CATCH_UP_FRAMES = 6

private const val MAX_SETBACK_LAG_BLOCKS = 1.0

private const val MIN_TRACK_SPEED = 0.05

private const val SETBACK_MATCH_BLOCKS = 0.03

private const val LOOSE_SETBACK_BLOCKS = 0.5

private const val LOOSE_SETBACK_FRAMES = 20

private const val TIE_BLOCKS = 1.0E-6

private const val STILL_FRAMES = 3

private const val PUSH_CONTACT_MARGIN = 0.1

private const val MAX_PUSH_DRIFT_BLOCKS = 0.5

private const val MAX_PUSH_RISE_BLOCKS = 0.25
