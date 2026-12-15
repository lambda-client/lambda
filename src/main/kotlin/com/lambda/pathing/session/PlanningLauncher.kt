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

import com.lambda.Lambda.LOG
import com.lambda.context.SafeContext
import com.lambda.pathing.core.Stance
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.PlanningJob
import com.lambda.pathing.planning.PlanningJourney
import com.lambda.pathing.planning.PlanningPreparation
import com.lambda.pathing.planning.PlanningPreparationResult
import com.lambda.pathing.planning.PlanningSession
import com.lambda.pathing.planning.Rehearsal
import com.lambda.pathing.planning.RehearsalPoint
import com.lambda.pathing.planning.preparePlanning
import com.lambda.pathing.planning.resolveGoalStance
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.session.PathingSession.Companion.PATHING_SOURCE
import com.lambda.pathing.session.replay.Replay
import com.lambda.pathing.execution.TrajectoryExecutionCursor
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.player.MovementUtils.moveYaw
import kotlin.math.abs
import kotlin.math.hypot

internal class PlanningLauncher(private val walk: PathingSession) {
	var current: PlanningSession? = null
		private set

	var restarts = 0
		private set

	var lastJob: PlanningJob? = null
		private set

	var resumeRoute = false

	private var deadEnd: String? = null
	private var successor: Successor? = null
	private var successorFailedAt: Long? = null

	fun cancel() {
		val planning = current
		current = null
		planning?.cancel()
		dropSuccessor()
	}

	private fun dropSuccessor() {
		successor?.session?.cancel()
		successor = null
	}

	private fun promote(next: Successor) {
		if (!next.searching) return
		current = next.session
		lastJob = next.session.job
		next.session.attach()
	}

	fun joinsAhead(replay: Replay): Boolean {
		if (replay.bridged) return true
		if (deadEnd == null || replay.holding) return false
		val path = replay.path
		val terminal = path.plan.frames.last().state
		return replay.cursor.nextFrame >= path.safeAnchorFrame && terminal.touchingWater && !terminal.onGround
	}

	fun SafeContext.joinBridge(replay: Replay): Boolean {
		val frame = replay.cursor.nextFrame
		val next = successor
		if (next != null && next.joins && frame >= next.joinFrame) {
			val path = next.path
			val joins = frame == next.joinFrame && path != null && path.plan.initialState == joinState(replay, frame)
			if (!joins) dropSuccessor() else {
				successor = null
				deadEnd = null
				promote(next)
				with(walk.admission) { join(path) }
				return true
			}
		}
		val join = frame + JOIN_LEAD_FRAMES
		if (successor?.joins != true && frame >= BRIDGE_SETTLE_FRAMES && (frame - BRIDGE_SETTLE_FRAMES) % JOIN_LEAD_FRAMES == 0 && join < replay.path.plan.tape.frameCount) {
			planJoin(replay, join)
		}
		return false
	}

	private fun joinState(replay: Replay, frame: Int) = replay.path.plan.frames[frame - 1].state.copy(isJumping = false)

	private fun SafeContext.planJoin(replay: Replay, join: Int) {
		val prepared = preparePlanning(player, walk.request, walk.goal, walk.remainingWaypoints(), initialOverride = joinState(replay, join), heading = walk.request.heading)
		val preparation = (prepared as? PlanningPreparationResult.Ready)?.preparation ?: return
		val journey = walk.journey?.takeIf { it.compatibleWith(preparation) } ?: return
		dropSuccessor()
		launch(Successor(join).also { successor = it }.session, preparation, journey, resumed = true)
	}

	fun reset() {
		cancel()
		deadEnd = null
		successorFailedAt = null
	}

	fun progressed() {
		restarts = 0
	}

