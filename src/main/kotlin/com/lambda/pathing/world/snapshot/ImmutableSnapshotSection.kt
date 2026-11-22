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

import com.lambda.pathing.world.SECTION_CELL_COUNT
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkSectionPos

internal class ImmutableSnapshotSection private constructor(
	private val palette: Array<SnapshotBlockPhysics>,
	private val byteIndices: ByteArray?,
	private val shortIndices: ShortArray?,
) {
	val paletteSize: Int get() = palette.size
	val bouncy: Boolean = palette.any { it.coarseVoxel.bouncy }
	val watery: Boolean = palette.any { it.water != null }
	val bubbly: Boolean = palette.any { it.water?.bubbles != null }
	val hot: Boolean = palette.any { it.hotFloor }
	val honeyed: Boolean = palette.any { it.honey }
	val exceeding: Boolean = palette.any { it.exceedsCube }
	val unsupported: Boolean = palette.any { it.unsupportedPhysics != null }
	val soft: Boolean = palette.any { it.water != null || it.fallRule.cushions && !it.coarseVoxel.bouncy }
	val toggling: Boolean = palette.any { it.toggle != null }
	val indexStorageBytes: Int get() = byteIndices?.size ?: shortIndices?.size?.times(Short.SIZE_BYTES) ?: 0

	operator fun get(x: Int, y: Int, z: Int): SnapshotBlockPhysics = cell(localIndex(x, y, z))

	fun with(x: Int, y: Int, z: Int, physics: SnapshotBlockPhysics): ImmutableSnapshotSection {
		val index = localIndex(x, y, z)
		if (cell(index) == physics) return this
		val bytes = byteIndices ?: if (palette.size == 1) ByteArray(SECTION_CELL_COUNT) else null
		val existing = palette.indexOf(physics)
		if (bytes == null || existing < 0 && palette.size >= BYTE_PALETTE) return Builder(this).apply { replace(x, y, z, physics) }.build()
		val patched = if (bytes === byteIndices) bytes.copyOf() else bytes
		patched[index] = (if (existing >= 0) existing else palette.size).toByte()
		return ImmutableSnapshotSection(if (existing >= 0) palette else palette + physics, patched, null)
	}

	fun forEachDifference(other: ImmutableSnapshotSection, action: (Int) -> Unit) {
		if (palette.size == 1 && other.palette.size == 1) {
			if (palette[0] != other.palette[0]) for (index in 0 until SECTION_CELL_COUNT) action(index)
			return
		}
		for (index in 0 until SECTION_CELL_COUNT) if (cell(index) != other.cell(index)) action(index)
	}

	private fun cell(index: Int): SnapshotBlockPhysics {
		if (palette.size == 1) return palette[0]
		byteIndices?.let { return palette[it[index].toInt() and 0xff] }
		val shorts = shortIndices ?: error("Non-uniform snapshot section has no indices")
		return palette[shorts[index].toInt() and 0xffff]
	}

	fun classify(planes: Array<LongArray>) {
		if (palette.size == 1) return palette[0].cellClass.fill(planes)
		val classes = Array(palette.size) { palette[it].cellClass }
		val bytes = byteIndices
		if (bytes != null) {
			for (index in 0 until SECTION_CELL_COUNT) classes[bytes[index].toInt() and 0xff].mark(planes, index)
			return
		}
		val shorts = shortIndices ?: error("Non-uniform snapshot section has no indices")
		for (index in 0 until SECTION_CELL_COUNT) classes[shorts[index].toInt() and 0xffff].mark(planes, index)
	}

	class Builder() {
		private val cells = Array(SECTION_CELL_COUNT) { SnapshotBlockPhysics.AIR }
		private var writes = 0

		internal constructor(source: ImmutableSnapshotSection) : this() {
			for (index in 0 until SECTION_CELL_COUNT) cells[index] = source.cell(index)
		}

		fun set(x: Int, y: Int, z: Int, physics: SnapshotBlockPhysics) {
			cells[localIndex(x, y, z)] = physics
			writes++
		}

		fun replace(x: Int, y: Int, z: Int, physics: SnapshotBlockPhysics) {
			cells[localIndex(x, y, z)] = physics
		}

		fun fill(physics: SnapshotBlockPhysics) {
			cells.fill(physics)
			writes = SECTION_CELL_COUNT
		}

		fun build(expectedWrites: Int? = null): ImmutableSnapshotSection {
			expectedWrites?.let {
				require(writes == it) { "Snapshot section captured $writes cells, expected $it" }
			}

			val palette = ArrayList<SnapshotBlockPhysics>()
			val paletteIndices = HashMap<SnapshotBlockPhysics, Int>()
			val indices = IntArray(SECTION_CELL_COUNT)
			cells.forEachIndexed { cellIndex, physics ->
				indices[cellIndex] = paletteIndices.getOrPut(physics) {
					palette.add(physics)
					palette.lastIndex
				}
			}

			if (palette.size == 1) {
				return ImmutableSnapshotSection(arrayOf(palette[0]), null, null)
			}
			if (palette.size <= 256) {
				return ImmutableSnapshotSection(
					palette.toTypedArray(),
					ByteArray(SECTION_CELL_COUNT) { indices[it].toByte() },
					null,
				)
			}
			return ImmutableSnapshotSection(
				palette.toTypedArray(),
				null,
				ShortArray(SECTION_CELL_COUNT) { indices[it].toShort() },
			)
		}
	}

	companion object {
		private const val BYTE_PALETTE = 256

		fun uniform(physics: SnapshotBlockPhysics): ImmutableSnapshotSection = ImmutableSnapshotSection(arrayOf(physics), null, null)

		internal fun indexed(palette: Array<SnapshotBlockPhysics>, indices: IntArray): ImmutableSnapshotSection = when {
			palette.size == 1 -> uniform(palette[0])
			palette.size <= BYTE_PALETTE -> ImmutableSnapshotSection(palette, ByteArray(SECTION_CELL_COUNT) { indices[it].toByte() }, null)
			else -> ImmutableSnapshotSection(palette, null, ShortArray(SECTION_CELL_COUNT) { indices[it].toShort() })
		}

		fun sectionsOf(blocks: Map<BlockPos, SnapshotBlockPhysics>): Map<Long, ImmutableSnapshotSection> {
			val builders = HashMap<Long, Builder>()
			blocks.forEach { (pos, physics) -> builders.getOrPut(ChunkSectionPos.toLong(pos), ::Builder).set(pos.x, pos.y, pos.z, physics) }
			return builders.mapValues { (_, builder) -> builder.build() }
		}

		private fun localIndex(x: Int, y: Int, z: Int): Int =
			((y and 15) shl 8) or ((z and 15) shl 4) or (x and 15)
	}
}

