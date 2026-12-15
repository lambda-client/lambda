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

package com.lambda.pathing.session.replay

import com.lambda.Lambda.LOG
import com.lambda.context.SafeContext
import com.lambda.interaction.manager.managers.interacting.InteractManager
import com.lambda.pathing.debug.PlanDump
import com.lambda.pathing.debug.ServerCorrections
import com.lambda.pathing.debug.executionRejectionReport
import com.lambda.pathing.execution.ExecutionDeviation
import com.lambda.pathing.execution.ExecutionInputResult
import com.lambda.pathing.execution.ExecutionObservationResult
import com.lambda.pathing.execution.TrajectoryExecutionCursor
import com.lambda.pathing.execution.pushedByEntity
import com.lambda.pathing.execution.rebased
import com.lambda.pathing.execution.rewound
import com.lambda.pathing.execution.setbackStart
import com.lambda.pathing.physics.BlockUse
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.planning.resolveGoalStance
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.search.plan.TrajectoryPlan
import com.lambda.pathing.search.plan.repairFrame
import com.lambda.pathing.session.PathingSession
import com.lambda.pathing.session.PathingSession.Companion.standingInput
import com.lambda.pathing.session.PathingSession.Companion.PATHING_SOURCE
import com.lambda.pathing.session.PathingSession.Companion.TREAD_WATER_INPUT
import com.lambda.pathing.world.block.HazardRules
import com.lambda.threading.runSafeAutomated
import com.lambda.util.CommunicationUtils.info
import net.minecraft.state.property.Properties
import net.minecraft.util.math.MathHelper
import kotlin.math.abs

internal class ExecutionDriver(private val walk: PathingSession) {
	fun SafeContext.tickExecution() {
		val active = walk.replay ?: return

		walk.launcher.current?.updateExecutionFrame(active.cursor.nextFrame)
		if (active.cursor.awaitingObservation && !finishObservedTick(active)) return continueReplaced(active)

		active.pendingImprovement?.let { improvement ->
			active.pendingImprovement = null
			with(walk.admission) { adopt(improvement) }
		}

		val replay = walk.replay ?: return
		with(walk.launcher) { retryFailedSuccessor() }
		if (walk.launcher.joinsAhead(replay) && with(walk.launcher) { joinBridge(replay) }) return continueReplaced(replay)
		val current = replay.path
		val running = replay.cursor
		if (!current.partial && running.nextFrame >= current.plan.stationaryFrom && running.nextFrame < current.plan.tape.frameCount) {
			return finishTrajectory(replay)
		}
		if (replay.holding) return enterHold(replay)

		if (running.nextFrame == 0 && current.plan.initialState.velocity.horizontalLengthSquared() == 0.0 && with(walk.alignment) { realignBeforeLaunch(current) }) return

		val observed = observe(current.plan, running.nextFrame)
		if (replay.repairDeadline == null && skipStill(replay, observed)) return continueReplaced(replay)
		announcePassedWaypoints(current, running.nextFrame)
		replay.repairDeadline?.let { deadline ->
			if (running.nextFrame >= deadline) {
				val deviation = replay.repairDeviation ?: ExecutionDeviation.Protocol("repair deadline reached")
				return reject(current, running.nextFrame, deviation, observed, afterInput = false)
			}
		}
		with(walk.admission) {
			executionEnvironmentDeviation(current, nextFrame = running.nextFrame, untilFrame = repairUntil(replay))
		}?.let { deviation ->
			return handleDeviation(replay, running.nextFrame, deviation, observed, afterInput = false)
		}
		when (val next = running.nextInput(observed)) {
			is ExecutionInputResult.Apply -> {
				walk.executing(current, next.frame, next.input)
				next.input.rotation?.let { rotation ->
					val wet = observed.touchingWater || current.plan.frames.getOrNull(next.frame)?.state?.touchingWater == true
					walk.face(rotation.yaw, rotation.pitch.takeIf { wet || current.plan.usesBlocks })
				}
			}

			ExecutionInputResult.Complete -> finishTrajectory(replay)

			is ExecutionInputResult.Rejected -> {
				reject(current, next.frame, next.deviation, observed, afterInput = false)
				continueReplaced(replay)
			}
		}
	}

