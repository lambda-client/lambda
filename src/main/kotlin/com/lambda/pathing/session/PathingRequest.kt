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

import com.lambda.context.Automated
import com.lambda.interaction.manager.Request
import com.lambda.pathing.coarse.Heading
import com.lambda.pathing.core.Stance
import com.lambda.pathing.goal.Goal

class PathingRequest(
	automated: Automated,
	val goal: Stance,
	val waypoints: List<Stance> = emptyList(),
	val rehearsal: List<Stance>? = null,
	val display: Goal? = null,
	val heading: Heading? = null,
) : Request(), Automated by automated {
	override val requestId = requestCount++
	override val tickStageMask = PathingManager.openStages.toSet()

	override val nowOrNothing = false

	override val done: Boolean get() = PathingManager.isFinished(this)

	override fun submit(queueIfMismatchedStage: Boolean): PathingRequest =
		PathingManager.request(this, queueIfMismatchedStage)

	companion object {
		private var requestCount = 0
	}
}
