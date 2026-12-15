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

package com.lambda.pathing.search

import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.coarse.field.ValueField
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.MovementCatalog
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.search.expansion.ActionSet
import com.lambda.pathing.search.expansion.AnchorRollout
import com.lambda.pathing.search.expansion.Expansion
import com.lambda.pathing.search.expansion.Outcome
import com.lambda.pathing.search.expansion.RolloutCrew
import com.lambda.pathing.search.expansion.RolloutGate
import com.lambda.pathing.search.expansion.RoutePoints
import com.lambda.pathing.search.expansion.RouteState
import com.lambda.pathing.search.expansion.collisionEvents
import com.lambda.pathing.search.expansion.footprintStances
import com.lambda.pathing.search.expansion.heldStanceOf
import com.lambda.pathing.search.expansion.holdsBody
import com.lambda.pathing.search.expansion.inputSwitches
import com.lambda.pathing.search.expansion.supportedStanceOf
import com.lambda.pathing.search.plan.LegSource
import com.lambda.pathing.search.plan.Spine
import com.lambda.pathing.search.publication.Certifier
import com.lambda.pathing.search.publication.FINISH_VALUE_TICKS
import com.lambda.pathing.search.publication.Finisher
import com.lambda.pathing.search.publication.HorizonControl
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.search.publication.Publisher
import com.lambda.pathing.search.recovery.StallPolicy
import com.lambda.pathing.search.recovery.StallRecovery
import com.lambda.pathing.search.recovery.WorldRepair
import com.lambda.pathing.search.refine.GraftContexts
import com.lambda.pathing.search.refine.SpineGraft
import com.lambda.pathing.search.tree.Escalation
import com.lambda.pathing.search.tree.ExpansionBudget
import com.lambda.pathing.search.tree.Frontier
import com.lambda.pathing.search.tree.Incumbent
import com.lambda.pathing.search.tree.SearchTree
import com.lambda.pathing.search.tree.Solution
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.search.tree.VisitIndex
import com.lambda.pathing.world.snapshot.CellEdit
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment

