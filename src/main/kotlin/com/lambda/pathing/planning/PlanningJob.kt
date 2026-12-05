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

package com.lambda.pathing.planning

import com.lambda.Lambda.LOG
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.core.PlannerThreads
import com.lambda.pathing.debug.PlanDump
import com.lambda.pathing.debug.PlanningDiagnostics
import com.lambda.pathing.rollout.TrajectoryDiagnostic
import com.lambda.pathing.rollout.TrajectoryRollout
import com.lambda.pathing.search.CandidatePath
import com.lambda.pathing.search.ExecutionFeedback
import com.lambda.pathing.search.SearchClock
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.SearchStats
import com.lambda.pathing.search.SearchTreeView
import com.lambda.pathing.search.SystemSearchClock
import com.lambda.pathing.search.plan.PlanLeg
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.world.snapshot.CellEdit
import java.util.concurrent.CompletableFuture

internal class PlanningJob(
	private val preparation: PlanningPreparation,
	private val journey: PlanningJourney,
	private val cancelled: () -> Boolean,
	private val execution: ExecutionFeedback,
	private val publish: (PublishedPath, Boolean) -> Unit,
	private val rehearsal: Rehearsal? = null,
	private val onRehearsal: (RehearsalPoint, PublishedPath) -> Unit = { _, _ -> },
	private val onRehearsalProgress: (String) -> Unit = {},
	private val resumed: Boolean = false,
	private val diagnostics: () -> PlanningDiagnostics? = { null },
) {
	private val world = journey.world
	private val coarse = journey.coarse
	private val leg = journey.firstLegFor(preparation)
	private val snapshot = world.snapshot.withEntities(world.snapshot.entityBodies)
	private val start = preparation.start
	private val goal = coarse.goal(leg)
	private val dumps = JobDumps(preparation, journey, snapshot, start, goal)
	private val improvement by lazy {
		PlanImprovement(
			preparation, journey.planner(leg).moves.catalog, snapshot, cancelled, execution, publish, rehearsal, onRehearsal,
			onProgress = {
				enter(it)
				onRehearsalProgress(it)
			},
			diagnostics = diagnostics,
		)
	}

	@Volatile
	var phase = "queued"
		private set

	@Volatile
	var phaseSince = System.currentTimeMillis()
		private set

	@Volatile
	var stats: SearchStats? = null
		private set

	@Volatile
	var statsAt = 0L
		private set

	@Volatile
	var publications = 0
		private set

	@Volatile
	var improving = false
		private set

	private val probe = object : SearchProbe {
		override val candidatesEnabled: Boolean get() = diagnostics()?.candidatesEnabled == true

		override val treeEnabled: Boolean get() = diagnostics()?.treeEnabled == true

		override fun tree(view: SearchTreeView) {
			diagnostics()?.tree(view)
		}

		override fun stats(view: SearchStats) {
			record(view)
			diagnostics()?.stats(view)
		}

		override fun attempt(rollout: TrajectoryRollout, certified: Boolean, diagnostic: TrajectoryDiagnostic?) {
			diagnostics()?.attempt(rollout, certified, diagnostic)
		}

		override fun candidates(lines: List<CandidatePath>) {
			diagnostics()?.candidates(lines)
		}
	}

	private fun record(view: SearchStats) {
		stats = view
		statsAt = System.currentTimeMillis()
	}

	private fun routed(route: CoarseRoutePlan) {
		diagnostics()?.publishRoute(route)
	}

	private fun enter(next: String) {
		phase = next
		phaseSince = System.currentTimeMillis()
	}

	fun start(): CompletableFuture<PathPlanResult> {
		val result = CompletableFuture<PathPlanResult>()
		PlannerThreads.thread("NeoLambda-PathPlanner") {
			try {
				result.complete(run())
			} catch (failure: Throwable) {
				result.completeExceptionally(failure)
			}
		}.start()
		return result
	}

	private fun run(): PathPlanResult = if (cancelled()) PathPlanResult.Cancelled else plan()

	private fun plan(): PathPlanResult {
		val began = System.nanoTime()
		enter("awaiting a coarse route from $start")
		val frame = (if (resumed) coarse.resumable(leg, start, SpeedClass.of(preparation.initial.velocity.horizontalLength())) else null)
			?: coarse.awaitRoute(leg, start, cancelled)
		if (cancelled()) return PathPlanResult.Cancelled.also { enter("cancelled") }
		if (frame == null) return noRoute().also { enter("no coarse route") }
		enter("searching")
		diagnostics()?.publishRoute(frame.route)
		val routeMillis = (System.nanoTime() - began) / 1_000_000L
		val sinceRequest = System.currentTimeMillis() - preparation.startedMillis
		val entities = snapshot.entityBodies.all().size
		diagnostics()?.publishStartup(PlanningDiagnostics.StartupSample(routeMillis, sinceRequest, entities))
		LOG.debug(
			"Planning startup {} -> {}: coarse route of {} nodes to {} after {} ms, since-request={} ms; terrain: {}; entities: {}; coarse: {}",
			start, goal, frame.route.nodes.size, frame.route.goal, routeMillis, sinceRequest, world.terrainLedger(), entities, coarse.startup(),
		)
		if (rehearsal != null) return rehearse(frame).also { enter("finished: ${it::class.simpleName}") }
		return CoarseFollower(coarse, world, snapshot, leg, frame, preparation.initial.air, preparation.profile.canDrown, keepsWalkedFrames = preparation.liveImprover, onRoute = ::routed).use { follower ->
			walk(follower).also {
				enter("finished: ${it::class.simpleName}")
				dumps.outcome(it, follower)
			}.let { improveLive(it, follower) }
		}
	}

	private fun rehearse(first: CoarseService.Frame): PathPlanResult {
		val began = System.currentTimeMillis()
		var planLegs: List<PlanLeg>? = null
		var outcome: PathPlanResult = PathPlanResult.Cancelled
		var holdTicks = 0L
		for ((attempt, micros) in SPINE_MICROS_PER_EXPANSION.withIndex()) {
			if (cancelled()) return PathPlanResult.Cancelled
			val frame = if (attempt == 0) first else coarse.awaitRoute(leg, start, cancelled) ?: break
			enter("rehearsing the spine at $micros us per expansion")
			onRehearsalProgress(if (attempt == 0) "planning the spine" else "planning the spine, attempt ${attempt + 1}")
			val pacing = VirtualPacing(micros)
			outcome = CoarseFollower(coarse, world, snapshot, leg, frame, preparation.initial.air, preparation.profile.canDrown, keepsWalkedFrames = true, onRoute = ::routed).use { follower ->
				horizon(follower, pacing, pacing, publish = { path, _ -> pacing.offer(path) }) {
					LOG.debug("Rehearsal spine at {} us {} -> {}: {} {}", micros, start, preparation.finalGoal, it, follower.ledger)
				}.also {
					dumps.outcome(it, follower)
					planLegs = follower.planLegs(leg)
				}
			}
			holdTicks = pacing.holdTicks
			if ((outcome as? PathPlanResult.Planned)?.path?.partial == false || outcome == PathPlanResult.Cancelled) break
		}
		val spine = (outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial } ?: return outcome
		LOG.debug("Rehearsal spine: {} frames in {} ms, {} hold ticks", spine.plan.tape.frameCount, System.currentTimeMillis() - began, holdTicks)
		onRehearsal(RehearsalPoint(System.currentTimeMillis() - began, spine.plan.tape.frameCount, "spine"), spine)
		val legs = planLegs ?: return PathPlanResult.Planned(spine)
		return improvement.run(spine, legs, began, live = false)
	}

	private fun improveLive(outcome: PathPlanResult, follower: CoarseFollower): PathPlanResult {
		if (!preparation.liveImprover || cancelled()) return outcome
		val path = (outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial } ?: return outcome
		if (execution.cursorFrame() == null) return outcome
		val legs = follower.planLegs(leg) ?: return outcome
		improving = true
		return improvement.run(path, legs, preparation.startedMillis, live = true, published = path.publicationSequence <= publications)
	}

	fun dumpEvent(kind: String, note: String, execution: PlanDump.ExecutionTrace?) = dumps.event(kind, note, execution)

	private fun noRoute(): PathPlanResult {
		val reason = coarse.failure(leg, start) ?: "no coarse route to the goal"
		LOG.warn("No coarse route {} -> {}: {}", start, goal, reason)
		dumps.write("no-route", reason)
		return PathPlanResult.Failed(reason)
	}

	private fun walk(follower: CoarseFollower): PathPlanResult = horizon(
		follower, execution, SystemSearchClock(),
		publish = { path, running ->
			publications++
			publish(path, running)
		},
	) {
		LOG.debug("Trajectory search {} -> {}: {} {}", start, preparation.finalGoal, it, follower.ledger)
		diagnostics()?.publishExhaustion(it)
	}

	private fun horizon(
		follower: CoarseFollower,
		feedback: ExecutionFeedback,
		clock: SearchClock,
		publish: (PublishedPath, Boolean) -> Unit,
		onConcluded: (SearchStats) -> Unit,
	): PathPlanResult = walkHorizon(
		follower.route, journey.planner(leg), preparation.initial, preparation.profile, snapshot, preparation.seedConfig, feedback,
		publish = publish,
		started = preparation.startedMillis,
		searchConfig = preparation.searchConfig,
		world = follower,
		clock = clock,
		cancelled = cancelled,
		finalGoal = preparation.finalGoal,
		field = follower.field,
		probe = probe,
		onConcluded = {
			record(it)
			onConcluded(it)
		},
		legs = follower,
		parallelism = preparation.plannerThreads,
		rootEdits = rootEdits(),
	)

	private fun rootEdits(): List<CellEdit> = if (preparation.seedConfig.closeDoors) journey.changedToggles() else emptyList()

	private companion object {
		val SPINE_MICROS_PER_EXPANSION = longArrayOf(83, 70, 100, 60, 120)
	}
}
