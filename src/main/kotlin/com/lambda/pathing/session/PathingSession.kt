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

import com.lambda.Lambda
import com.lambda.Lambda.LOG
import com.lambda.context.SafeContext
import com.lambda.interaction.manager.managers.rotating.rotationRequest
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.interaction.manager.managers.rotating.RotationMode
import com.lambda.pathing.core.HorizontalPoint
import com.lambda.pathing.core.Stance
import com.lambda.pathing.debug.GraphViewLimits
import com.lambda.pathing.debug.PlanDump
import com.lambda.pathing.debug.PlanningDiagnostics
import com.lambda.pathing.execution.TrajectoryExecutionCursor
import com.lambda.pathing.movement.control.holdInput
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.physics.inCurrent
import com.lambda.pathing.physics.live.LiveSimulationEnvironment
import com.lambda.pathing.planning.PlanningJourney
import com.lambda.pathing.planning.Rehearsal
import com.lambda.pathing.planning.planned
import com.lambda.pathing.planning.resolveGoalStance
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.search.plan.TrajectoryPlan
import com.lambda.pathing.session.replay.AlignmentController
import com.lambda.pathing.session.replay.ExecutionDriver
import com.lambda.pathing.session.replay.Replay
import com.lambda.pathing.session.replay.TapeAdmission
import com.lambda.threading.runSafeAutomated
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.CommunicationUtils.warn
import net.minecraft.block.Blocks
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.util.math.Vec3d