	fun SafeContext.capturePlan() {
		walk.stand()

		cancel()
		val resumed = resumeRoute.also { resumeRoute = false }
		val request = walk.request
		val session = PlanningSession()
		current = session

		walk.alignment.planningYaw = player.moveYaw.toDouble()
		rewindToWaypointUnderfoot()
		skipWaypointsUnderfoot()
		walk.planning()
		walk.diagnostics.clearSearch()

		val preparation = when (val prepared = preparePlanning(
			player, request, walk.goal, walk.remainingWaypoints(), heading = walk.request.heading,
		)) {
			is PlanningPreparationResult.Ready -> prepared.preparation
			is PlanningPreparationResult.Failed -> return with(walk) { fail(prepared.reason) }
		}
		val holding = with(walk) { inCurrent() }
		walk.afloatStart = if (holding || with(walk) { afloat() }) PathingSession.AfloatStart(preparation.initial, player.age, holding) else null
		with(walk) { tread() }
		val currentJourney = walk.journey?.takeIf { it.compatibleWith(preparation) } ?: run {
			walk.journey?.cancel()
			PlanningJourney.open(preparation, player).also { walk.journey = it }
		}
		launch(session, preparation, currentJourney, resumed)
		walk.advanceWorld()
	}

	private fun SafeContext.rewindToWaypointUnderfoot() {
		val waypoints = walk.request.waypoints
		for (index in walk.passedWaypoints - 2 downTo 0) {
			val waypoint = resolveGoalStance(player, waypoints[index])
			if (!underfoot(waypoint)) continue
			walk.leg -= walk.passedWaypoints - (index + 1)
			walk.passedWaypoints = index + 1
			info("Back at waypoint $waypoint; ${walk.remainingWaypoints().size} waypoint(s) again before ${walk.request.goal}.", PATHING_SOURCE)
			return
		}
	}

	private fun SafeContext.skipWaypointsUnderfoot() {
		val waypoints = walk.request.waypoints
		while (walk.passedWaypoints < waypoints.size) {
			val waypoint = resolveGoalStance(player, waypoints[walk.passedWaypoints])
			if (!underfoot(waypoint)) break
			walk.passedWaypoints++
			walk.leg++
			info("Standing at waypoint $waypoint; continuing past it.", PATHING_SOURCE)
		}
	}

	private fun SafeContext.underfoot(waypoint: Stance): Boolean =
		hypot(player.pos.x - (waypoint.x + 0.5), player.pos.z - (waypoint.z + 0.5)) <= WAYPOINT_UNDERFOOT_BLOCKS && abs(player.pos.y - waypoint.y) <= 1.0

	private fun SafeContext.completePlanning(session: PlanningSession, result: PathPlanResult?, failure: Throwable?) {
		if (!walk.active || current !== session) return
		if (failure != null) {
			LOG.error("Pathing worker failed while expanding the trajectory", failure)
			with(walk) { fail("trajectory expansion crashed: ${failure.rootMessage()}") }
			return
		}
		walk.rehearsal?.let { rehearsal ->
			current = null
			if (rehearsal.performing) return
			return concludeRehearsal(rehearsal, checkNotNull(result))
		}
		when (val completed = checkNotNull(result)) {
			is PathPlanResult.Planned -> if (walk.replay?.path !== completed.path) with(walk.admission) { adopt(completed.path) }
			is PathPlanResult.Failed -> {
				if (walk.replay != null) {
					deadEnd = completed.reason
					walk.heartbeat.soon()
					LOG.debug(
						"Planning session dead-ended mid-walk ({}); planning the successor now",
						completed.reason,
					)
					planSuccessor()
				} else if (restarts < MAX_SESSION_RESTARTS &&
					walk.journey?.world?.revision != session.launchRevision
				) {
					restarts++
					current = null
					LOG.debug(
						"Planning dead-ended before motion ({}); retrying ({}/{})",
						completed.reason, restarts, MAX_SESSION_RESTARTS,
					)
					with(walk) { planTrajectory() }
				} else with(walk) { fail(completed.reason) }
			}
			PathPlanResult.Cancelled -> with(walk) { fail("planning was cancelled") }
		}
		if (current === session) {
			current = null
		}
	}

