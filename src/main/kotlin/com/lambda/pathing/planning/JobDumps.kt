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
import com.lambda.pathing.core.PlannerThreads
import com.lambda.pathing.core.Stance
import com.lambda.pathing.debug.PlanDump
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

internal class JobDumps(
	private val preparation: PlanningPreparation,
	private val journey: PlanningJourney,
	private val snapshot: SnapshotSimulationEnvironment,
	private val start: Stance,
	private val goal: Stance,
) {
	fun outcome(outcome: PathPlanResult, follower: CoarseFollower) {
		if (outcome is PathPlanResult.Failed) {
			val note = buildString {
				append(outcome.reason)
				append("; route ").append(follower.route.nodes.joinToString(" "))
				append("; anchors ").append(follower.anchorCount)
			}
			write("failed plan", note)
		}
		if (outcome is PathPlanResult.Planned && preparation.dumpAllPlans) {
			val path = outcome.path
			write(
				"planned",
				"planned ${path.plan.frames.size} frames in ${System.currentTimeMillis() - preparation.startedMillis} ms; " +
						"${path.movementProfile()}; route ${path.route.nodes.joinToString(" ")}",
			)
		}
	}

	fun event(kind: String, note: String, execution: PlanDump.ExecutionTrace?) {
		if (preparation.dumpDirectory == null || journey.terrain == null) return
		WRITER.execute { write(kind, "$kind: $note", execution) }
	}

	fun write(kind: String, note: String, execution: PlanDump.ExecutionTrace? = null) {
		val directory = preparation.dumpDirectory ?: return
		val terrain = journey.terrain ?: return
		runCatching {
			PlanDump.write(
				directory, terrain.store, terrain.recordedSections(), snapshot.bounds, start, goal, preparation.initial,
				preparation.profile, preparation.moveOptions, preparation.seedConfig, note = note, execution = execution,
				bodies = snapshot.entityBodies.all(), heading = preparation.heading.takeIf { goal == preparation.finalGoal },
			)
		}.onFailure { LOG.error("Could not write the $kind dump", it) }
			.onSuccess { LOG.info("Wrote the {} dump: {}", kind, it) }
	}

	private companion object {
		val WRITER: ExecutorService = Executors.newSingleThreadExecutor { PlannerThreads.thread("NeoLambda-PlanDumps", it) }
	}
}
