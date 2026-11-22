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
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.core.PlannerThreads
import com.lambda.pathing.debug.ImprovementDiff
import com.lambda.pathing.debug.PlanDump
import com.lambda.pathing.debug.PlanningDebugChannel
import com.lambda.pathing.search.ExecutionFeedback
import com.lambda.pathing.search.MotionPlanResult
import com.lambda.pathing.search.PlanImprover
import com.lambda.pathing.search.PlanLeg
import com.lambda.pathing.search.PlanRefiner
import com.lambda.pathing.search.PlanSegment
import com.lambda.pathing.search.PublishedPath
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.SearchStats
import com.lambda.pathing.search.VirtualPacing
import com.lambda.pathing.world.snapshot.CellEdit
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.random.Random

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
	val throughMobs: Boolean = false,
) {
	private val world = journey.world
	private val coarse = journey.coarse
	private val leg = journey.firstLegFor(preparation)
	private val snapshot = if (throughMobs) world.terrainSnapshot else world.snapshot
	private val start = preparation.start
	private val goal = coarse.goal(leg)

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

	private val probe = object : SearchProbe by PlanningDebugChannel {
		override fun stats(view: SearchStats) {
			record(view)
			PlanningDebugChannel.stats(view)
		}
	}

	private fun record(view: SearchStats) {
		stats = view
		statsAt = System.currentTimeMillis()
	}

	private fun enter(next: String) {
		phase = next
		phaseSince = System.currentTimeMillis()
	}

	fun start(): CompletableFuture<PathPlanResult> = CompletableFuture.supplyAsync(::run, PLANNER)

	private fun run(): PathPlanResult = if (cancelled()) PathPlanResult.Cancelled else plan()

	private fun plan(): PathPlanResult {
		val began = System.nanoTime()
		enter("awaiting a coarse route from $start")
		val frame = (if (resumed) coarse.resumable(leg, start, SpeedClass.of(preparation.initial.velocity.horizontalLength())) else null)
			?: coarse.awaitRoute(leg, start, cancelled)
		if (cancelled()) return PathPlanResult.Cancelled.also { enter("cancelled") }
		if (frame == null) return noRoute().also { enter("no coarse route") }
		enter("searching")
		PlanningDebugChannel.publishRoute(frame.route)
		LOG.info(
			"Planning startup {} -> {}: coarse route of {} nodes to {} after {} ms, since-request={} ms; terrain: {}",
			start, goal, frame.route.nodes.size, frame.route.goal, (System.nanoTime() - began) / 1_000_000L,
			System.currentTimeMillis() - preparation.startedMillis, world.terrainLedger(),
		)
		if (rehearsal != null) return rehearse(frame).also { enter("finished: ${it::class.simpleName}") }
		return CoarseFollower(coarse, world, snapshot, leg, frame, preparation.initial.air, preparation.profile.canDrown, keepsWalkedFrames = preparation.liveImprover, avoidsMobs = !throughMobs).use { follower ->
			walk(follower).let { if (it is PathPlanResult.Failed && !throughMobs && mobsOnRoute(follower)) it.copy(mobs = true) else it }.also {
				enter("finished: ${it::class.simpleName}")
				dumpOutcome(it, follower)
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
			outcome = CoarseFollower(coarse, world, snapshot, leg, frame, preparation.initial.air, preparation.profile.canDrown, keepsWalkedFrames = true).use { follower ->
				walkHorizon(
					follower.route, journey.planner(leg), preparation.initial, preparation.profile, snapshot, preparation.seedConfig, pacing,
					publish = { path, _ -> pacing.offer(path) },
					started = preparation.startedMillis,
					searchConfig = preparation.searchConfig,
					world = follower,
					clock = pacing,
					cancelled = cancelled,
					finalGoal = preparation.finalGoal,
					field = follower.field,
					probe = probe,
					onConcluded = {
						record(it)
						LOG.info("Rehearsal spine at {} us {} -> {}: {} {}", micros, start, preparation.finalGoal, it, follower.ledger)
					},
					legs = follower,
					parallelism = preparation.plannerThreads,
					rootEdits = rootEdits(),
				).also {
					dumpOutcome(it, follower)
					planLegs = follower.planLegs(leg)
				}
			}
			holdTicks = pacing.holdTicks
			if ((outcome as? PathPlanResult.Planned)?.path?.partial == false || outcome == PathPlanResult.Cancelled) break
		}
		val spine = (outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial } ?: return outcome
		LOG.info("Rehearsal spine: {} frames in {} ms, {} hold ticks", spine.plan.tape.frameCount, System.currentTimeMillis() - began, holdTicks)
		onRehearsal(RehearsalPoint(System.currentTimeMillis() - began, spine.plan.tape.frameCount, "spine"), spine)
		val legs = planLegs ?: return PathPlanResult.Planned(spine)
		return improve(spine, legs, began, live = false)
	}

	private fun improveLive(outcome: PathPlanResult, follower: CoarseFollower): PathPlanResult {
		if (!preparation.liveImprover || cancelled()) return outcome
		val path = (outcome as? PathPlanResult.Planned)?.path?.takeUnless { it.partial } ?: return outcome
		if (execution.cursorFrame() == null) return outcome
		val legs = follower.planLegs(leg) ?: return outcome
		return improve(path, legs, preparation.startedMillis, live = true)
	}

	private fun improve(spine: PublishedPath, legs: List<PlanLeg>, began: Long, live: Boolean): PathPlanResult =
		PlanRefiner(
			journey.planner(leg).moves.catalog, legs, preparation.initial, preparation.profile, snapshot, preparation.seedConfig,
			preparation.plannerThreads, cancelled,
		).use { refiner -> improve(refiner, spine, legs, began, live) }

	private fun improve(refiner: PlanRefiner, spine: PublishedPath, legs: List<PlanLeg>, began: Long, live: Boolean): PathPlanResult {
		val label = if (live) "Live improver" else "Rehearsal improver"
		var plan = PlanRefiner.Plan(spine.plan.segments, spine.legTouches)
		var best = spine
		val versions = HashMap<Int, Pair<PlanRefiner.Plan, PublishedPath>>()
		versions[spine.publicationSequence] = plan to spine
		val offered = HashSet<Int>()
		val improver = PlanImprover(refiner, plan, Random(System.nanoTime()))
		var improvedAt = System.currentTimeMillis()
		var certifyFailures = 0
		while (!cancelled()) {
			val performing = live || rehearsal?.performing == true
			var minFrame = 0
			if (performing) {
				val runningSequence = execution.adoptedSequence().toInt()
				versions.keys.removeIf { it < runningSequence }
				val running = versions[runningSequence]
				if (running != null && best.publicationSequence > runningSequence) {
					if (execution.refusedSequence() >= best.publicationSequence) {
						plan = running.first
						best = running.second
						improver.reset(plan)
					} else if (offered.add(best.publicationSequence)) {
						publish(best, true)
					}
				}
				minFrame = (execution.cursorFrame() ?: if (live) break else 0) + LIVE_REFINE_LEAD_FRAMES
				if (plan.segments.none { it is PlanSegment.Move && it.startFrame >= minFrame }) break
			} else if (System.currentTimeMillis() - improvedAt > IMPROVER_PATIENCE_MILLIS) break
			val progress = "improving: ${plan.frames} frames after ${improver.iterations} tries"
			enter(progress)
			onRehearsalProgress(progress)
			if (improver.iterations % IMPROVER_LOG_TRIES == 0) {
				LOG.info("{}: {} frames after {} tries, outcomes {}, certify failures {}, grafts {}", label, plan.frames, improver.iterations, refiner.outcomes, certifyFailures, refiner.grafts)
			}
			val improved = improver.step(minFrame, annealing = !performing)
			rehearsal?.temperature = improver.temperature.takeUnless { performing }
			if (improved == null) continue
			val certified = refiner.certify(improved)
			if (certified == null) {
				certifyFailures++
				LOG.info("{}: a {}-frame candidate failed certification", label, improved.frames)
				improver.reset(plan)
				continue
			}
			plan = improved
			val previous = best
			best = stamp(certified, best.publicationSequence + 1)
			PlanningDebugChannel.publishImprovement(ImprovementDiff.of(previous.plan, best.plan))
			improvedAt = System.currentTimeMillis()
			LOG.info("{} improved to {} frames after {} tries, {} ms", label, plan.frames, improver.iterations, System.currentTimeMillis() - began)
			versions[best.publicationSequence] = plan to best
			onRehearsal(RehearsalPoint(System.currentTimeMillis() - began, best.plan.tape.frameCount, "try ${improver.iterations}"), best)
			if (performing && offered.add(best.publicationSequence)) publish(best, true)
		}
		LOG.info("{} finished: {} -> {} frames, {} expansions, {} grafts", label, spine.plan.tape.frameCount, best.plan.tape.frameCount, refiner.expansions, refiner.grafts)
		return PathPlanResult.Planned(best)
	}

	private fun stamp(certified: MotionPlanResult.Success, sequence: Int) = PublishedPath(
		route = certified.sourceRoute,
		plan = certified.plan,
		safeAnchorStance = certified.safeAnchorStance,
		safeAnchorFrame = certified.safeAnchorFrame,
		attempts = certified.attemptCount,
		planMillis = System.currentTimeMillis() - preparation.startedMillis,
		finalGoal = preparation.finalGoal,
		partial = false,
		publicationSequence = sequence,
		legTouches = certified.legTouches,
	)

	private fun mobsOnRoute(follower: CoarseFollower): Boolean = follower.route.passes(world.obstacleCells)

	private fun noRoute(): PathPlanResult {
		val reason = coarse.failure(leg, start) ?: "no coarse route to the goal"
		LOG.warn("No coarse route {} -> {}: {}", start, goal, reason)
		dump("no-route", reason)
		return PathPlanResult.Failed(reason)
	}

	private fun walk(follower: CoarseFollower): PathPlanResult = walkHorizon(
		follower.route, journey.planner(leg), preparation.initial, preparation.profile, snapshot, preparation.seedConfig, execution,
		publish = { path, running ->
			publications++
			publish(path, running)
		},
		started = preparation.startedMillis,
		searchConfig = preparation.searchConfig,
		cancelled = cancelled,
		finalGoal = preparation.finalGoal,
		world = follower,
		field = follower.field,
		probe = probe,
		onConcluded = {
			record(it)
			LOG.info("Trajectory search {} -> {}: {} {}", start, preparation.finalGoal, it, follower.ledger)
			PlanningDebugChannel.publishExhaustion(it)
		},
		legs = follower,
		parallelism = preparation.plannerThreads,
		rootEdits = rootEdits(),
	)

	private fun rootEdits(): List<CellEdit> = if (preparation.seedConfig.closeDoors) journey.changedToggles() else emptyList()

	private fun dumpOutcome(outcome: PathPlanResult, follower: CoarseFollower) {
		if (outcome is PathPlanResult.Failed) {
			val note = buildString {
				append(outcome.reason)
				append("; route ").append(follower.route.nodes.joinToString(" "))
				append("; anchors ").append(follower.anchorCount)
			}
			dump("failed plan", note)
		}
		if (outcome is PathPlanResult.Planned && preparation.dumpAllPlans) {
			val path = outcome.path
			dump(
				"planned",
				"planned ${path.plan.frames.size} frames in ${System.currentTimeMillis() - preparation.startedMillis} ms; " +
						"${path.movementProfile()}; route ${path.route.nodes.joinToString(" ")}",
			)
		}
	}

	fun dumpEvent(kind: String, note: String, execution: PlanDump.ExecutionTrace?) {
		if (preparation.dumpDirectory == null || journey.terrain == null) return
		DUMPS.execute { dump(kind, "$kind: $note", execution) }
	}

	private fun dump(kind: String, note: String, execution: PlanDump.ExecutionTrace? = null) {
		val directory = preparation.dumpDirectory ?: return
		val terrain = journey.terrain ?: return
		runCatching {
			PlanDump.write(
				directory, terrain.store, terrain.recordedSections(), snapshot.bounds, start, goal, preparation.initial,
				preparation.profile, preparation.moveOptions, preparation.seedConfig, note = note, execution = execution,
				obstacles = journey.world.obstacleCells,
			)
		}.onFailure { LOG.error("Could not write the $kind dump", it) }
			.onSuccess { LOG.info("Wrote the {} dump: {}", kind, it) }
	}

	private companion object {
		val SPINE_MICROS_PER_EXPANSION = longArrayOf(83, 70, 100, 60, 120)

		const val LIVE_REFINE_LEAD_FRAMES = 60

		const val IMPROVER_LOG_TRIES = 100

		const val IMPROVER_PATIENCE_MILLIS = 600_000L

		val PLANNER: ExecutorService = Executors.newSingleThreadExecutor { PlannerThreads.thread("NeoLambda-PathPlanner", it) }

		val DUMPS: ExecutorService = Executors.newSingleThreadExecutor { PlannerThreads.thread("NeoLambda-PlanDumps", it) }
	}
}

internal class PlanningSession(@Volatile private var attached: Boolean = true) : ExecutionFeedback {
	@Volatile
	var isCancelled = false
		private set

	var launchRevision: Long = -1L

	var job: PlanningJob? = null

	@Volatile
	private var executionFrame: Int? = null

	@Volatile
	private var adopted: Long = 0L

	@Volatile
	private var refused: Long = 0L

	fun attach() {
		attached = true
	}

	fun updateExecutionFrame(frame: Int?) {
		executionFrame = frame
	}

	fun adopt(frame: Int, sequence: Long) {
		executionFrame = frame
		adopted = sequence
	}

	fun refuse(sequence: Long) {
		refused = maxOf(refused, sequence)
	}

	override fun cursorFrame(): Int? = if (attached) executionFrame else null

	override fun adoptedSequence(): Long = if (attached) adopted else Long.MAX_VALUE

	override fun refusedSequence(): Long = if (attached) refused else 0L

	fun cancel() {
		isCancelled = true
	}
}