	private fun SafeContext.skipStill(replay: Replay, observed: MovementSimulationState): Boolean {
		val running = replay.cursor
		val from = running.nextFrame
		val still = running.stillUntil(observed)
		if (still == from) return false
		val frames = replay.path.plan.tape.frameCount
		if (still < frames) {
			running.skipTo(still)
			walk.launcher.current?.updateExecutionFrame(still)
			walk.telemetry.countSkipped(still - from)
			LOG.debug("Skipped {} still frames ({} to {}) of a {}-frame tape", still - from, from, still, frames)
			return false
		}
		return replay.path.partial && with(walk.launcher) { takeSuccessorEarly(replay, observed) }
	}

	fun SafeContext.use(replay: Replay, frame: Int, use: BlockUse) {
		if (world.getBlockState(use.pos).getOrEmpty(Properties.OPEN).orElse(null) == use.open) return
		walk.journey?.recordUse(use.pos, use.open)
		val result = walk.request.runSafeAutomated { with(InteractManager) { useScheduled(walk, use.pos, use.side, use.hit) } }
		if (result is InteractManager.Scheduled.Refused) {
			reject(replay.path, frame, ExecutionDeviation.Protocol("the use of ${use.pos} was refused: ${result.reason}"), observe(replay.path.plan, frame), afterInput = false)
		}
	}

	private fun SafeContext.continueReplaced(previous: Replay) {
		val next = walk.replay ?: return
		if (next !== previous && next.cursor.nextFrame == 0 && !next.cursor.awaitingObservation) tickExecution()
	}

	private fun SafeContext.finishObservedTick(replay: Replay): Boolean {
		val path = replay.path
		val frame = replay.cursor.nextFrame
		val observed = observe(path.plan, frame + 1)
		replay.recordObserved(frame, observed)
		if (replay.damagesSeen != ServerCorrections.damages) reportDamage(replay, frame, observed)
		with(walk.admission) {
			executionEnvironmentDeviation(path, nextFrame = frame, untilFrame = repairUntil(replay))
		}?.let { deviation ->
			handleDeviation(replay, frame, deviation, observed, afterInput = true)
			return false
		}
		val result = replay.cursor.observeAfterTick(observed)
		if (result is ExecutionObservationResult.Rejected) {
			reject(path, result.frame, result.deviation, observed, afterInput = true)
			return false
		}

		if (frame < path.plan.frames.size) {
			val predicted = path.plan.frames[frame].state.position
			walk.telemetry.recordTrail(player.pos, player.pos.distanceTo(predicted))
		}

		if (result === ExecutionObservationResult.Complete) {
			finishTrajectory(replay)
			return false
		}
		replay.teleportsSeen = ServerCorrections.teleports
		return true
	}

	private fun SafeContext.finishTrajectory(replay: Replay) {
		if (replay.path.partial) return enterHold(replay)
		complete(replay)
	}

	private fun SafeContext.complete(replay: Replay) {
		val path = replay.path
		val frame = replay.cursor.nextFrame
		walk.dumpEvent(
			"arrived", "reached ${path.finalGoal} after ${path.plan.tape.frameCount} frames",
			PlanDump.ExecutionTrace.of(path.plan, frame, afterInput = false, observe(path.plan, frame), replay.observedHistory.toList()),
		)
		walk.arrived(path)
		walk.release(park = true)
		val telemetry = walk.telemetry
		info("Reached ${path.finalGoal} in %.1f s.".format(path.plan.tape.frameCount / TICKS_PER_SECOND), PATHING_SOURCE)
		LOG.debug(
			"Reached {}: {} frames, {} publication(s), {} adoption(s), {} hold(s), {} recoveries, {} repairs, {} rejected, max replay deviation {}",
			path.finalGoal, path.plan.tape.frameCount, path.publicationSequence.coerceAtLeast(1), telemetry.adopted, telemetry.holds,
			telemetry.recoveries, telemetry.repairs, telemetry.rejectedImprovements, "%.2e".format(telemetry.maxDeviation),
		)
		LOG.debug(
			"Pathing tape profile: {} frames vs {} bound = {} optimal; {} standing still " +
					"({}%) in {} stop(s); {}",
			path.plan.tape.frameCount, "%.0f".format(path.route.lowerBoundTicks),
			"%.2fx".format(path.excessRatio), path.standingFrames(), path.standingPercent(),
			path.standingRuns(), telemetry.cadence(),
		)
		LOG.debug("Pathing frames by movement: {}", path.movementProfile())
		LOG.debug("Pathing {}", path.approachProfile())
		walk.continueRoute()
	}

