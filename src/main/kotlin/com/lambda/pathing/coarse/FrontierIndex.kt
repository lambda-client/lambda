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

package com.lambda.pathing.coarse

import com.lambda.pathing.core.CellBox
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.planarLength
import com.lambda.pathing.world.CellClass
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.WaterCells
import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import it.unimi.dsi.fastutil.longs.LongArrayList
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.ChunkSectionPos

internal class FrontierCells(
	private val view: CoarseVoxelView,
	private val moves: SimpleMoveLibrary,
) {
	private val keys = LongLinkedOpenHashSet()
	private val bySection = Long2ObjectOpenHashMap<LongOpenHashSet>()

	var revision = 0L
		private set

	var built = false
		private set

	fun ensure() {
		if (!built) rebuild()
	}

	fun borders(x: Int, y: Int, z: Int): Boolean =
		view.isUnknown(x + 1, y, z) || view.isUnknown(x - 1, y, z) || view.isUnknown(x, y, z + 1) || view.isUnknown(x, y, z - 1)

	inline fun forEach(action: (Long) -> Unit) {
		val iterator = keys().iterator()
		while (iterator.hasNext()) action(iterator.nextLong())
	}

	@PublishedApi
	internal fun keys() = keys

	fun rebuild() {
		keys.clear()
		bySection.clear()
		revision++
		built = true
		val sections = LongArrayList()
		view.forEachKnownSection(sections::add)
		if (sections.size < PARALLEL_SECTIONS) {
			for (index in 0 until sections.size) refreshSection(sections.getLong(index), EVERYWHERE)
			return
		}
		val found = arrayOfNulls<LongArray>(sections.size)
		java.util.stream.IntStream.range(0, sections.size).parallel().forEach { index ->
			found[index] = FrontierCells(view.cursor(), moves).anchorsIn(sections.getLong(index))
		}
		for (anchors in found) for (key in anchors!!) {
			if (!keys.add(key)) continue
			bySection.computeIfAbsent(ChunkSectionPos.asLong(PackedStance.unpackX(key) shr 4, PackedStance.unpackY(key) shr 4, PackedStance.unpackZ(key) shr 4)) { LongOpenHashSet() }.add(key)
			revision++
		}
	}

	private fun anchorsIn(section: Long): LongArray {
		refreshSection(section, EVERYWHERE)
		return keys.toLongArray()
	}

	fun refresh(changed: List<CellBox>) {
		if (changed.any(::spansWorld)) return rebuild()
		ensure()
		changed.forEach(::refreshAround)
	}

	private fun spansWorld(box: CellBox): Boolean =
		box.xs.last - box.xs.first > REBUILD_SPAN_BLOCKS || box.zs.last - box.zs.first > REBUILD_SPAN_BLOCKS

	private fun refreshAround(box: CellBox) {
		val stanceY = view.simulableStanceY
		val area = CellBox(
			box.xs.first - 1..box.xs.last + 1,
			maxOf(box.ys.first - 1, stanceY.first)..minOf(box.ys.last + 2, stanceY.last),
			box.zs.first - 1..box.zs.last + 1,
		)
		if (area.ys.isEmpty()) return
		for (sx in (area.xs.first shr 4)..(area.xs.last shr 4)) for (sz in (area.zs.first shr 4)..(area.zs.last shr 4)) {
			for (sy in (area.ys.first shr 4)..(area.ys.last shr 4)) refreshSection(ChunkSectionPos.asLong(sx, sy, sz), area)
		}
	}

	private fun refreshSection(section: Long, area: CellBox) {
		bySection.get(section)?.toLongArray()?.forEach { key ->
			val x = PackedStance.unpackX(key)
			val y = PackedStance.unpackY(key)
			val z = PackedStance.unpackZ(key)
			if (area.contains(x, y, z)) evaluate(x, y, z)
		}
		val baseX = ChunkSectionPos.unpackX(section) shl 4
		val baseY = ChunkSectionPos.unpackY(section) shl 4
		val baseZ = ChunkSectionPos.unpackZ(section) shl 4
		val ys = maxOf(baseY, view.simulableStanceY.first, area.ys.first)..minOf(baseY + 15, view.simulableStanceY.last, area.ys.last)
		if (ys.isEmpty() || !view.isKnown(baseX, ys.first, baseZ)) return
		val xs = maxOf(baseX, area.xs.first)..minOf(baseX + 15, area.xs.last)
		val zs = maxOf(baseZ, area.zs.first)..minOf(baseZ + 15, area.zs.last)
		if (baseX + 15 in xs && view.isUnknown(baseX + 16, ys.first, baseZ)) for (y in ys) for (z in zs) evaluate(baseX + 15, y, z)
		if (baseX in xs && view.isUnknown(baseX - 1, ys.first, baseZ)) for (y in ys) for (z in zs) evaluate(baseX, y, z)
		if (baseZ + 15 in zs && view.isUnknown(baseX, ys.first, baseZ + 16)) for (y in ys) for (x in xs) evaluate(x, y, baseZ + 15)
		if (baseZ in zs && view.isUnknown(baseX, ys.first, baseZ - 1)) for (y in ys) for (x in xs) evaluate(x, y, baseZ)
	}

	private fun evaluate(x: Int, y: Int, z: Int) {
		val key = PackedStance.pack(x, y, z, SpeedClass.STOPPED)
		val anchored = keys.contains(key)
		val anchors = borders(x, y, z) && candidate(x, y, z) && !WaterCells.submerged(view, x, y, z) && moves.isStance(view, Stance(x, y, z))
		if (anchors && !anchored) {
			keys.add(key)
			bySection.computeIfAbsent(ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4)) { LongOpenHashSet() }.add(key)
			revision++
		} else if (!anchors && anchored) {
			keys.remove(key)
			val section = ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4)
			bySection.get(section)?.let { if (it.remove(key) && it.isEmpty()) bySection.remove(section) }
			revision++
		}
	}

	private fun candidate(x: Int, y: Int, z: Int): Boolean {
		val body = view.cellClass(x, y, z)
		if (body == CellClass.CLIMB || body == CellClass.WATER || body == CellClass.SPECIAL) return true
		val head = view.cellClass(x, y + 1, z)
		val below = view.cellClass(x, y - 1, z)
		return head == CellClass.SPECIAL || below == CellClass.SPECIAL || view.cellClass(x, y - 2, z) == CellClass.SPECIAL || below == CellClass.SOLID && !blocks(body) && !blocks(head)
	}

	private fun blocks(cell: CellClass): Boolean = cell == CellClass.SOLID || cell == CellClass.HAZARD || cell == CellClass.WATER

	private companion object {
		const val REBUILD_SPAN_BLOCKS = 1024

		const val PARALLEL_SECTIONS = 2048

		val EVERYWHERE = ((Int.MIN_VALUE / 2)..(Int.MAX_VALUE / 2)).let { CellBox(it, it, it) }
	}
}

