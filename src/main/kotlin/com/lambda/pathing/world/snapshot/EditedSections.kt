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

import com.lambda.pathing.world.TerrainJournal
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import it.unimi.dsi.fastutil.longs.Long2ObjectMap
import net.minecraft.util.math.ChunkSectionPos

data class CellEdit(val x: Int, val y: Int, val z: Int, val physics: SnapshotBlockPhysics)

internal class EditedSections(
	private val base: SectionSource,
	private val patches: Long2ObjectMap<ImmutableSnapshotSection>,
) : SectionSource {
	private class Revision(val base: Any)

	@Volatile
	private var revisionOverBase: Revision? = null

	override fun get(key: Long): ImmutableSnapshotSection? = patches[key] ?: base[key]

	override fun isKnown(key: Long): Boolean = patches.containsKey(key) || base.isKnown(key)

	override val revision: Any
		get() {
			val current = base.revision
			revisionOverBase?.takeIf { it.base === current }?.let { return it }
			return Revision(current).also { revisionOverBase = it }
		}

	override val journal: TerrainJournal? get() = base.journal

	override val size: Int get() = base.size

	private val patched: Int = patches.values.fold(0) { flags, section -> flags or section.flags }

	override val flags: Int get() = base.flags or patched

	override val mayToggle: Boolean get() = base.mayToggle

	override fun anyWithin(mask: Int, minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int): Boolean {
		if (base.anyWithin(mask, minX, minY, minZ, maxX, maxY, maxZ)) return true
		if (patched and mask == 0) return false
		for (entry in patches.long2ObjectEntrySet()) {
			if (entry.value.flags and mask == 0) continue
			val key = entry.longKey
			if (ChunkSectionPos.unpackX(key) in (minX shr 4)..(maxX shr 4) && ChunkSectionPos.unpackY(key) in (minY shr 4)..(maxY shr 4) &&
				ChunkSectionPos.unpackZ(key) in (minZ shr 4)..(maxZ shr 4)
			) return true
		}
		return false
	}


	override fun forEachKnownKey(action: (Long) -> Unit) = base.forEachKnownKey(action)

	override fun forEachSection(action: (Long, ImmutableSnapshotSection) -> Unit) =
		base.forEachSection { key, section -> action(key, patches[key] ?: section) }
}
