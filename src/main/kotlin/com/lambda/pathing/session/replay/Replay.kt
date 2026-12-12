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

package com.lambda.pathing.session.replay

import com.lambda.pathing.debug.ServerCorrections
import com.lambda.pathing.execution.ExecutionDeviation
import com.lambda.pathing.execution.TrajectoryExecutionCursor
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.search.plan.PublishedPath

internal class Replay(val path: PublishedPath, val cursor: TrajectoryExecutionCursor, val bridged: Boolean = false) {
	var pendingImprovement: PublishedPath? = null
	var holding = false
	var heldSince = 0L
	var heldRefusals = 0
	var lastHeldRefusal: String? = null
	var repairDeadline: Int? = null
	var repairDeviation: ExecutionDeviation? = null
	var verifiedRevision = Long.MIN_VALUE
	var usedFrame = -1
	var teleportsSeen = ServerCorrections.teleports
	var damagesSeen = ServerCorrections.damages

	val observedHistory = ArrayDeque<Pair<Int, MovementSimulationState>>(OBSERVED_HISTORY_FRAMES)

	fun recordObserved(frame: Int, state: MovementSimulationState) {
		if (observedHistory.size == OBSERVED_HISTORY_FRAMES) observedHistory.removeFirst()
		observedHistory.addLast(frame to state)
	}

	private companion object {
		const val OBSERVED_HISTORY_FRAMES = 48
	}
}