	private fun SafeContext.enterHold(replay: Replay) {
		val path = replay.path
		if (!replay.holding) {
			replay.holding = true
			replay.heldSince = System.currentTimeMillis()
			walk.heartbeat.soon()
			walk.telemetry.countHold()
			walk.telemetry.record("hold", "waiting for the planner after ${path.plan.tape.frameCount} frames", player.pos)
			walk.dumpEvent("hold", "holding at the tape terminal after ${path.plan.tape.frameCount} frames toward ${path.finalGoal}")
			info("Waiting for the planner at the end of the planned path.", PATHING_SOURCE)
		}
		if (walk.launcher.current == null) {
			replay.holding = false
			with(walk.launcher) { resumeAfterHold() }
			return continueReplaced(replay)
		}
		walk.executing(path, replay.cursor.nextFrame, if (player.isTouchingWater) TREAD_WATER_INPUT else standingInput(player))
		walk.launcher.current?.updateExecutionFrame(replay.cursor.nextFrame)
		val terminal = path.plan.frames.last().state
		walk.face(terminal.rotation.yaw, terminal.rotation.pitch.takeIf { terminal.touchingWater || path.plan.usesBlocks })
	}

	private fun repairUntil(replay: Replay): Int = replay.repairDeadline ?: replay.path.plan.tape.frameCount

	private fun SafeContext.announcePassedWaypoints(path: PublishedPath, frame: Int) {
		val waypoints = walk.request.waypoints
		for ((touchFrame, waypoint) in path.legTouches) {
			if (touchFrame > frame) break
			val next = waypoints.getOrNull(walk.passedWaypoints) ?: break
			if (waypoint != next && waypoint != resolveGoalStance(player, next)) continue
			walk.passedWaypoints++
			walk.leg++
			val remaining = walk.remainingWaypoints().size
			info(
				"Passed $waypoint" +
						(if (remaining > 0) ", $remaining waypoint(s) before ${path.finalGoal}." else ", heading to ${path.finalGoal}."),
				PATHING_SOURCE,
			)
		}
	}

	private fun SafeContext.handleDeviation(
		replay: Replay,
		frame: Int,
		deviation: ExecutionDeviation,
		observed: MovementSimulationState,
		afterInput: Boolean,
	) {
		val path = replay.path
		if (deviation is ExecutionDeviation.WorldChanged && walk.launcher.repairs) {
			val first = path.plan.firstFrameReading(deviation.mutation)
			val junction = first?.let { path.plan.segments.repairFrame(it, frame, REPAIR_MIN_LEAD_FRAMES) }
			if (junction != null && (replay.repairDeadline?.let { junction < it } != false)) {
				replay.repairDeadline = junction
				replay.repairDeviation = deviation
				LOG.debug(
					"World changed under frame {} of the running tape; replaying to junction frame {} while the search repairs the tail",
					first, junction,
				)
				return
			}
		}
		reject(path, frame, deviation, observed, afterInput)
	}

	fun SafeContext.reject(
		path: PublishedPath,
		frame: Int,
		deviation: ExecutionDeviation,
		observed: MovementSimulationState,
		afterInput: Boolean,
	) {
		val history = walk.replay?.takeIf { it.path === path }?.observedHistory?.toList().orEmpty()
		val continued = continueFromObserved(path, frame, deviation, observed, afterInput)
		if (continued == Continued.EXPLAINED) return
		val journey = walk.journey
		val report = executionRejectionReport(path, frame, deviation, observed, afterInput, journey?.world?.snapshot, journey?.hazards ?: HazardRules.AVOID_ALL)
		val trace = PlanDump.ExecutionTrace.of(path.plan, frame, afterInput, observed, history)
		if (continued == Continued.UNEXPLAINED) {
			walk.dumpEvent("absorbed", report, trace)
			LOG.debug("Replaying the remaining tape from an unexplained mismatch: {}", report)
			return
		}
		walk.dumpEvent("divergence", report, trace)
		val replay = walk.replay
		if (replay != null && replay.path === path && arrivedBeforeTeleport(replay, frame)) {
			LOG.debug("The server moved the body away on arrival at {}", path.finalGoal)
			return complete(replay)
		}
		with(walk) {
			when (deviation) {
				is ExecutionDeviation.WorldChanged, is ExecutionDeviation.PhysicsProfile -> recover(report)

				else -> recoverOrFail(report)
			}
		}
	}

	private enum class Continued { NO, EXPLAINED, UNEXPLAINED }

