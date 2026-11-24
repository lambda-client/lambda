package com.lambda.pathing.world

import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.FakeTerrainSource
import com.lambda.pathing.fixtures.water
import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import com.lambda.pathing.world.streaming.PathingWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkSectionPos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AirFieldTest {
    private val reach = WaterCells.AIR_REACH_BLOCKS

    @Test
    fun `the field answers like a search from every cell`() {
        for (seed in 1..3) {
            val random = Random(seed)
            val cells = HashMap<Long, SnapshotBlockPhysics>()
            val xs = 20..100
            val ys = 20..100
            val zs = -45..40
            for (x in xs) for (y in ys) for (z in zs) {
                val shell = x == xs.first || x == xs.last || y == ys.first || y == ys.last || z == zs.first || z == zs.last
                cells[BlockPos.asLong(x, y, z)] = when {
                    shell -> SnapshotBlockPhysics.FULL_CUBE
                    random.nextInt(100) < 12 -> SnapshotBlockPhysics.FULL_CUBE
                    else -> SnapshotBlockPhysics.water(1.0f)
                }
            }
            repeat(4) {
                val x = random.nextInt(xs.first + 2, xs.last - 3)
                val z = random.nextInt(zs.first + 2, zs.last - 3)
                for (y in ys.last - 6..ys.last) cells[BlockPos.asLong(x, y, z)] = SnapshotBlockPhysics.AIR
            }
            repeat(6) {
                val x = random.nextInt(xs.first + 3, xs.last - 4)
                val y = random.nextInt(ys.first + 3, ys.last - 12)
                val z = random.nextInt(zs.first + 3, zs.last - 4)
                for (dx in 0..1) for (dy in 0..2) for (dz in 0..1) cells[BlockPos.asLong(x + dx, y + dy, z + dz)] = SnapshotBlockPhysics.AIR
                for (dx in 0..1) for (dz in 0..1) cells[BlockPos.asLong(x + dx, y - 1, z + dz)] = SnapshotBlockPhysics.FULL_CUBE
            }
            val view = environment(cells)
            val plain = object : CoarseVoxelView by view {
                override val revision: Any? get() = null
            }
            val water = cells.entries.filter { it.value.water != null }.map { it.key }.sorted()
            var reached = 0
            var compared = 0
            repeat(2) {
                for (index in water.indices step 97) {
                    val key = water[index]
                    val stance = Stance(BlockPos.unpackLongX(key), BlockPos.unpackLongY(key), BlockPos.unpackLongZ(key))
                    val expected = WaterCells.breathableWithin(plain, stance, reach)
                    assertEquals(expected, WaterCells.breathableWithin(view, stance, reach), "seed $seed at $stance")
                    if (expected) reached++
                    compared++
                }
            }
            assertTrue(reached > compared / 20 && reached < compared * 19 / 20, "seed $seed must mix both answers: $reached of $compared")
        }
    }

    @Test
    fun `a change within reach is seen by the next question`() {
        val bounds = SimulationSnapshotBounds(-64, 0, -64, 63, 127, 63)
        val source = FakeTerrainSource(groundY = 64, viewDistance = 8).apply { loadSquare(2) }
        for (x in 2..12) for (z in 2..12) for (y in 50..62) source.set(x, y, z, SnapshotBlockPhysics.water(1.0f))
        val world = PathingWorld(bounds, source, HazardRules.AVOID_ALL)
        val view = world.snapshot
        val deep = Stance(7, 52, 7)
        repeat(8) { assertFalse(WaterCells.breathableWithin(view, deep, reach), "a sealed pool has no air") }

        source.set(3, 63, 3, SnapshotBlockPhysics.AIR)
        world.onBlockChanged(BlockPos(3, 63, 3))

        repeat(8) { assertTrue(WaterCells.breathableWithin(view, deep, reach), "the opened roof lets the surface breathe") }
    }

    private fun environment(cells: Map<Long, SnapshotBlockPhysics>): SnapshotSimulationEnvironment {
        val builders = HashMap<Long, ImmutableSnapshotSection.Builder>()
        for ((key, physics) in cells) {
            val x = BlockPos.unpackLongX(key)
            val y = BlockPos.unpackLongY(key)
            val z = BlockPos.unpackLongZ(key)
            builders.getOrPut(ChunkSectionPos.asLong(x shr 4, y shr 4, z shr 4)) { ImmutableSnapshotSection.Builder() }.set(x, y, z, physics)
        }
        val bounds = SimulationSnapshotBounds(-64, 0, -64, 127, 127, 63)
        return SnapshotSimulationEnvironment(bounds, builders.mapValues { it.value.build() }, SnapshotBlockPhysics.AIR)
    }
}