internal class FrontierIndex(
	private val view: CoarseVoxelView,
	private val moves: SimpleMoveLibrary,
	private val goal: Stance,
	existing: FrontierCells? = null,
	private val maintains: Boolean = existing == null,
	private val heading: Heading? = null,
) {
	val cells: FrontierCells = existing ?: FrontierCells(view, moves)

	private val goalKey = PackedStance.pack(goal, SpeedClass.STOPPED)
	private val costs = Long2DoubleOpenHashMap()
	private var refused = false
	private var stale = true
	private var synced = -1L

	val size: Int get() = table().size

	val refusing: Boolean get() = refused

	val scanned: Int get() = if (cells.built) table().size else 0

	operator fun contains(stance: Stance): Boolean = table().containsKey(PackedStance.pack(stance, SpeedClass.STOPPED))

	private val unknownTicksPerBlock = maxOf(moves.sustainedTicksPerBlock, moves.catalog.options.frontierTicksPerBlock)

	private val ascentTicksPerBlock = moves.heuristic(0, 0, 0, 0, 1, 0)

	fun cost(node: Long): Double {
		if (refused) return Double.NaN
		if (!cells.built && !cells.borders(PackedStance.unpackX(node), PackedStance.unpackY(node), PackedStance.unpackZ(node))) return Double.NaN
		return table().getOrDefault(PackedStance.stanceKey(node), Double.NaN)
	}

	inline fun forEach(action: (Stance, Double) -> Unit) {
		val iterator = entries().fastIterator()
		while (iterator.hasNext()) {
			val entry = iterator.next()
			action(PackedStance.stance(entry.longKey), entry.doubleValue)
		}
	}

	inline fun forEachKey(action: (Long) -> Unit) {
		val iterator = keys().iterator()
		while (iterator.hasNext()) action(iterator.nextLong())
	}

	@PublishedApi
	internal fun keys() = table().keys

	fun transitCost(from: Long, to: Long, floor: Double): Double {
		val realistic = unknownTicks(
			(PackedStance.unpackX(to) - PackedStance.unpackX(from)).toDouble(),
			PackedStance.unpackY(to) - PackedStance.unpackY(from),
			(PackedStance.unpackZ(to) - PackedStance.unpackZ(from)).toDouble(),
		)
		return maxOf(
			floor, moves.heuristic(
				PackedStance.unpackX(from), PackedStance.unpackY(from), PackedStance.unpackZ(from),
				PackedStance.unpackX(to), PackedStance.unpackY(to), PackedStance.unpackZ(to),
			), realistic
		)
	}

	@PublishedApi
	internal fun entries() = table().long2DoubleEntrySet()

	fun reset() {
		refused = heading == null && FrontierAnchors.refusesOptimism(view, moves, goal)
		stale = true
	}

	fun refresh(changed: List<CellBox>) {
		if (maintains) cells.refresh(changed)
		reset()
	}

	private fun table(): Long2DoubleOpenHashMap {
		if (!refused) cells.ensure()
		if (!stale && (refused || synced == cells.revision)) return costs
		stale = false
		synced = cells.revision
		costs.clear()
		if (!refused) cells.forEach { key -> if (key != goalKey) costs.put(key, optimisticCost(PackedStance.stance(key))) }
		return costs
	}

	private fun optimisticCost(anchor: Stance): Double {
		heading?.let {
			val remaining = it.remaining(anchor.x, anchor.z)
			return maxOf(moves.progress(remaining), remaining * unknownTicksPerBlock)
		}
		val realistic = unknownTicks((goal.x - anchor.x).toDouble(), goal.y - anchor.y, (goal.z - anchor.z).toDouble())
		return maxOf(moves.heuristic(anchor, goal), realistic)
	}

	private fun unknownTicks(dx: Double, dy: Int, dz: Double): Double =
		planarLength(dx, dz) * unknownTicksPerBlock + maxOf(dy, 0) * ascentTicksPerBlock
}

object FrontierAnchors {
	fun goalResolved(view: CoarseVoxelView, goal: Stance): Boolean =
		view.isKnown(goal.x, goal.y - 1, goal.z) &&
				view.isKnown(goal.x, goal.y, goal.z) &&
				view.isKnown(goal.x, goal.y + 1, goal.z)

	fun refusesOptimism(view: CoarseVoxelView, moves: SimpleMoveLibrary, goal: Stance): Boolean =
		goalResolved(view, goal) && !moves.isStance(view, goal) && !WaterCells.inOpenColumn(view, goal, goal)
}
