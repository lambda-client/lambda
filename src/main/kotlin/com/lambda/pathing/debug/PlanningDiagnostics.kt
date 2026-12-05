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

import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.rollout.TrajectoryDiagnostic
import com.lambda.pathing.rollout.TrajectoryRollout
import com.lambda.pathing.search.CandidatePath
import com.lambda.pathing.search.SearchProbe
import com.lambda.pathing.search.SearchStats
import com.lambda.pathing.search.SearchTreeView
import net.minecraft.util.math.Vec3d

class PlanningDiagnostics(private val wants: Wants) : SearchProbe {
	interface Wants {
		val planning: Boolean
		val tree: Boolean
		val graph: Boolean
		val graphLimits: GraphViewLimits
	}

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

	class CoarseSample(val frames: Long, val graphNodes: Int, val anchors: Int, val settleMillis: Long)

	private val ring = ArrayDeque<Attempt>()

	@Volatile
	private var attemptView: List<Attempt>? = null

	@Volatile
	private var lastGraphMillis = 0L

	@Volatile
	private var graphStale = false

	val attempts: List<Attempt>
		get() = attemptView ?: synchronized(ring) { ArrayList(ring).also { attemptView = it } }

	@Volatile
	var coarseRoute: CoarseRoutePlan? = null
		private set

	@Volatile
	var candidateLines: List<CandidatePath> = emptyList()
		private set

	@Volatile
	var improvements: List<ImprovementDiff> = emptyList()
		private set

	@Volatile
	var tree: SearchTreeView? = null
		private set

	@Volatile
	var stats: SearchStats? = null
		private set

	@Volatile
	var coarse: CoarseSample? = null
		private set

	@Volatile
	var lastExhaustion: SearchStats? = null
		private set

	@Volatile
	var graph: GraphSample? = null
		private set

	override val candidatesEnabled: Boolean get() = wants.planning

	override val treeEnabled: Boolean get() = wants.tree

	override fun candidates(lines: List<CandidatePath>) {
		if (wants.planning) candidateLines = lines
	}

	override fun tree(view: SearchTreeView) {
		if (wants.tree) tree = view
	}

	override fun stats(view: SearchStats) {
		if (wants.planning) stats = view
	}

	override fun attempt(rollout: TrajectoryRollout, certified: Boolean, diagnostic: TrajectoryDiagnostic?) {
		if (!wants.planning) return
		synchronized(ring) {
			ring += Attempt(rollout, certified)
			while (ring.size > MAX_ATTEMPTS) ring.removeFirst()
			attemptView = null
		}
	}

	fun publishImprovement(diff: ImprovementDiff) {
		improvements = (improvements + diff).takeLast(MAX_IMPROVEMENTS)
	}

	fun publishRoute(route: CoarseRoutePlan) {
		if (wants.planning) coarseRoute = route
	}

	fun publishCoarse(sample: CoarseSample) {
		if (wants.planning) coarse = sample
	}

	class StartupSample(val routeMillis: Long, val sinceRequestMillis: Long, val entities: Int)

	@Volatile
	var startup: StartupSample? = null
		private set

	fun publishStartup(sample: StartupSample) {
		startup = sample
	}

	fun publishExhaustion(report: SearchStats) {
		lastExhaustion = report
	}

	fun refreshGraph(planner: CoarsePlanner, around: Vec3d, changed: Boolean) {
		if (!wants.graph) return
		if (changed) graphStale = true
		val shown = graph
		val moved = shown == null || shown.around.squaredDistanceTo(around) >= GRAPH_FOLLOW_BLOCKS * GRAPH_FOLLOW_BLOCKS
		val due = graphStale && System.currentTimeMillis() - lastGraphMillis >= GRAPH_REFRESH_MILLIS
		if (moved || due) publishGraph(planner, around)
	}

	fun publishGraph(planner: CoarsePlanner, around: Vec3d) {
		if (!wants.graph) return
		graphStale = false
		lastGraphMillis = System.currentTimeMillis()
		graph = GraphSample.of(planner, around, wants.graphLimits)
	}

	fun clearSearch() {
		synchronized(ring) {
			ring.clear()
			attemptView = null
		}
		candidateLines = emptyList()
		tree = null
		stats = null
	}

	private companion object {
		const val MAX_IMPROVEMENTS = 500

		const val MAX_ATTEMPTS = 32

		const val GRAPH_REFRESH_MILLIS = 1500L

		const val GRAPH_FOLLOW_BLOCKS = 3.0

		const val DECIMATION = 2
	}
}
