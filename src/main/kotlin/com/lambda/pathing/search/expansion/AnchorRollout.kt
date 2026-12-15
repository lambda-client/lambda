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

package com.lambda.pathing.search.expansion

import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.PathingSection
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CompletionContext
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.LaunchTrigger
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.Movement
import com.lambda.pathing.movement.MovementCatalog
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.SteeringField
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.physics.FallRule
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.physics.besideHoney
import com.lambda.pathing.physics.landingRule
import com.lambda.pathing.rollout.RolloutEvaluator
import com.lambda.pathing.rollout.RolloutVerdict
import com.lambda.pathing.rollout.SimulatedTrajectoryFrame
import com.lambda.pathing.rollout.TrajectoryDiagnostic
import com.lambda.pathing.rollout.TrajectoryRollout
import com.lambda.pathing.rollout.TrajectoryRolloutEngine
import com.lambda.pathing.rollout.TrajectoryRolloutTermination
import com.lambda.pathing.search.AttemptAccumulator
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.search.tree.VisitIndex
import com.lambda.pathing.search.tree.traceOf
import com.lambda.pathing.world.Footing
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.climbableAt
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.Vec3d

internal sealed interface Outcome {
	data class Anchored(val anchor: ValueAnchor) : Outcome
	data class Arrived(val frames: List<SimulatedTrajectoryFrame>) : Outcome
	data class Rejected(val diagnostic: TrajectoryDiagnostic) : Outcome
	data class Blocked(val frame: Int, val section: PathingSection) : Outcome
}