internal class SearchLoop(
	initialRoute: CoarseRoutePlan,
	catalog: MovementCatalog,
	private val field: ValueField,
	private val initialState: MovementSimulationState,
	private val profile: PlayerPhysicsProfile,
	private val environment: SnapshotSimulationEnvironment,
	private val config: MotionConstraints,
	private val searchConfig: SearchConfig = SearchConfig(),
	onPublish: ((MotionPlanResult.Success, Boolean) -> Unit)? = null,
	private val execution: ExecutionFeedback = ExecutionFeedback.DETACHED,
	private val clock: SearchClock = SystemSearchClock(),
	private val cancelled: () -> Boolean = { false },
	private val world: WorldLink? = null,
	finalGoal: Stance? = null,
	private val probe: SearchProbe = SearchProbe.NONE,
	private val onConcluded: ((SearchStats) -> Unit)? = null,
	parallelism: Int = 1,
	private val legs: LegSource? = null,
	spine: Spine? = null,
	private val rootEdits: List<CellEdit> = emptyList(),
	sharedCrew: RolloutCrew? = null,
) {
	private val parallelism = parallelism.coerceAtLeast(1)
	private val live = world != null
	private val unsupported = initialRoute.edges.mapTo(HashSet()) { it.movement }.filterTo(HashSet()) { !catalog.supports(it) }
	private val route = RouteState(initialRoute, environment).also { state -> world?.startRevision?.let(state::advanceRevision) }
	private val attempts = AttemptAccumulator(probe)
	private val budget = ExpansionBudget(searchConfig.maxExpansions, clock)
	private val frontier = Frontier(field, config, searchConfig, route.index, searchConfig.localHorizon(initialRoute))
	private val publications = Publications(execution)
	private val incumbent = Incumbent(publications, frontier, searchConfig, execution, budget)
	private val actions = ActionSet(catalog, field, config, searchConfig.exploration) { legs?.hasNext() != true }
	private val escalation = Escalation(field, frontier, actions, budget, searchConfig.maxTemperature)
	private val routePoints = RoutePoints(environment)
	private val visits = VisitIndex { frontier.root }
	private val rollouts = AnchorRollout(catalog, field, config, environment, profile, route, attempts, probe, routePoints, visits, escalation::bumpsWalls) { config.touchArrival || legs?.hasNext() == true }
	private val ownsCrew = sharedCrew == null
	private val crew = sharedCrew ?: if (parallelism > 1) RolloutCrew(parallelism - 1) else null
	private val certifier = Certifier(initialState, profile, environment, cancelled, route, attempts, publications)
	private val finisher = Finisher(field, environment, config, RolloutGate(profile, environment, config, route), attempts, route, routePoints)
	private val publisher = Publisher(searchConfig, field, frontier, clock, publications, onPublish, budget, incumbent, finisher, certifier, probe, live)
	private val recovery = StallRecovery(frontier, publications, world)
	private val graft = spine?.let {
		val contexts = GraftContexts(it.legs, catalog, config, searchConfig, environment, profile, attempts, probe, routePoints, budget)
		SpineGraft(it.steps, contexts::of, config.closesDoors)
	}

	private val tree = SearchTree(frontier, incumbent, escalation, visits, finisher, budget, publisher, recovery, publications, route, legs, finalGoal, keepsIncumbent = spine != null)
	private val repair = WorldRepair(world, tree, route, frontier, incumbent, publications, publisher, finisher, certifier, field, legs)
	private val stalls = StallPolicy(frontier, incumbent, escalation, budget, publisher, recovery, tree, repair, execution, world, clock, searchConfig)
	private val horizon = HorizonControl(frontier, incumbent, escalation, budget, publications, publisher, recovery, tree, searchConfig)
	private val expansion = Expansion(
		frontier, incumbent, escalation, budget, rollouts, crew, publications, publisher, finisher, tree, route, field, graft, legs, world, probe, config,
		refining = spine != null, parallelism = this.parallelism,
	)

	private var syncBucket = -1
	private var publishBucket = -1
	private var lastViewMillis = -VIEW_INTERVAL_MILLIS
	private var exit = SearchExit.BUDGET

	fun run(): MotionPlanResult = try {
		search()
	} finally {
		if (ownsCrew) crew?.close()
	}

	private fun search(): MotionPlanResult {
		if (cancelled()) return MotionPlanResult.Cancelled
		if (unsupported.isNotEmpty()) return MotionPlanResult.UnsupportedRoute(unsupported)
		val root = plantRoot()
		if (live) publisher.publishAfloat(root)
		if (searchConfig.lastResortFromStart) escalation.widen(detouring = false)
		val planted = graft?.plant(root)
		if (planted != null) incumbent.offer(planted) else constructSpine(root)
		probeLines(root)
		while (true) {
			stalls.stopReason()?.let { stop -> return incumbent.arrival?.let(::finish) ?: conclude(stop) }
			if (cancelled()) return MotionPlanResult.Cancelled
			execution.cursorFrame()?.let { executing -> horizon.followCursor(executing)?.let { return finish(it) } }
			horizon.followPublication()
			if (legHandoffDue()) expansion.handoffLeg()
			if (!frontier.hasOpen && expansion.idle) {
				publishCandidates()
				val drained = stalls.recoverFromDrain() ?: continue
				return conclude(drained)
			}
			periodicMaintenance()
			if (!expansion.step()) return finish(checkNotNull(incumbent.best))
		}
	}

	private fun legHandoffDue(): Boolean {
		val arrival = tree.legArrival ?: return false
		if (!frontier.canReach(arrival) || !frontier.hasOpen && expansion.idle) return true
		val executing = execution.cursorFrame() ?: return false
		return arrival.elapsed - executing <= searchConfig.horizonRunwayFrames + searchConfig.horizonCommitFrames * HANDOFF_COMMITS
	}

	private fun probeLines(root: ValueAnchor) {
		val exploration = searchConfig.exploration ?: return
		val graft = graft ?: return
		var layer = listOf(root)
		repeat(exploration.followDepth + 1) {
			if (cancelled()) return
			val batch = layer.flatMap { anchor -> actions.explorations(anchor).mapNotNull { rollouts.prepare(anchor, it) } }
			if (batch.isEmpty()) return
			if (batch.size > 1 && crew != null) crew.run(batch, rollouts) else batch.forEach { rollouts.execute(it) }
			val landed = ArrayList<ValueAnchor>()
			for (prepared in batch) {
				val outcome = expansion.apply(prepared.anchor, prepared.action, rollouts.complete(prepared))
				(outcome as? Outcome.Anchored)?.let { landed += it.anchor }
			}
			val ahead = landed.filter { (graft.lead(it) ?: Int.MIN_VALUE) > 0 }.sortedByDescending { graft.lead(it) }
			val rest = landed.filter { (graft.lead(it) ?: Int.MIN_VALUE) <= 0 }.sortedBy { it.cost + field.guide(it.stance) }
			layer = ahead.distinctPerStance(LINE_BEAM_PER_STANCE).take(LINE_BEAM) + rest.distinctPerStance(LINE_BEAM_PER_STANCE).take(LINE_BEAM_OFF_SPINE)
		}
	}

	private fun List<ValueAnchor>.distinctPerStance(limit: Int): List<ValueAnchor> {
		val groups = LinkedHashMap<Stance, MutableList<ValueAnchor>>()
		forEach { groups.getOrPut(it.stance) { ArrayList() } += it }
		return groups.values.flatMap { group ->
			if (group.size <= limit) group else {
				val spread = group.sortedWith(compareBy({ it.state.position.x }, { it.state.position.z }))
				List(limit) { spread[it * (spread.size - 1) / (limit - 1)] }
			}
		}
	}

	private fun plantRoot(): ValueAnchor {
		val bodyStance = heldStanceOf(field.view, initialState)
		val rootStance = if (field.isMapped(bodyStance)) bodyStance else {
			supportedStanceOf(initialState)?.takeIf { field.isMapped(it) && holdsBody(field.view, it, initialState) }
				?: footprintStances(initialState).takeIf { initialState.onGround }?.firstOrNull { field.isStance(it) && field.isMapped(it) }
				?: bodyStance
		}
		val root = ValueAnchor(
			state = initialState,
			stance = rootStance,
			elapsed = 0,
			collisionEvents = 0,
			inputSwitches = 0,
			parent = null,
			inputs = emptyList(),
			edits = rootEdits,
			foodRate = config.foodTicks,
		)
		searchConfig.exploration?.taboo?.let(root::attempt)
		frontier.admit(root, incumbentScore = null)
		escalation.noteGuide(rootStance)
		return root
	}

	private fun periodicMaintenance() {
		if (budget.count / WORLD_SYNC_INTERVAL != syncBucket) {
			syncBucket = budget.count / WORLD_SYNC_INTERVAL
			repair.sync()
		}
		if (budget.count / CANDIDATE_PUBLISH_INTERVAL != publishBucket) {
			publishBucket = budget.count / CANDIDATE_PUBLISH_INTERVAL
			publishCandidates()
			publishSearchView()
		}
	}

	private fun conclude(stop: SearchExit): MotionPlanResult {
		exit = stop
		incumbent.best?.let { solution ->
			var committed = publications.tip?.elapsed ?: -1
			while (!incumbent.ready(solution) && publisher.commit(urgent = true, along = solution.anchor)) {
				val deepened = publications.tip?.elapsed ?: -1
				if (deepened <= committed) break
				committed = deepened
			}
			return finish(solution)
		}
		incumbent.fallback?.let { return finish(it) }
		return MotionPlanResult.NoSafeStop(
			attemptCount = attempts.count,
			nearest = attempts.nearest,
			remainingStart = route.plan.nodes.getOrNull(frontier.deepestProgress),
			exhaustion = stats().also { onConcluded?.invoke(it) },
		)
	}

	private fun constructSpine(root: ValueAnchor) {
		var current = root
		var spent = 0
		val limit = (route.plan.nodes.size + 4) * SPINE_ATTEMPTS_PER_EDGE * 2
		while (spent < limit && !cancelled()) {
			val remaining = field.guide(current.stance)
			if (!remaining.isFinite()) break
			if (remaining <= FINISH_VALUE_TICKS) {
				expansion.sweep(current)
				if (current.finished) break
			}
			var advanced: ValueAnchor? = null
			var attemptsHere = 0
			while (attemptsHere < SPINE_ATTEMPTS_PER_EDGE) {
				val action = escalation.next(current) ?: break
				attemptsHere++
				spent++
				budget.spend()
				val outcome = expansion.apply(current, action, rollouts.transition(current, action))
				if (outcome is Outcome.Blocked) break
				if (outcome is Outcome.Anchored) {
					advanced = outcome.anchor
					break
				}
			}
			current = advanced ?: break
		}
	}

	private fun finish(solution: Solution): MotionPlanResult {
		exit = SearchExit.SOLVED
		if (probe.candidatesEnabled) probe.candidates(emptyList())
		onConcluded?.invoke(stats())
		return certifier.certify(solution)
	}

	private fun publishCandidates() {
		if (!publisher.enabled || !probe.candidatesEnabled) return
		val pool = if (frontier.hasParked) frontier.parkedEntries else frontier.openEntries
		probe.candidates(if (pool.isEmpty()) emptyList() else candidatePaths(pool, publications.tip))
	}

	private fun publishSearchView() {
		val now = clock.elapsedMillis()
		if (now - lastViewMillis < VIEW_INTERVAL_MILLIS) return
		lastViewMillis = now
		probe.stats(stats())
		if (probe.treeEnabled) {
			probe.tree(
				searchTree(
					escalation.spent, frontier.parkedEntries, frontier.openEntries,
					incumbent.best?.anchor, publications.tip,
				),
			)
		}
	}

	private fun stats(): SearchStats = SearchStats(
		exit = exit,
		expansions = budget.count,
		windowExpansions = budget.inWindow,
		windowBudget = searchConfig.maxExpansions,
		temperature = escalation.temperature,
		openAnchors = frontier.openSize,
		parkedAnchors = frontier.parkedSize,
		blockedAttempts = frontier.blockedSize,
		spentAnchors = escalation.spent.size,
		tapeRestarts = recovery.tapeRestarts,
		routeNodes = route.plan.nodes.size,
		deepestRouteIndex = frontier.deepestProgress,
		commitAttempts = publisher.commitAttempts,
		publishRefusals = publisher.refusals,
		repairs = tree.repairs,
		firstSolutionFrames = incumbent.firstFrames,
		solutionsFound = incumbent.found,
		rootFrame = frontier.root?.elapsed ?: -1,
		publishedFrame = publications.tip?.elapsed ?: -1,
		cursorFrame = publications.observedCursor,
		certifications = certifier.certifications,
		certifyFailures = certifier.failures,
		replayedFrames = certifier.replayedFrames,
		lastCertifyFailure = certifier.lastFailure,
		refusalReasons = publisher.refusalReasons,
		rootStance = frontier.root?.stance,
		grafts = graft?.grafted ?: 0,
		plantFailure = graft?.plantFailure,
	)

	private companion object {
		const val CANDIDATE_PUBLISH_INTERVAL = 32
		const val HANDOFF_COMMITS = 3
		const val WORLD_SYNC_INTERVAL = 64
		const val VIEW_INTERVAL_MILLIS = 100L
		const val SPINE_ATTEMPTS_PER_EDGE = 8
		const val LINE_BEAM = 12
		const val LINE_BEAM_OFF_SPINE = 4
		const val LINE_BEAM_PER_STANCE = 6
	}
}
