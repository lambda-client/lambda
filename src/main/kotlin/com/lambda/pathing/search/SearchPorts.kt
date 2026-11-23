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
import com.lambda.pathing.core.PathingChunk
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.BodyState

interface SearchClock {
	fun elapsedMillis(): Long

	fun onExpansion() {}

	fun onWait(millis: Long) {}

	val simulated: Boolean get() = false
}

class SystemSearchClock : SearchClock {
	private val startedNanos = System.nanoTime()

	override fun elapsedMillis(): Long = (System.nanoTime() - startedNanos) / 1_000_000
}

interface ExecutionFeedback {
	fun cursorFrame(): Int?

	fun adoptedSequence(): Long

	fun refusedSequence(): Long

	companion object {
		val DETACHED: ExecutionFeedback = object : ExecutionFeedback {
			override fun cursorFrame(): Int? = null

			override fun adoptedSequence(): Long = Long.MAX_VALUE

			override fun refusedSequence(): Long = 0L
		}
	}
}

interface WorldLink {
	val startRevision: Long? get() = null

	fun await(timeoutMillis: Long): Boolean

	fun sync(route: CoarseRoutePlan, from: BodyState): WorldSyncResult

	fun loadable(chunkX: Int, chunkZ: Int): Boolean

	fun obstacles(): LongArray? = null
}

sealed interface WorldSyncResult {
	val mutations: Set<VoxelPos> get() = emptySet()
	val chunks: Set<PathingChunk> get() = emptySet()
	val revision: Long? get() = null

	data object Quiet : WorldSyncResult

	data class Woken(
		override val mutations: Set<VoxelPos> = emptySet(),
		override val chunks: Set<PathingChunk> = emptySet(),
		override val revision: Long? = null,
	) : WorldSyncResult

	data class Changed(
		val route: CoarseRoutePlan?,
		override val mutations: Set<VoxelPos> = emptySet(),
		override val chunks: Set<PathingChunk> = emptySet(),
		override val revision: Long? = null,
	) : WorldSyncResult
}
