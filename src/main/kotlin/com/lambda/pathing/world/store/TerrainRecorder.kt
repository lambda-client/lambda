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

package com.lambda.pathing.world.store

import com.lambda.pathing.world.streaming.SectionRecorder
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.ChunkSectionPos
import net.minecraft.world.World
import net.minecraft.world.chunk.ChunkStatus
import java.util.concurrent.ConcurrentLinkedQueue

class TerrainRecorder(private val world: World, val store: TerrainStore) : SectionRecorder {
	private val queued = ConcurrentLinkedQueue<Long>()
	private val recorded = LongOpenHashSet()

	override fun record(sectionKey: Long) {
		queued.add(sectionKey)
	}

	override fun flush() {
		while (true) {
			val sectionKey = queued.poll() ?: return
			val index = world.sectionCoordToIndex(ChunkSectionPos.unpackY(sectionKey))
			if (index !in 0 until world.countVerticalSections()) continue
			val chunk = world.getChunk(ChunkSectionPos.unpackX(sectionKey), ChunkSectionPos.unpackZ(sectionKey), ChunkStatus.FULL, false) ?: continue
			store.record(sectionKey, chunk.getSection(index).blockStateContainer.copy(), System.currentTimeMillis())
			synchronized(recorded) { recorded.add(sectionKey) }
		}
	}

	fun recordedSections(): LongArray = synchronized(recorded) { recorded.toLongArray() }
}