	private fun SafeContext.concludeRehearsal(rehearsal: Rehearsal, result: PathPlanResult) {
		rehearsal.finished = true
		val best = rehearsal.best
		if (best == null) {
			val reason = (result as? PathPlanResult.Failed)?.reason ?: "the rehearsal found no complete tape"
			return with(walk) { fail(reason) }
		}
		rehearsal.progress = "converged"
		walk.rehearsing(rehearsal.history.size, best.plan.tape.frameCount, finished = true)
		val spine = rehearsal.history.firstOrNull()?.frames ?: best.plan.tape.frameCount
		info("Plan ready: ${best.plan.tape.frameCount} frames (spine $spine); `path go` walks it.", PATHING_SOURCE)
		if (rehearsal.performRequested) with(walk) { perform() }
	}

	private fun SafeContext.rehearsed(session: PlanningSession, point: RehearsalPoint, path: PublishedPath) {
		val rehearsal = walk.rehearsal
		if (!walk.active || session !== current || rehearsal == null) return
		if (!rehearsal.record(point, path) || rehearsal.performing) return
		walk.telemetry.published = path
		walk.rehearsing(rehearsal.history.size, path.plan.tape.frameCount, finished = false)
		if (rehearsal.history.size == 1) {
			info("Rehearsal spine: ${path.plan.tape.frameCount} frames in %.1f s; refining, `path go` walks the best plan so far.".format(point.millis / 1000.0), PATHING_SOURCE)
		}
		if (rehearsal.performRequested) with(walk) { perform() }
	}

	private fun rehearsalProgress(session: PlanningSession, progress: String) {
		if (session !== current) return
		walk.rehearsal?.progress = progress
	}

	fun SafeContext.resumeAfterHold() {
		if (successor?.joins == true) dropSuccessor()
		val reason = deadEnd
		deadEnd = null
		if (reason != null && restarts >= MAX_SESSION_RESTARTS) {
			return with(walk) { fail("planning kept dead-ending: $reason") }
		}
		if (reason != null) restarts++
		walk.replay?.takeIf { it.holding }?.let { held ->
			LOG.debug(
				"Held {} ms at the tape terminal; the session refused {} offered tape(s){}",
				System.currentTimeMillis() - held.heldSince, held.heldRefusals,
				held.lastHeldRefusal?.let { ", the last because $it" }.orEmpty(),
			)
		}
		walk.leaveReplay()

		val next = successor
		val planned = next?.path
		successor = null
		if (next?.searching == true) {
			promote(next)
			LOG.debug("Continuing with the successor search planned during replay")
		}
		when {
			planned != null -> if (!with(walk.admission) { resume(planned) }) with(walk) { planTrajectory() }
			next?.searching == true -> walk.awaitingSuccessor()
			else -> with(walk) { planTrajectory() }
		}
	}

	fun SafeContext.takeSuccessorEarly(replay: Replay, observed: MovementSimulationState): Boolean {
		val next = successor?.takeUnless { it.joins } ?: return false
		val path = next.path ?: return false
		if (!TrajectoryExecutionCursor(path.plan).continuesFrom(observed)) return false
		LOG.debug(
			"Took the successor at frame {} of {} instead of waiting out the still tail",
			replay.cursor.nextFrame, replay.path.plan.tape.frameCount,
		)
		resumeAfterHold()
		return true
	}

	fun SafeContext.retryFailedSuccessor() {
		val failed = successorFailedAt ?: return
		if (successor != null || deadEnd == null || walk.replay?.path?.partial != true) return
		if (walk.journey?.world?.revision == failed) return
		successorFailedAt = null
		LOG.debug("Retrying the successor search after the world changed")
		planSuccessor()
	}

	val repairs: Boolean get() = current?.job?.improving == false

