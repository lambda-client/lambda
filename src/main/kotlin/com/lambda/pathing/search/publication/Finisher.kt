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

package com.lambda.pathing.search.publication

import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.InputTape
import com.lambda.pathing.movement.MeasuredMotion
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.control.CorridorFollowerProgram
import com.lambda.pathing.movement.control.TerminalApproach
import com.lambda.pathing.movement.control.brakeToStop
import com.lambda.pathing.movement.control.holdInCurrent
import com.lambda.pathing.movement.control.hover
import com.lambda.pathing.movement.control.treadWater
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.inCurrent
import com.lambda.pathing.rollout.SimulatedTrajectoryFrame
import com.lambda.pathing.rollout.VERTICAL_GOAL_TOLERANCE
import com.lambda.pathing.search.AttemptAccumulator
import com.lambda.pathing.search.expansion.DoorPrograms
import com.lambda.pathing.search.expansion.RolloutGate
import com.lambda.pathing.search.expansion.RoutePoints
import com.lambda.pathing.search.expansion.RouteState
import com.lambda.pathing.search.expansion.collisionEvents
import com.lambda.pathing.search.expansion.floatsAt
import com.lambda.pathing.search.expansion.heldStanceOf
import com.lambda.pathing.search.expansion.holdingStanceOf
import com.lambda.pathing.search.expansion.inputSwitches
import com.lambda.pathing.search.expansion.stanceOf
import com.lambda.pathing.search.expansion.toggleTargets
import com.lambda.pathing.search.tree.Solution
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.WaterCells
import com.lambda.pathing.world.center
import com.lambda.pathing.world.edit.DoorRules
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import kotlin.math.abs
import kotlin.math.hypot

internal val FINISH_VALUE_TICKS = MeasuredMotion.stopTicks + FINISH_CELLS / CoarseMoveRates.SPRINT_BLOCKS_PER_TICK

private const val FINISH_CELLS = 2

