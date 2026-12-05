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
import com.lambda.pathing.debug.ImprovementDiff
import com.lambda.pathing.debug.PlanningDiagnostics
import com.lambda.pathing.movement.MovementCatalog
import com.lambda.pathing.search.ExecutionFeedback
import com.lambda.pathing.search.plan.PlanLeg
import com.lambda.pathing.search.plan.PlanSegment
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.search.refine.PlanImprover
import com.lambda.pathing.search.refine.PlanRefiner
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import kotlin.random.Random

internal class PlanImprovement(
	private val preparation: PlanningPreparation,
	private val catalog: MovementCatalog,
	private val snapshot: SnapshotSimulationEnvironment,
	private val cancelled: () -> Boolean,
	private val execution: ExecutionFeedback,
	private val publish: (PublishedPath, Boolean) -> Unit,
	private val rehearsal: Rehearsal?,
	private val onRehearsal: (RehearsalPoint, PublishedPath) -> Unit,
	private val onProgress: (String) -> Unit,
	private val diagnostics: () -> PlanningDiagnostics?,
) {
	fun run(spine: PublishedPath, legs: List<PlanLeg>, began: Long, live: Boolean, published: Boolean = true): PathPlanResult =
		PlanRefiner(catalog, legs, preparation.initial, preparation.profile, snapshot, preparation.seedConfig, preparation.plannerThreads, cancelled)
			.use { refiner -> run(refiner, spine, began, live, published) }

	private fun run(refiner: PlanRefiner, spine: PublishedPath, began: Long, live: Boolean, published: Boolean): PathPlanResult {
		val label = if (live) "Live improver" else "Rehearsal improver"
		var plan = PlanRefiner.Plan(spine.plan.segments, spine.legTouches)
		var best = spine
		val versions = HashMap<Int, Pair<PlanRefiner.Plan, PublishedPath>>()
		versions[spine.publicationSequence] = plan to spine
		val offered = HashSet<Int>()
		if (published) offered += spine.publicationSequence
		val improver = PlanImprover(refiner, plan, Random(System.nanoTime()))
		var improvedAt = System.currentTimeMillis()
		var certifyFailures = 0
		while (!cancelled()) {
			val performing = live || rehearsal?.performing == true
			var minFrame = 0
			if (performing) {
				val runningSequence = execution.adoptedSequence().toInt()
				versions.keys.removeIf { it < runningSequence }
				if (best.publicationSequence > runningSequence) {
					val running = versions[runningSequence]
					if (execution.refusedSequence() < best.publicationSequence) {
						if (offered.add(best.publicationSequence)) publish(best, true)
					} else if (running != null) {
						plan = running.first
						best = running.second
						improver.reset(plan)
					}
				}
				minFrame = (execution.cursorFrame() ?: if (live) break else 0) + LIVE_REFINE_LEAD_FRAMES
				if (plan.segments.none { it is PlanSegment.Move && it.startFrame >= minFrame }) break
			} else if (System.currentTimeMillis() - improvedAt > IMPROVER_PATIENCE_MILLIS) break
			val progress = "improving: ${plan.frames} frames after ${improver.iterations} tries"
			onProgress(progress)
			if (improver.iterations % IMPROVER_LOG_TRIES == 0) {
				LOG.debug("{}: {} frames after {} tries, outcomes {}, certify failures {}, grafts {}", label, plan.frames, improver.iterations, refiner.outcomes, certifyFailures, refiner.grafts)
			}
			val improved = improver.step(minFrame, annealing = !performing)
			rehearsal?.temperature = improver.temperature.takeUnless { performing }
			if (improved == null) continue
			val certified = refiner.certify(improved)
			if (certified == null) {
				certifyFailures++
				LOG.debug("{}: a {}-frame candidate failed certification", label, improved.frames)
				improver.reset(plan)
				continue
			}
			plan = improved
			val previous = best
			best = certified.published(preparation.startedMillis, preparation.finalGoal, partial = false, best.publicationSequence + 1)
			diagnostics()?.publishImprovement(ImprovementDiff.of(previous.plan, best.plan))
			improvedAt = System.currentTimeMillis()
			LOG.debug("{} improved to {} frames after {} tries, {} ms", label, plan.frames, improver.iterations, System.currentTimeMillis() - began)
			versions[best.publicationSequence] = plan to best
			onRehearsal(RehearsalPoint(System.currentTimeMillis() - began, best.plan.tape.frameCount, "try ${improver.iterations}"), best)
			if (performing && offered.add(best.publicationSequence)) publish(best, true)
		}
		LOG.debug("{} finished: {} -> {} frames, {} expansions, {} grafts", label, spine.plan.tape.frameCount, best.plan.tape.frameCount, refiner.expansions, refiner.grafts)
		return PathPlanResult.Planned(best)
	}

	private companion object {
		const val LIVE_REFINE_LEAD_FRAMES = 60

		const val IMPROVER_LOG_TRIES = 100

		const val IMPROVER_PATIENCE_MILLIS = 600_000L
	}
}
