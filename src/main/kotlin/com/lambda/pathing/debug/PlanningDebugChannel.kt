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

package com.lambda.pathing.debug

import com.lambda.Lambda.LOG
import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.PathingSection
import com.lambda.pathing.core.Stance
import com.lambda.pathing.rollout.TrajectoryDiagnostic
import com.lambda.pathing.rollout.TrajectoryRollout
import com.lambda.pathing.search.CandidatePath
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.SearchStats
import com.lambda.pathing.search.SearchTreeView
import net.minecraft.util.math.Vec3d
import kotlin.math.ceil
import kotlin.math.floor

object PlanningDebugChannel : SearchProbe {
	private const val MAX_IMPROVEMENTS = 500

	class Attempt(private val rollout: TrajectoryRollout, val certified: Boolean) {
		val points: List<Vec3d> by lazy(LazyThreadSafetyMode.PUBLICATION) {
			val frames = rollout.frames
			val points = ArrayList<Vec3d>(frames.size / DECIMATION + 2)
			points += rollout.initialState.position
			for (index in frames.indices step DECIMATION) points += frames[index].state.position
			if (frames.isNotEmpty() && (frames.size - 1) % DECIMATION != 0) points += frames.last().state.position
			points
		}
	}

	@Volatile
	var isActive = false
		private set

	@Volatile
	var coarseRoute: CoarseRoutePlan? = null
		private set

	@Volatile
	private var attemptView: List<Attempt>? = null

	val attempts: List<Attempt>
		get() = attemptView ?: synchronized(ring) { ArrayList(ring).also { attemptView = it } }

	@Volatile
	var candidateLines: List<CandidatePath> = emptyList()
		private set

	@Volatile
	var improvements: List<ImprovementDiff> = emptyList()
		private set

	fun publishImprovement(diff: ImprovementDiff) {
		improvements = (improvements + diff).takeLast(MAX_IMPROVEMENTS)
	}

	override val candidatesEnabled: Boolean get() = isActive

	override val treeEnabled: Boolean get() = isActive && treeWanted

	override fun candidates(lines: List<CandidatePath>) {
		if (isActive) candidateLines = lines
	}

	@Volatile
	var tree: SearchTreeView? = null
		private set

	@Volatile
	var stats: SearchStats? = null
		private set

	@Volatile
	var treeWanted: Boolean = false

	@Volatile
	var graphWanted: Boolean = false

	@Volatile
	private var lastGraphMillis = 0L

	fun refreshGraph(planner: CoarsePlanner, around: Vec3d) {
		if (!isActive || !graphWanted) return
		if (System.currentTimeMillis() - lastGraphMillis < GRAPH_REFRESH_MILLIS) return
		publishGraph(planner, around)
	}

	@Volatile
	var hudWanted: Boolean = false

	class CoarseSample(val frames: Long, val graphNodes: Int, val anchors: Int, val settleMillis: Long)

	@Volatile
	var coarse: CoarseSample? = null
		private set

	fun publishCoarse(sample: CoarseSample) {
		if (isActive) coarse = sample
	}

	@Volatile
	var lastExhaustion: SearchStats? = null
		private set

	fun publishExhaustion(report: SearchStats) {
		lastExhaustion = report
	}

	override fun tree(view: SearchTreeView) {
		if (isActive) tree = view
	}

	override fun stats(view: SearchStats) {
		if (isActive) stats = view
	}

	override fun blocked(frame: Int, section: PathingSection, loadable: Boolean, stance: Stance, movement: MovementId) {
		if (verbose) LOG.info(
			"[blocked] section ({}, {}, {}) loadable={} frame={} anchor={} action={}",
			section.x, section.y, section.z, loadable, frame, stance, movement,
		)
	}

	@Volatile
	var graph: GraphSample? = null
		private set

	@Volatile
	private var graphLimits: GraphViewLimits = GraphViewLimits()

	fun publishGraph(planner: CoarsePlanner, around: Vec3d) {
		if (!isActive) return
		lastGraphMillis = System.currentTimeMillis()
		graph = GraphSample.of(planner, around, graphLimits)
	}

	private val ring = ArrayDeque<Attempt>()

	fun begin(enabled: Boolean, limits: GraphViewLimits = GraphViewLimits()) {
		graphLimits = limits
		clearSearchViews()
		isActive = enabled
	}

	fun publishRoute(route: CoarseRoutePlan) {
		if (isActive) coarseRoute = route
	}

	override fun attempt(rollout: TrajectoryRollout, certified: Boolean, diagnostic: TrajectoryDiagnostic?) {
		if (!isActive) return
		synchronized(ring) {
			ring += Attempt(rollout, certified)
			while (ring.size > MAX_ATTEMPTS) ring.removeFirst()
			attemptView = null
		}
	}

	fun reset() {
		isActive = false
		coarseRoute = null
		lastExhaustion = null
		graph = null
		coarse = null
		improvements = emptyList()
		clearSearchViews()
	}

	private fun clearSearchViews() {
		synchronized(ring) {
			ring.clear()
			attemptView = null
		}
		candidateLines = emptyList()
		tree = null
		stats = null
	}

	private val verbose = java.lang.Boolean.getBoolean("lambda.pathing.dumpFailures")

	private const val MAX_ATTEMPTS = 32

	private const val GRAPH_REFRESH_MILLIS = 1500L

	private const val DECIMATION = 2
}