internal class Finisher(
	private val field: ValueField,
	private val environment: SnapshotSimulationEnvironment,
	private val config: MotionConstraints,
	private val gate: RolloutGate,
	private val attempts: AttemptAccumulator,
	private val route: RouteState,
	private val routePoints: RoutePoints,
) {
	private val closing = config.closesDoors
	private val doors = DoorPrograms(field, gate.profile, config)
	private var provenApproach: TerminalApproach? = null
	private var sweepEpoch = 0
	private var sweeps = 0

	fun resetSweeps() {
		sweepEpoch++
		sweeps = 0
	}

	fun sweep(anchor: ValueAnchor): Solution? {
		if (anchor.sweptEpoch == sweepEpoch || sweeps >= MAX_FINISH_SWEEPS) return null
		anchor.sweptEpoch = sweepEpoch
		sweeps++
		return finishFrom(anchor).also { anchor.finished = it != null }
	}

	fun finishFrom(anchor: ValueAnchor): Solution? {
		val chain = field.chain(anchor.stance, null, FINISH_CHAIN_LENGTH)
		if (!field.reachesGoal(chain)) return null
		val points = routePoints.of(chain)
		val leads: List<Double?> = if (chain.asSequence().zipWithNext().any { (from, to) -> to.y > from.y }) {
			STEP_UP_JUMP_LEADS
		} else {
			listOf(null)
		}
		val grid = sequence {
			provenApproach?.let { yield(it) }
			for (sprint in config.sprintModes) {
				for (brake in config.brakeDistances) {
					for (lead in leads) yield(TerminalApproach(sprint, brake, lead))
				}
			}
		}

		var best: Candidate? = null
		for (approach in grid) {
			val frames = terminalRun(anchor, chain, points, approach) ?: continue
			val candidate = Candidate(
				approach, frames,
				collisions = anchor.collisionEvents + collisionEvents(anchor.state, frames),
				switches = anchor.inputSwitches + inputSwitches(anchor.inputs.lastOrNull(), frames),
			)
			if (approach == provenApproach) return Solution(anchor, frames, closing)
			if (best == null || candidate.beats(best)) best = candidate
		}
		val chosen = best ?: return null
		provenApproach = chosen.approach
		return Solution(anchor, chosen.frames, closing)
	}

	fun brakeNearGoal(anchor: ValueAnchor, radius: Double): Solution? {
		val solution = brakeToStop(anchor) ?: return null
		val resting = solution.tailFrames.last().state
		val goal = route.goalPoint
		if (hypot(resting.position.x - goal.x, resting.position.z - goal.z) > radius) return null
		if (abs(resting.position.y - goal.y) > VERTICAL_GOAL_TOLERANCE && !(resting.touchingWater && stanceOf(resting) == route.goal)) return null
		return solution
	}

	private class Candidate(
		val approach: TerminalApproach,
		val frames: List<SimulatedTrajectoryFrame>,
		val collisions: Int,
		val switches: Int,
	) {
		fun beats(other: Candidate): Boolean = when {
			frames.size != other.frames.size -> frames.size < other.frames.size
			collisions != other.collisions -> collisions < other.collisions
			else -> switches < other.switches
		}
	}

	fun brakeToStop(anchor: ValueAnchor): Solution? =
		(currentBrake(anchor) ?: hoverBrake(anchor) ?: groundBrake(anchor) ?: floatBrake(anchor) ?: climbBrake(anchor))?.takeUnless(::restsBeforeLongDive)

	private fun climbBrake(anchor: ValueAnchor): Solution? {
		val start = anchor.state
		if (start.onGround || start.touchingWater || !environment.isClimbable(BlockPos.ofFloored(start.position))) return null
		val hold = InputTape(List(CLIMB_HOLD_FRAMES) { MovementSimulationInput(sneak = true, rotation = start.rotation) })
		val gated = gate.run(start, listOf(anchor.stance.center(environment)), hold, CLIMB_HOLD_FRAMES, world = anchor.worldOver(environment))
		if (gated.failed) return null
		val frames = gated.rollout.frames
		var stable = 0
		var previous = start
		for ((index, frame) in frames.withIndex()) {
			val state = frame.state
			val still = !state.onGround && state.position == previous.position && state.velocity == previous.velocity &&
					state.velocity.horizontalLength() <= MotionConstraints.STOPPED_SPEED
			stable = if (still) stable + 1 else 0
			previous = state
			if (stable < config.stableStopFrames) continue
			val resting = heldStanceOf(field.view, state)
			return if (field.isStance(resting) && field.isMapped(resting)) Solution(anchor, frames.take(index + 1), closing) else null
		}
		return null
	}

	private fun restsBeforeLongDive(solution: Solution): Boolean {
		val state = solution.tailFrames.lastOrNull()?.state ?: solution.anchor.state
		if (state.onGround || !state.touchingWater) return false
		val view = field.view
		var underwater = 0.0
		for ((from, to) in field.chain(stanceOf(state), null, DIVE_LOOKAHEAD).zipWithNext()) {
			if (!WaterCells.submerged(view, to.x, to.y, to.z)) {
				if (underwater > 0.0 || view.medium(to.x, to.y, to.z) != Medium.WATER) return false
				continue
			}
			underwater += hypot(hypot((to.x - from.x).toDouble(), (to.y - from.y).toDouble()), (to.z - from.z).toDouble())
			if (underwater > LONG_DIVE_BLOCKS) return true
		}
		return false
	}

	fun inCurrent(anchor: ValueAnchor): Boolean = inCurrent(anchor.worldOver(environment), anchor.state)

	fun treadTape(anchor: ValueAnchor, holding: Boolean = false): Solution? {
		val position = anchor.state.position
		val program = if (holding) holdInCurrent(HorizontalPoint(position.x, position.y, position.z), anchor.state.rotation.yaw, config.turning)
		else treadWater(anchor.state.rotation.yaw, config.turning)
		val gated = gate.run(anchor.state, listOf(anchor.stance.center(environment)), program, FLOAT_TAIL_FRAMES, world = anchor.worldOver(environment))
		if (gated.failed) return null
		val frames = gated.rollout.frames
		val settled = frames.indices.lastOrNull { settledAfloat(frames, it) && !frames[it].state.eyeInWater }?.takeIf { it >= FLOAT_TAIL_FRAMES - FLOAT_END_SLACK_FRAMES }
		val end = settled ?: frames.indices.lastOrNull { frames[it].state.touchingWater && !frames[it].state.eyeInWater } ?: return null
		return Solution(anchor, frames.take(end + 1), closing)
	}

	private fun settledAfloat(frames: List<SimulatedTrajectoryFrame>, end: Int): Boolean =
		end >= SETTLED_FRAMES - 1 && frames[end].state.touchingWater &&
				(end - SETTLED_FRAMES + 1..end).all { frames[it].state.velocity.horizontalLength() <= MotionConstraints.STOPPED_SPEED }

	private fun hoverBrake(anchor: ValueAnchor): Solution? {
		val stance = anchor.stance
		val view = field.view
		if (!WaterCells.submerged(view, stance.x, stance.y, stance.z) || view.medium(stance.x, stance.y - 1, stance.z) != Medium.WATER) return null
		val center = stance.center(environment)
		val gated = gate.run(anchor.state, listOf(center), hover(center, stance.y + HOVER_DEPTH, config.turning), HOVER_TAIL_FRAMES, world = anchor.worldOver(environment))
		if (gated.failed) return null
		var held = 0
		for ((index, frame) in gated.rollout.frames.withIndex()) {
			val state = frame.state
			held = if (stanceOf(state) == stance && state.velocity.horizontalLength() <= MotionConstraints.STOPPED_SPEED) held + 1 else 0
			if (held >= config.stableStopFrames) return Solution(anchor, gated.rollout.frames.take(index + 1), closing)
		}
		return null
	}

	private fun currentBrake(anchor: ValueAnchor): Solution? {
		if (!inCurrent(anchor)) return null
		val center = anchor.stance.center(environment)
		val gated = gate.run(anchor.state, listOf(center), holdInCurrent(center, anchor.state.rotation.yaw, config.turning), FLOAT_TAIL_FRAMES, world = anchor.worldOver(environment))
		if (gated.failed) return null
		val frames = gated.rollout.frames
		val end = frames.indices.lastOrNull { frames[it].state.touchingWater && !frames[it].state.eyeInWater } ?: return null
		if (end < FLOAT_TAIL_FRAMES - FLOAT_END_SLACK_FRAMES || stanceOf(frames[end].state) != anchor.stance) return null
		return Solution(anchor, frames.take(end + 1), closing)
	}

	private fun floatBrake(anchor: ValueAnchor): Solution? {
		if (field.view.medium(anchor.stance.x, anchor.stance.y, anchor.stance.z) != Medium.WATER) return null
		val gated = gate.run(anchor.state, listOf(anchor.stance.center(environment)), treadWater(anchor.state.rotation.yaw, config.turning), FLOAT_TAIL_FRAMES, FLOAT_DIP, anchor.worldOver(environment))
		if (gated.failed) return null
		val frames = gated.rollout.frames
		val end = frames.indices.lastOrNull { field.floatsAt(frames[it].state, anchor.stance.y) && settledAfloat(frames, it) } ?: return null
		if (end < FLOAT_TAIL_FRAMES - FLOAT_END_SLACK_FRAMES) return null
		return Solution(anchor, frames.take(end + 1), closing)
	}

	private fun groundBrake(anchor: ValueAnchor): Solution? {
		val world = anchor.worldOver(environment)
		val gated = gate.run(anchor.state, listOf(anchor.stance.center(environment)), closingBehind(anchor, world), BRAKE_TAIL_FRAMES, world = world)
		if (gated.failed) return null
		val lastUse = gated.rollout.frames.indexOfLast { it.input.use != null }
		var stable = 0
		var stableEnd = -1
		var previous = anchor.state
		var twoBack: MovementSimulationState? = null
		for ((index, _, state) in gated.rollout.frames) {
			val cycleClosed = twoBack.let {
				it != null && state.position == it.position &&
						state.velocity == it.velocity && state.onGround == it.onGround
			}
			stable = if (cycleClosed && state.velocity.horizontalLength() <= MotionConstraints.STOPPED_SPEED) stable + 1 else 0
			twoBack = previous
			previous = state
			if (stable >= config.stableStopFrames && state.onGround && index > lastUse) {
				stableEnd = index
				break
			}
		}
		if (stableEnd < 0) return null
		val frames = gated.rollout.frames.take(stableEnd + 1)
		val resting = holdingStanceOf(field.view, frames.last().state) ?: return null
		if (!field.isStance(resting) || !field.isMapped(resting)) return null
		val rest = world.edited(gated.rollout.editsBefore(frames.size))
		val edited = (anchor.edits + gated.rollout.editsBefore(frames.size)).mapTo(HashSet()) { VoxelPos(it.x, it.y, it.z) }
		if (strandedByToggles(rest, edited, resting, frames.last().state)) return null
		return Solution(anchor, frames, closing)
	}

	private fun closingBehind(anchor: ValueAnchor, world: SnapshotSimulationEnvironment): ControlProgram =
		doors.closingBehind({ brakeToStop(it, config.turning) }, anchor, field.chain(anchor.stance, null, FINISH_CHAIN_LENGTH), world)

	private fun strandedByToggles(world: SnapshotSimulationEnvironment, edited: Set<VoxelPos>, resting: Stance, state: MovementSimulationState): Boolean {
		if (!config.openDoors) return false
		val chain = field.chain(resting, null, FINISH_CHAIN_LENGTH)
		val edge = chain.getOrNull(1)?.let { field.edge(resting, it) }
		val swept = edge?.let { field.sweep(it).filter { cell -> cell !in it.flips } }.orEmpty()
		if (swept.any { world.toggleAt(it.x, it.y, it.z)?.open != environment.toggleAt(it.x, it.y, it.z)?.open }) return true
		return field.toggleTargets(chain, world, edited, holds = false).any { VoxelPos(it.pos.x, it.pos.y, it.pos.z) in swept || DoorRules.blocks(world, state, it) }
	}

	private fun terminalRun(
		anchor: ValueAnchor,
		chain: List<Stance>,
		points: List<HorizontalPoint>,
		approach: TerminalApproach,
	): List<SimulatedTrajectoryFrame>? {
		val world = anchor.worldOver(environment)
		val program = doors.along(CorridorFollowerProgram(chain, approach, config), anchor, chain, world)
		val gated = gate.run(anchor.state, points, program, config.maxFrames, world = world)
		attempts.record(gated.rollout, gated.stopFrame != null, route.goalPoint, gated.diagnostic)
		return gated.rollout.frames.takeIf { gated.stopFrame != null && !gated.failed }
	}

	private companion object {
		const val MAX_FINISH_SWEEPS = 64
		val STEP_UP_JUMP_LEADS = listOf(0.30, 0.55, 0.80, 1.05)
		const val FINISH_CHAIN_LENGTH = 24
		const val DIVE_LOOKAHEAD = 48
		const val LONG_DIVE_BLOCKS = 16.0

		const val BRAKE_TAIL_FRAMES = 64

		const val CLIMB_HOLD_FRAMES = 24

		const val FLOAT_TAIL_FRAMES = 600

		const val FLOAT_END_SLACK_FRAMES = 20

		const val FLOAT_DIP = 2.0

		const val SETTLED_FRAMES = 3

		const val HOVER_TAIL_FRAMES = 200

		const val HOVER_DEPTH = 0.3
	}
}
