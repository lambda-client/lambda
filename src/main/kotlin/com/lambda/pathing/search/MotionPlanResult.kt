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
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.search.plan.LegTouch
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.search.plan.TrajectoryPlan



sealed interface MotionPlanResult {
	data object Cancelled : MotionPlanResult

	data class Success(
		val sourceRoute: CoarseRoutePlan,
		val plan: TrajectoryPlan,
		val safeAnchorStance: Stance,
		val safeAnchorFrame: Int,
		val attemptCount: Int,
		val legTouches: List<LegTouch> = emptyList(),
	) : MotionPlanResult {
		fun published(startedMillis: Long, finalGoal: Stance, partial: Boolean, sequence: Int) = PublishedPath(
			route = sourceRoute,
			plan = plan,
			safeAnchorStance = safeAnchorStance,
			safeAnchorFrame = safeAnchorFrame,
			attempts = attemptCount,
			planMillis = System.currentTimeMillis() - startedMillis,
			finalGoal = finalGoal,
			partial = partial,
			publicationSequence = sequence,
			legTouches = legTouches,
		)
	}

	data class UnsupportedRoute(val movements: Set<MovementId>) : MotionPlanResult

	data class NoSafeStop(
		val attemptCount: Int,
		val nearest: PlanAttempt?,
		val remainingStart: Stance?,
		val exhaustion: SearchStats,
	) : MotionPlanResult

	data class UnstableReplay(val reason: String) : MotionPlanResult
}
