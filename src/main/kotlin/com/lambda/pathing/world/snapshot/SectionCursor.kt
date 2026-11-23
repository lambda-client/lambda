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

package com.lambda.pathing.world.snapshot

import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.TerrainJournal

internal class SectionCursor(private val owner: SectionVoxelView) : SectionVoxelView(owner.bounds, owner.storeRef, owner.defaultBlock) {
	private var cached: Any? = null
	private var cachedVersion = 0L
	private var filled = 0L
	private val keys = LongArray(SLOTS)
	private val sections = arrayOfNulls<ImmutableSnapshotSection>(SLOTS)

	override val revision: Any? get() = owner.revision

	override val journal: TerrainJournal? = owner.journal

	override val terrain: Any get() = owner.terrain

	override fun cursor(): CoarseVoxelView = this

	override fun knows(key: Long): Boolean = owner.knows(key)

	override fun sectionAt(key: Long): ImmutableSnapshotSection? {
		val journal = journal
		if (journal != null) {
			val version = journal.version
			if (version != cachedVersion) {
				cachedVersion = version
				filled = 0L
			}
		} else {
			val current = owner.revision
			if (current !== cached) {
				cached = current
				filled = 0L
			}
		}
		val slot = (((key ushr 42).toInt() and 3) shl 4) or ((key.toInt() and 3) shl 2) or ((key ushr 20).toInt() and 3)
		if (filled and (1L shl slot) != 0L && keys[slot] == key) return sections[slot]
		val section = owner.sectionAt(key)
		keys[slot] = key
		sections[slot] = section
		filled = filled or (1L shl slot)
		return section
	}

	private companion object {
		const val SLOTS = 64
	}
}