internal class AnchorRollout(
	private val movements: MovementCatalog,
	private val field: ValueField,
	private val config: MotionConstraints,
	private val environment: SnapshotSimulationEnvironment,
	private val profile: PlayerPhysicsProfile,
	private val route: RouteState,
	private val attempts: AttemptAccumulator,
	private val probe: SearchProbe,
	private val routePoints: RoutePoints,
	private val visits: VisitIndex?,
	private val wallContact: () -> Boolean = { false },
	private val pressingGoalArrives: () -> Boolean = { false },
) {
	private val doors = DoorPrograms(field, profile, config)

	private val climbingAt: (Vec3d) -> Boolean = { field.view.climbableAt(it) }

	private val landingRuleOf: (MovementSimulationState) -> FallRule = { environment.landingRule(it) }

	private fun openLanding(target: Stance): Boolean {
		var mapped = 0
		if (field.isMapped(Stance(target.x + 1, target.y, target.z))) mapped++
		if (field.isMapped(Stance(target.x - 1, target.y, target.z))) mapped++
		if (field.isMapped(Stance(target.x, target.y, target.z + 1))) mapped++
		if (field.isMapped(Stance(target.x, target.y, target.z - 1))) mapped++
		return mapped >= OPEN_LANDING_NEIGHBORS
	}

	private val recentRollouts = object : LinkedHashMap<ValueAnchor, ArrayDeque<List<SimulatedTrajectoryFrame>>>(RECENT_ANCHORS, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ValueAnchor, ArrayDeque<List<SimulatedTrajectoryFrame>>>) = size > RECENT_ANCHORS
	}

	internal class PreparedRollout(
		val anchor: ValueAnchor,
		val action: TrajectoryDecision,
		internal val chain: List<Stance>,
		internal val movement: Movement,
		internal val program: ControlProgram,
		internal val evaluator: RolloutEvaluator,
		internal val frameCount: Int,
		internal val launch: LaunchTrigger?,
		internal val siblings: List<List<SimulatedTrajectoryFrame>>,
	) {
		internal var raw: TrajectoryRollout? = null
		internal var failure: TrajectoryDiagnostic? = null
		internal var stopFrame: Int? = null
		internal var eventFrame: Int? = null
		internal var eventStance: Stance = anchor.stance
	}

	fun prepare(anchor: ValueAnchor, action: TrajectoryDecision, chain: List<Stance>? = null): PreparedRollout? {
		@Suppress("NAME_SHADOWING")
		val chain = chain ?: field.chain(anchor.stance, action.step, SteeringField.PURSUIT_CHAIN_LENGTH)
		val points = routePoints.of(chain)
		val movement = movements[action.movement] ?: return null

		val launch = action.delayFrames?.let { LaunchTrigger(it) }
		val program = movement.program(
			ProgramContext(
				decision = action,
				body = anchor,
				nodes = points,
				constraints = config,
				launch = launch,
				openLanding = openLanding(action.step),
				world = anchor.worldOver(environment),
				profile = profile,
			)
		)
		return PreparedRollout(
			anchor = anchor,
			action = action,
			chain = chain,
			movement = movement,
			program = doors.along(shedSprint(program, anchor), anchor, field.chain(anchor.stance, action.step, DOOR_LOOKAHEAD), anchor.worldOver(environment)),
			evaluator = RolloutEvaluator(
				anchor.state, points, route.goalPoint, config,
				allowHorizontalContact = wallContact() || movement.inMedium || movement.allowsWallContact || Footing.involvesPartial(field.view, action.step.x, action.step.y, action.step.z) ||
						action.delayFrames != null && Footing.involvesPartial(field.view, anchor.stance.x, anchor.stance.y, anchor.stance.z),
				descentAllowance = movement.descentAllowance(action),
				climbing = climbingAt,
				sliding = { environment.besideHoney(it) },
				landingRule = landingRuleOf,
				lava = { environment.lavaWithin(it) },
			),
			frameCount = maxOf(TRANSITION_FRAMES, movement.transitionFrames(action)),
			launch = launch,
			siblings = recentRollouts[anchor]?.toList().orEmpty(),
		)
	}

	fun execute(prepared: PreparedRollout) {
		val anchor = prepared.anchor
		val action = prepared.action
		val movement = prepared.movement
		var airborne = false
		val goal = route.goal
		val goalPress = anchor.stance != goal && pressingGoalArrives()
		var deferred = -1

		prepared.raw = TrajectoryRolloutEngine.rollout(
			initialState = anchor.state,
			profile = profile,
			environment = anchor.worldOver(environment),
			program = prepared.program,
			frameCount = prepared.frameCount,
			siblings = prepared.siblings,
		) { frame ->
			when (val verdict = prepared.evaluator.observe(frame.index, frame.state)) {
				is RolloutVerdict.Failed -> {
					prepared.failure = verdict.diagnostic
					true
				}

				is RolloutVerdict.Stopped -> {
					if (prepared.program.defersStop(verdict.frame)) {
						deferred = frame.index
						return@rollout false
					}
					prepared.stopFrame = verdict.frame
					true
				}

				is RolloutVerdict.Continue -> {
					if (!frame.state.onGround) airborne = true
					if (goalPress && frame.state.onGround && frame.state.position.y > goal.y - GOAL_FLOOR_SLACK && pressesCell(frame.state, goal)) {
						prepared.eventFrame = frame.index
						prepared.eventStance = goal
						return@rollout true
					}

					val stance = if (!frame.state.onGround && !movement.inMedium) null else holdingStanceOf(field.view, frame.state)
					if (stance == null) {
						false
					} else {
						val done = movement.completed(
							CompletionContext(
								decision = action,
								body = anchor,
								frameIndex = frame.index,
								observed = frame.state,
								stance = stance,
								airborne = airborne,
								launch = prepared.launch,
								view = field.view,
							)
						)

						val moving = frame.state.velocity.horizontalLength() > MotionConstraints.STOPPED_SPEED ||
								action.leavesGround || movement.inMedium

						val onLadderTop = frame.state.onGround && !movement.inMedium &&
								field.view.medium(stance.x, stance.y - 1, stance.z) == Medium.CLIMBABLE &&
								!field.isStance(stance)
						if (done && moving && stance != anchor.stance && !onLadderTop) {
							prepared.eventFrame = frame.index
							prepared.eventStance = stance
							true
						} else {
							false
						}
					}
				}
			}
		}
		if (prepared.stopFrame == null && prepared.failure == null && deferred >= 0 && deferred == prepared.raw?.frames?.lastIndex) prepared.stopFrame = deferred
	}

	fun transition(anchor: ValueAnchor, action: TrajectoryDecision, chain: List<Stance>? = null): Outcome {
		val prepared = prepare(anchor, action, chain)
			?: return Outcome.Rejected(TrajectoryDiagnostic.NoStop(0, 0.0, anchor.speed))
		execute(prepared)
		return complete(prepared)
	}

	fun complete(prepared: PreparedRollout): Outcome {
		val anchor = prepared.anchor
		val action = prepared.action
		val rollout = checkNotNull(prepared.raw) { "complete() before execute()" }
		if (rollout.frames.isNotEmpty()) {
			val siblings = recentRollouts.getOrPut(anchor) { ArrayDeque(SIBLINGS_PER_ANCHOR) }
			if (siblings.size == SIBLINGS_PER_ANCHOR) siblings.removeFirst()
			siblings.addLast(rollout.frames)
		}
		val failure = prepared.failure
		val stopFrame = prepared.stopFrame
		val eventFrame = prepared.eventFrame
		var eventStance = prepared.eventStance

		attempts.record(rollout, stopFrame != null, route.goalPoint, failure)

		if (stopFrame != null) return Outcome.Arrived(rollout.frames)
		failure?.let { return Outcome.Rejected(it) }
		(rollout.termination as? TrajectoryRolloutTermination.Blocked)?.let {
			return Outcome.Blocked(it.frame, it.section)
		}
		val frame = eventFrame ?: return Outcome.Rejected(prepared.evaluator.terminalDiagnostic(rollout))

		val frames = rollout.frames

		var cornerCatch = 0
		if (!field.isStance(eventStance)) {
			val supported = supportedStanceOf(frames.last().state)
				?.takeIf { field.isStance(it) && holdsBody(field.view, it, frames.last().state) }
			if (supported == null) {
				return Outcome.Rejected(
					TrajectoryDiagnostic.FellBelowRoute(frame, 0.0)
				)
			}
			eventStance = supported
			cornerCatch = 1
		}
		if (!field.isMapped(eventStance)) {
			return if (!field.view.isKnown(eventStance.x, eventStance.y - 1, eventStance.z)) {
				Outcome.Blocked(frame, PathingSection(eventStance.x shr 4, (eventStance.y - 1) shr 4, eventStance.z shr 4))
			} else {
				Outcome.Rejected(TrajectoryDiagnostic.FellBelowRoute(frame, 0.0))
			}
		}
		if (visits?.visited(anchor, eventStance) == true) {
			return Outcome.Rejected(
				TrajectoryDiagnostic.RepeatedCoarseStance(frame, eventStance)
			)
		}

		return Outcome.Anchored(
			ValueAnchor(
				state = frames.last().state,
				stance = eventStance,
				elapsed = anchor.elapsed + frames.size,
				collisionEvents = anchor.collisionEvents + collisionEvents(anchor.state, frames) + cornerCatch,
				inputSwitches = anchor.inputSwitches + inputSwitches(anchor.inputs.lastOrNull(), frames),
				parent = anchor,
				inputs = frames.map { it.input },
				decision = action,
				trace = probe.traceOf(frames),
				jumps = anchor.jumps + groundJumps(anchor.state, frames),
				chain = prepared.chain,
				edits = prepared.raw?.editsBefore(frames.size)?.takeIf { it.isNotEmpty() }?.let { anchor.edits + it } ?: anchor.edits,
				foodCost = anchor.foodAfter(frames),
			),
		)
	}

	private fun shedSprint(program: ControlProgram, anchor: ValueAnchor): ControlProgram {
		val state = anchor.state
		if (config.foodTicks <= 0.0 || !state.isSprinting || !state.onGround || state.touchingWater) return program
		return object : ControlProgram {
			override fun input(frame: Int, observed: MovementSimulationState): MovementSimulationInput {
				val input = program.input(frame, observed)
				return if (frame == 0 && !input.sprint && !input.jump) input.copy(forward = 0.0, strafe = 0.0) else input
			}

			override fun defersStop(frame: Int): Boolean = program.defersStop(frame)
		}
	}

	private companion object {
		const val RECENT_ANCHORS = 64
		const val SIBLINGS_PER_ANCHOR = 32
		const val TRANSITION_FRAMES = 40
		const val OPEN_LANDING_NEIGHBORS = 2
		const val GOAL_FLOOR_SLACK = 0.5
		const val DOOR_LOOKAHEAD = 16
	}
}