class PathingSession internal constructor(
	internal val request: PathingRequest,
	journey: PlanningJourney?,
	private val waypointRoute: WaypointRoute,
	private val spares: SpareJourneys,
) {
	val diagnostics = PlanningDiagnostics(object : PlanningDiagnostics.Wants {
		private val render get() = request.pathingRenderConfig
		override val planning get() = PathingManager.hudWatching || render.enabled && (render.renderPlanning || render.renderCandidates || render.renderGraph)
		override val tree get() = render.enabled && render.renderSearchTree
		override val graph get() = render.enabled && (render.renderGraph || render.renderFlow)
		override val graphLimits get() =
			if (render.renderGraph) GraphViewLimits(render.graphRadius, render.graphCellBudget, render.graphEdgeBudget)
			else GraphViewLimits(render.fieldRadius, FIELD_CELLS, FIELD_CELLS, descentOnly = true)
	})

	internal var journey: PlanningJourney? = null
		set(value) {
			field?.diagnostics = null
			value?.diagnostics = diagnostics
			field = value
		}

	init {
		this.journey = journey
	}

	sealed interface State {
		data object Idle : State

		data class Settling(val goal: String) : State
		data class Planning(val goal: String) : State
		data class Rehearsing(val goal: String, val improvements: Int, val bestFrames: Int?, val finished: Boolean) : State
		data class Aligning(val leg: Int, val yawError: Double) : State
		data class Executing(val frame: Int, val frames: Int, val leg: Int) : State

		data class Complete(val frames: Int, val legs: Int) : State
		data class Failed(val reason: String) : State
	}

	@Volatile
	var state: State = State.Idle
		private set

	internal val telemetry = WalkTelemetry()

	internal val heartbeat = SessionHeartbeat()

	internal var active = true
		private set


	internal var leg = 0

	internal var goal: Stance = request.goal
		private set

	internal var passedWaypoints = 0

	internal fun remainingWaypoints(): List<Stance> = request.waypoints.drop(passedWaypoints)

	internal var replay: Replay? = null

	internal var rehearsal: Rehearsal? = request.rehearsal?.let(::Rehearsal)

	internal var performPending = false

	internal var tickInput: MovementSimulationInput? = null
		private set

	internal fun stand() {
		tickInput = Lambda.mc.player?.let(::standingInput) ?: ALIGNMENT_INPUT
	}

	private fun settling() {
		stand()
		state = State.Settling(goalLabel())
	}

	internal fun planning() {
		state = rehearsal?.let { State.Rehearsing(goalLabel(), it.history.size, it.bestFrames, finished = false) } ?: State.Planning(goalLabel())
	}

	internal fun awaitingSuccessor() {
		state = State.Planning(goalLabel())
	}

	internal fun rehearsing(improvements: Int, bestFrames: Int, finished: Boolean) {
		state = State.Rehearsing(goalLabel(), improvements, bestFrames, finished)
	}

	internal fun aligning(lookError: Double) {
		state = State.Aligning(leg + 1, lookError)
	}

	internal fun executing(path: PublishedPath, frame: Int) {
		state = State.Executing(frame, path.plan.tape.frameCount, leg)
	}

	internal fun executing(path: PublishedPath, frame: Int, input: MovementSimulationInput) {
		tickInput = input
		executing(path, frame)
	}

	internal fun leaveReplay() {
		replay = null
		tickInput = null
	}

	internal fun arrived(path: PublishedPath) {
		leaveReplay()
		state = State.Complete(path.plan.tape.frameCount, leg)
	}

	internal var afloatStart: AfloatStart? = null

	private var recoveryStreak = 0
	private var unexplained = 0
	private var unexplainedAt = 0
	private var recoveredAt: Vec3d? = null

	internal val alignment = AlignmentController(this)
	internal val launcher = PlanningLauncher(this)
	internal val admission = TapeAdmission(this)
	internal val execution = ExecutionDriver(this)

	fun telemetry(): Telemetry = telemetry.snapshot().copy(
		leg = leg,
		queuedWaypoints = remainingWaypoints().size + waypointRoute.queuedWaypoints,
		sessionRestarts = launcher.restarts,
		rehearsal = rehearsal?.view(),
	)

	fun isFinished(request: PathingRequest): Boolean = !(active && this.request === request)

	fun SafeContext.start() {
		assertClientThread()
		if (request.rotationConfig.rotationMode == RotationMode.Silent) {
			return fail(
				"rotation mode Silent cannot steer movement: it nulls movementYaw, " +
						"so the body would follow the camera instead of the plan. Use Sync or Lock.",
			)
		}
		planTrajectory()
	}

	internal val steersRotation: Boolean get() = active && (replay != null || state is State.Aligning)

	fun SafeContext.tick() {
		assertClientThread()
		if (!active) return
		journey?.coarse?.viewer = player.pos
		advanceWorld()
		if (!active) return
		with(heartbeat) { beat(this@PathingSession) }
		if (mc.isPaused) return
		if (performPending) {
			performPending = false
			perform()
		}
		if (state is State.Rehearsing && rehearsal?.performing != true) return
		if (state is State.Settling) return with(alignment) { settle() }
		if (state is State.Planning) return tread()
		if (state is State.Aligning) return with(alignment) { align() }

		waypointRoute.primeNextLeg(player, request, replay?.path)
		with(execution) { tickExecution() }
	}

	fun SafeContext.inputForThisTick(): MovementSimulationInput? {
		assertClientThread()
		val input = tickInput?.takeIf { active } ?: return null
		FlightPermissionHold.hold()

		val replay = replay
		if (replay != null && replay.cursor.awaitingObservation) {
			val path = replay.path
			val frame = replay.cursor.nextFrame
			with(admission) { executionEnvironmentDeviation(path, nextFrame = frame) }?.let { deviation ->
				with(execution) { reject(path, frame, deviation, observe(path.plan, frame), afterInput = false) }
				return null
			}
		}
		return input
	}

	fun SafeContext.useForThisTick() {
		assertClientThread()
		if (!active) return
		val replay = replay?.takeIf { it.cursor.awaitingObservation && !it.holding } ?: return
		val frame = replay.cursor.nextFrame
		val use = replay.path.plan.tape[frame].use ?: return
		if (replay.usedFrame == frame) return
		replay.usedFrame = frame
		with(execution) { use(replay, frame, use) }
	}

	fun cancel() {
		assertClientThread()
		if (active) dumpEvent("cancel", "cancelled at ${Lambda.mc.player?.blockPos} while ${state::class.simpleName}")
		release()
		if (state !is State.Complete && state !is State.Failed) state = State.Idle
	}

	internal fun release(park: Boolean = false) {
		launcher.cancel()
		active = false
		val parked = journey?.takeIf { park && request.waypoints.isEmpty() && rehearsal == null }
		if (parked != null) spares.park(parked) else journey?.cancel()
		journey = null
	}

	internal fun SafeContext.retarget(goal: Stance): Boolean {
		if (!active || rehearsal != null || request.waypoints.isNotEmpty()) return false
		if (state is State.Complete || state is State.Failed) return false
		val resolved = resolveGoalStance(player, goal)
		if (resolved == this@PathingSession.goal) return true
		val journey = journey
		if (journey != null && !journey.retarget(resolved)) return false
		this@PathingSession.goal = resolved
		with(launcher) { retargeted() }
		return true
	}

	internal fun faceStart(plan: TrajectoryPlan) =
		face(plan.initialState.rotation.yaw, plan.initialState.rotation.pitch.takeIf { plan.usesBlocks })

	internal fun face(target: Double, pitch: Double? = null) {
		request.runSafeAutomated {
			RotationManager.actingAs(this@PathingSession) {
				if (pitch == null) rotationRequest { yaw(target); exact() }.submit()
				else rotationRequest { rotation(target, pitch); exact() }.submit()
			}
		}
	}

	internal fun takeJourney(): PlanningJourney? = journey.also { journey = null }

	internal fun SafeContext.perform() {
		val rehearsed = rehearsal ?: return
		if (rehearsed.performing) return
		val best = rehearsed.best
		if (best == null) {
			if (!rehearsed.performRequested) info("Walking as soon as the rehearsal spine is ready.", PATHING_SOURCE)
			rehearsed.performRequested = true
			return
		}
		rehearsed.performRequested = true
		if (!with(alignment) { atRest() }) {
			alignment.beginSettling()
			settling()
			return
		}
		if (!TrajectoryExecutionCursor(best.plan).startsFrom(MovementSimulationState.from(player))) {
			rehearsal = null
			info(
				"Moved %.2f blocks from where the rehearsal starts; planning from here.".format(with(alignment) { startDrift(best) }),
				PATHING_SOURCE,
			)
			return planTrajectory()
		}
		rehearsed.performRequested = false
		rehearsed.performing = true
		with(admission) { begin(best) }
	}

	internal fun SafeContext.startAtRest() {
		if (rehearsal?.let { it.performRequested && it.best != null } == true) return perform()
		with(launcher) { capturePlan() }
	}

	internal fun SafeContext.planTrajectory() {
		if (afloat()) return with(launcher) { capturePlan() }
		if (player.abilities.flying) {
			if (Lambda.mc.interactionManager?.isFlyingLocked == true) return fail("cannot walk while flight is locked")
			player.abilities.flying = false
			player.sendAbilitiesUpdate()
		}
		if (!with(alignment) { atRest() }) {
			alignment.beginSettling()
			settling()
			return
		}
		with(launcher) { capturePlan() }
	}

	internal fun advanceWorld() {
		if (state is State.Planning) alignment.holdPlanningYaw()
		if (!active) return
		journey?.world?.advance()
	}

	internal fun dumpEvent(kind: String, note: String, execution: PlanDump.ExecutionTrace? = replayTrace(), force: Boolean = false) {
		val now = System.currentTimeMillis()
		if (!force && now - lastEventDump < EVENT_DUMP_INTERVAL_MILLIS) return
		val job = launcher.current?.job ?: launcher.lastJob ?: return
		lastEventDump = now
		job.dumpEvent(kind, note, execution)
	}

	private fun replayTrace(): PlanDump.ExecutionTrace? {
		val running = replay ?: return null
		val observed = Lambda.mc.player?.let { MovementSimulationState.from(it) }
		return PlanDump.ExecutionTrace.of(running.path.plan, running.cursor.nextFrame, afterInput = false, observed)
	}

	private var lastEventDump = 0L

	internal fun SafeContext.stopIfHungry() {
		val config = request.pathingConfig
		val food = player.hungerManager.foodLevel
		if (!active || !config.stopWhenHungry || food > config.stopFoodLevel || player.abilities.invulnerable) return
		fail("hungry: the food level dropped to $food (Stop When Hungry at ${config.stopFoodLevel})")
	}

	internal fun SafeContext.died(cause: String) {
		val position = player.blockPos.let { "(${it.x}, ${it.y}, ${it.z})" }
		val progress = replay?.let { " at frame ${it.cursor.nextFrame} of ${it.path.plan.frames.size}" } ?: ""
		val report = "death: the player died at $position$progress while ${state::class.simpleName}: $cause"
		LOG.warn("Pathing stopped by death toward {}: {}", goal, report)
		if (active && launcher.current?.job == null && launcher.lastJob == null) LOG.warn("No planning job to dump the death from")
		dumpEvent("death", report, force = true)
		fail("the player died: $cause")
	}

	internal fun SafeContext.fail(reason: String) {
		if (active) dumpEvent("stopped", reason)
		telemetry.record("stop", reason.headline(), player.pos)
		val goal = if (active) this@PathingSession.goal else telemetry.published?.finalGoal
		val position = player.blockPos.let { "(${it.x}, ${it.y}, ${it.z})" }
		val destination = goal?.let { " toward $it" } ?: ""
		val walked = if (active) leg else 0
		if (waypointRoute.queuedWaypoints > 0) {
			warn("Dropping ${waypointRoute.queuedWaypoints} queued route waypoint(s): this leg failed.", PATHING_SOURCE)
		}
		waypointRoute.drop()
		release()
		state = State.Failed(reason)
		LOG.warn("Pathing stopped {} at {}{}: {}", if (walked == 0) "before the walk" else "mid-walk", position, destination, reason)
		warn("Stopped at $position$destination: ${reason.headline()}", PATHING_SOURCE)
	}

	internal fun SafeContext.recoverOrFail(reason: String) {
		if (recoveredAt?.let { player.pos.distanceTo(it) <= RECOVERY_PROGRESS_BLOCKS } != true) recoveryStreak = 0
		if (recoveryStreak >= MAX_RECOVERY_STREAK) return fail(reason)
		recoveryStreak++
		recoveredAt = player.pos
		recover(reason, resumeRoute = true)
	}

	internal fun mayAbsorbUnexplained(tick: Int): Boolean {
		if (tick - unexplainedAt !in 0 until UNEXPLAINED_CLEAR_TICKS) unexplained = 0
		return unexplained < MAX_UNEXPLAINED_STREAK
	}

	internal fun absorbedUnexplained(tick: Int) {
		unexplained++
		unexplainedAt = tick
	}

	private var setbacks = 0
	private var setbackAt: Vec3d? = null

	internal fun SafeContext.maySetBack(): Boolean {
		if (setbackAt?.let { player.pos.distanceTo(it) <= SETBACK_PROGRESS_BLOCKS } != true) setbacks = 0
		return setbacks < MAX_SETBACKS_IN_PLACE
	}

	internal fun SafeContext.setBack() {
		setbacks++
		setbackAt = player.pos
	}

	internal fun SafeContext.recover(reason: String, resumeRoute: Boolean = false) {
		if (!active) return fail(reason)
		rehearsal = rehearsal?.takeIf { it.performing && (replay?.cursor?.nextFrame ?: 0) == 0 && it.restarts < MAX_REHEARSAL_RESTARTS }?.also {
			it.restarts++
			it.performing = false
			it.performRequested = true
		}
		launcher.reset()
		launcher.resumeRoute = resumeRoute
		replay = null
		alignment.reset()
		stand()
		telemetry.countRecovery()
		telemetry.record("replan", reason.headline(), player.pos)
		state = State.Settling(goalLabel())
		LOG.debug("Replanning after the certified environment changed: {}", reason)
		warn("Replanning: ${reason.headline()}", PATHING_SOURCE)
	}

	private fun String.headline(): String = substringBefore(';')

	internal fun continueRoute() {
		waypointRoute.continueNext()
	}

	internal fun goalLabel(): String = goal.toString()

	private var liveProfileAge = Int.MIN_VALUE
	private var liveProfileCache: PlayerPhysicsProfile? = null

	internal fun SafeContext.liveProfile(): PlayerPhysicsProfile {
		val cached = liveProfileCache
		if (cached != null && liveProfileAge == player.age) return cached
		return PlayerPhysicsProfile.capture(player).planned(request.pathingConfig, player).also {
			liveProfileCache = it
			liveProfileAge = player.age
		}
	}

	private fun assertClientThread() {
		check(Lambda.mc.isOnThread) { "PathingSession must be driven from the client thread" }
	}

	internal fun SafeContext.afloat(): Boolean = player.isTouchingWater && !player.isOnGround

	internal fun SafeContext.airborne(): Boolean = !player.isOnGround && !player.isTouchingWater && !player.isClimbing

	internal fun SafeContext.inCurrent(): Boolean =
		player.isTouchingWater && inCurrent(LiveSimulationEnvironment(player.entityWorld, player), MovementSimulationState.from(player))

	internal fun SafeContext.tread() {
		val start = afloatStart ?: return
		val held = start.state.rotation
		tickInput = if (start.holding) {
			val center = start.state.position
			holdInput(HorizontalPoint(center.x, center.y, center.z), MovementSimulationState.from(player), held)
		} else MovementSimulationInput(jump = player.isTouchingWater, rotation = held)
		face(held.yaw, held.pitch)
	}

	internal class AfloatStart(val state: MovementSimulationState, val age: Int, val holding: Boolean)

	internal companion object {
		const val MAX_RECOVERY_STREAK = 8
		const val MAX_UNEXPLAINED_STREAK = 3
		const val MAX_SETBACKS_IN_PLACE = 4
		const val SETBACK_PROGRESS_BLOCKS = 1.0
		const val UNEXPLAINED_CLEAR_TICKS = 40

		const val EVENT_DUMP_INTERVAL_MILLIS = 2_000L

		const val RECOVERY_PROGRESS_BLOCKS = 16.0

		const val MAX_REHEARSAL_RESTARTS = 2

		const val PATHING_SOURCE = "Pathing"

		val ALIGNMENT_INPUT = MovementSimulationInput()

		val TREAD_WATER_INPUT = MovementSimulationInput(jump = true)

		val HOLD_CLIMB_INPUT = MovementSimulationInput(sneak = true)

		fun holdsClimb(player: ClientPlayerEntity): Boolean =
			player.isClimbing && !player.isOnGround && !player.isTouchingWater && !player.blockStateAtPos.isOf(Blocks.SCAFFOLDING)

		fun standingInput(player: ClientPlayerEntity): MovementSimulationInput = when {
			holdsClimb(player) -> HOLD_CLIMB_INPUT
			else -> ALIGNMENT_INPUT
		}

		const val FIELD_CELLS = 8192
	}
}