	private fun SafeContext.continueFromObserved(
		path: PublishedPath,
		frame: Int,
		deviation: ExecutionDeviation,
		observed: MovementSimulationState,
		afterInput: Boolean,
	): Continued {
		if (deviation is ExecutionDeviation.Protocol) return Continued.NO
		if (deviation is ExecutionDeviation.PhysicsProfile && (deviation.expected.canSprint != deviation.actual.canSprint || !deviation.expected.pricesFoodLike(deviation.actual))) return Continued.NO
		val replay = walk.replay?.takeIf { it.path === path && it.repairDeadline == null && !it.holding } ?: return Continued.NO
		if (replay.bridged && !afterInput && frame == 0) return Continued.NO
		val world = walk.journey?.world ?: return Continued.NO
		val pushed = pushedByEntity()
		val setback = if (ServerCorrections.teleports != replay.teleportsSeen) setbackStart(path.plan, frame, observed.position, replay.observedHistory) else null
		val explained = pushed || deviation is ExecutionDeviation.WorldChanged || deviation is ExecutionDeviation.PhysicsProfile
		if (setback != null && !explained && !with(walk) { maySetBack() }) return Continued.NO
		if (setback == null && !explained && !walk.mayAbsorbUnexplained(player.age)) return Continued.NO
		val profile = with(walk) { liveProfile() }
		val bridge = (if (setback != null) rewound(path, setback, observed, world.snapshot, world.revision, profile)
		else rebased(path, if (afterInput) frame + 1 else frame, observed, world.snapshot, world.revision, profile)) ?: return Continued.NO
		walk.launcher.cancel()
		walk.replay = Replay(bridge, TrajectoryExecutionCursor(bridge.plan), bridged = true)
		walk.telemetry.published = bridge
		if (pushed) walk.telemetry.countPush() else walk.telemetry.countAbsorbed()
		walk.telemetry.record(
			when {
				pushed -> "push"
				setback != null -> "setback"
				deviation is ExecutionDeviation.WorldChanged -> "world"
				deviation is ExecutionDeviation.PhysicsProfile -> "effect"
				else -> "mismatch"
			},
			if (setback != null) "rewound the tape from frame $frame to $setback after a server teleport" else "kept the tape at frame $frame (${deviation::class.simpleName})",
			player.pos,
		)
		if (setback != null) with(walk) { setBack() } else if (!explained) walk.absorbedUnexplained(player.age)
		LOG.debug("Left the tape at frame {} ({}); replaying the remaining {} frames from the observed state", frame, deviation, bridge.plan.tape.frameCount)
		return if (explained) Continued.EXPLAINED else Continued.UNEXPLAINED
	}

	private fun SafeContext.reportDamage(replay: Replay, frame: Int, observed: MovementSimulationState) {
		replay.damagesSeen = ServerCorrections.damages
		val path = replay.path
		val history = replay.observedHistory.toList()
		val fell = history.maxOfOrNull { it.second.fallDistance } ?: 0.0
		val report = "took ${ServerCorrections.lastDamage} damage at frame $frame of ${path.plan.tape.frameCount}, health %.1f; ".format(player.health) +
				"the client's fall distance peaked at %.3f over the last ${history.size} frames".format(fell) + ServerCorrections.recent()
		walk.telemetry.record("damage", report, player.pos)
		walk.dumpEvent("damage", report, PlanDump.ExecutionTrace.of(path.plan, frame, afterInput = true, observed, history))
		LOG.warn("Pathing took damage: {}", report)
	}

	private fun arrivedBeforeTeleport(replay: Replay, frame: Int): Boolean {
		if (walk.remainingWaypoints().isNotEmpty() || ServerCorrections.teleports == replay.teleportsSeen) return false
		val path = replay.path
		val confirmed = if (frame == 0) path.plan.initialState else path.plan.frames.getOrNull(frame - 1)?.state ?: return false
		val goal = path.finalGoal
		return MathHelper.floor(confirmed.position.x) == goal.x && MathHelper.floor(confirmed.position.z) == goal.z &&
				abs(confirmed.position.y - goal.y) <= 1.0
	}

	fun SafeContext.observe(plan: TrajectoryPlan, frame: Int) =
		MovementSimulationState.from(player, isJumping = frame > 0 && frame <= plan.tape.frameCount && plan.tape[frame - 1].jump)

	private companion object {
		const val REPAIR_MIN_LEAD_FRAMES = 8

		const val TICKS_PER_SECOND = 20.0
	}
}
