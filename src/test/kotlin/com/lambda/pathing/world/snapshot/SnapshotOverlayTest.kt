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

import com.lambda.pathing.fixtures.water
import com.lambda.pathing.world.block.BlockPhysicsTable
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import it.unimi.dsi.fastutil.longs.LongArrayList
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkSectionPos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SnapshotOverlayTest {
    @Test
    fun `the section store copies on write and reads without boxing the key`() {
        val key = ChunkSectionPos.asLong(1, 2, 3)
        val section = ImmutableSnapshotSection.Builder().apply { fill(SnapshotBlockPhysics.FULL_CUBE) }.build()
        val empty = SectionStore.EMPTY
        val one = empty.with(key, section)
        assertEquals(0, empty.size)
        assertEquals(1, one.size)
        assertTrue(one.isKnown(key))
        assertEquals(section, one[key])
        val none = one.without(LongArrayList.of(key))
        assertEquals(1, one.size)
        assertEquals(0, none.size)
        var visited = 0
        one.forEach { k, s -> visited++; assertEquals(key, k); assertEquals(section, s) }
        assertEquals(1, visited)
    }

    @Test
    fun `the section store keeps every key across region boundaries and negative coordinates`() {
        val section = ImmutableSnapshotSection.Builder().apply { fill(SnapshotBlockPhysics.FULL_CUBE) }.build()
        val keys = buildList {
            for (x in -5..4) for (y in -9..8 step 3) for (z in -6..5 step 2) add(ChunkSectionPos.asLong(x, y, z))
            add(ChunkSectionPos.asLong(-2_000_000, -500_000, 1_999_999))
            add(ChunkSectionPos.asLong(1_999_999, 500_000, -2_000_000))
        }
        val store = keys.fold(SectionStore.EMPTY) { store, key -> store.with(key, section) }
        assertEquals(keys.size, store.size)
        assertTrue(keys.all { store[it] === section })
        assertEquals(null, store[ChunkSectionPos.asLong(-5, -8, -6)])
        val visited = HashSet<Long>()
        store.forEach { key, _ -> assertTrue(visited.add(key), "key $key visited twice") }
        assertEquals(keys.toSet(), visited)
        val removed = keys.filterIndexed { index, _ -> index % 3 == 0 }
        val trimmed = store.without(LongArrayList(removed))
        assertEquals(keys.size - removed.size, trimmed.size)
        assertTrue(removed.none { trimmed.isKnown(it) })
        assertTrue(keys.filterIndexed { index, _ -> index % 3 != 0 }.all { trimmed[it] === section })
        assertTrue(keys.all { store[it] === section }, "removal must not touch the store it was derived from")
    }

    @Test
    fun `the store counts what its sections carry and forgets it when they leave`() {
        val key = ChunkSectionPos.asLong(1, 2, 3)
        val wet = ImmutableSnapshotSection.Builder().apply { fill(SnapshotBlockPhysics.AIR); replace(0, 0, 0, SnapshotBlockPhysics.water()) }.build()
        val store = SectionStore.EMPTY.with(key, wet)
        assertTrue(store.flags and BlockPhysicsTable.WATER != 0)
        assertTrue(store.anyWithin(BlockPhysicsTable.WATER, 16, 32, 48, 31, 47, 63))
        assertFalse(store.anyWithin(BlockPhysicsTable.WATER, 32, 32, 48, 47, 47, 63), "the neighbouring section holds no water")
        assertFalse(store.anyWithin(BlockPhysicsTable.HONEY, 16, 32, 48, 31, 47, 63))
        assertEquals(0, store.without(LongArrayList.of(key)).flags)
    }

    @Test
    fun `an edit that adds water is visible to the simulator's water gate`() {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        for (x in 0..3) for (z in 0..3) blocks[BlockPos(x, 63, z)] = SnapshotBlockPhysics.FULL_CUBE
        val dry = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(0, 60, 0, 15, 70, 15), blocks)
        assertFalse(dry.mayContainWater(0, 60, 0, 15, 70, 15))
        val flooded = dry.edited(listOf(CellEdit(1, 64, 1, SnapshotBlockPhysics.water())))
        assertTrue(flooded.mayContainWater(0, 60, 0, 15, 70, 15))
        assertFalse(dry.mayContainWater(0, 60, 0, 15, 70, 15), "the edit must not leak into the world it was made over")
    }
}