	fun SafeContext.retargeted() {
		if (current?.job?.improving == true) cancel()
		dropSuccessor()
		if (current == null && walk.replay != null) planSuccessor()
	}

	fun SafeContext.planSuccessor() {
		if (successor?.pending == true) return
		val running = walk.replay?.path ?: return
		val terminal = running.plan.frames.lastOrNull()?.state ?: return
		val request = walk.request

		val preparation = when (
			val prepared = preparePlanning(
				player, request, walk.goal, walk.remainingWaypoints(), initialOverride = terminal, heading = walk.request.heading,
			)
		) {
			is PlanningPreparationResult.Ready -> prepared.preparation
			is PlanningPreparationResult.Failed -> {
				LOG.debug("Successor planning declined: {}", prepared.reason)
				return
			}
		}

		val successorJourney = walk.journey?.takeIf { it.compatibleWith(preparation) } ?: return
		launch(Successor().also { successor = it }.session, preparation, successorJourney, resumed = true)
	}

	private fun SafeContext.published(session: PlanningSession, path: PublishedPath, running: Boolean) {
		if (!walk.active) return
		successor?.takeIf { it.session === session }?.let {
			it.path = path
			return
		}
		if (session !== current) return
		when {
			walk.replay != null && running -> with(walk.admission) { adopt(path) }
			walk.replay == null && walk.alignment.pendingPath != null -> walk.alignment.beginAligning(path)
			walk.replay == null && !running -> with(walk.admission) { begin(path) }
			else -> session.refuse(path.publicationSequence.toLong())
		}
	}

	private fun SafeContext.completed(session: PlanningSession, result: PathPlanResult?, failure: Throwable?) {
		if (!walk.active) return
		val next = successor?.takeIf { it.session === session } ?: return completePlanning(session, result, failure)
		if (failure == null && result is PathPlanResult.Planned) next.path = result.path
		next.searching = false
		if (!next.joins && (failure != null || result is PathPlanResult.Failed) && (next.path?.safeAnchorFrame ?: 0) == 0) {
			successor = null
			successorFailedAt = session.launchRevision
			LOG.debug("The successor search ended without a route ({}); dropping its tape", (result as? PathPlanResult.Failed)?.reason ?: failure?.message)
			return
		}
		if (!next.pending && !next.joins) successor = null
	}

	private fun SafeContext.launch(session: PlanningSession, preparation: PlanningPreparation, journey: PlanningJourney, resumed: Boolean) {
		journey.world.advance()
		session.launchRevision = journey.world.revision
		val job = PlanningJob(
			preparation = preparation,
			journey = journey,
			cancelled = { session.isCancelled },
			execution = session,
			publish = { path, running -> mc.execute { published(session, path, running) } },
			rehearsal = walk.rehearsal.takeIf { session === current },
			onRehearsal = { point, path -> mc.execute { rehearsed(session, point, path) } },
			onRehearsalProgress = { progress -> rehearsalProgress(session, progress) },
			resumed = resumed,
			diagnostics = { walk.diagnostics.takeIf { session.reports } },
		)
		session.job = job
		if (session === current) lastJob = job
		job.start().whenCompleteAsync({ result, failure -> completed(session, result, failure) }, mc)
	}

	private fun Throwable.rootMessage(): String {
		var root = this
		while (root.cause != null && root.cause !== root) root = root.cause!!
		return root.message ?: root::class.simpleName ?: "unknown error"
	}

	private class Successor(val joinFrame: Int = -1) {
		val session = PlanningSession(attached = false)
		var path: PublishedPath? = null
		var searching = true

		val joins: Boolean get() = joinFrame >= 0

		val pending: Boolean get() = searching || path != null
	}

	private companion object {
		const val WAYPOINT_UNDERFOOT_BLOCKS = 1.5

		const val MAX_SESSION_RESTARTS = 3


		const val JOIN_LEAD_FRAMES = 10

		const val BRIDGE_SETTLE_FRAMES = 2
	}
}
