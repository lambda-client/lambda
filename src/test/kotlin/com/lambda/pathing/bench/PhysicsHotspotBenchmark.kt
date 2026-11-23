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

package com.lambda.pathing.bench

import com.lambda.pathing.movement.launch.BallisticProfile
import com.lambda.pathing.movement.launch.LaunchMode
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import org.junit.jupiter.api.Tag
import kotlin.test.Test
import kotlin.time.measureTime

@Tag("bench")
class PhysicsHotspotBenchmark {
    @Test
    fun benchmark() {
        val profile = BallisticProfile.VANILLA
        measure("fly") { i -> profile.fly(LaunchMode.SPRINT_JUMP, 0.1 + (i % 8) * 0.05, -(i % 3).toDouble()) }
        measure("bounce") { i -> profile.bounce(0.1 + (i % 8) * 0.05, 4.0, -2.0, sprint = true) }
        val environment = SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-8, 90, -8, 8, 110, 8),
            buildMap { for (x in -5..5) for (z in -5..5) put(BlockPos(x, 99, z), SnapshotBlockPhysics.FULL_CUBE) },
        )
        val boxes = List(8) { i -> Box(-0.3 + i * 0.1, 99.999999, 0.2, 0.3 + i * 0.1, 100.0, 0.8) }
        val positions = List(8) { i -> Vec3d(i * 0.1, 100.0, 0.5) }
        measure("support") { i -> environment.findSupportingBlockPos(boxes[i % 8], positions[i % 8]) }
    }

    private fun measure(name: String, operation: (Int) -> Any?) {
        val warmUntil = System.nanoTime() + 1_000_000_000L
        do { repeat(1000) { sink = operation(it) } } while (System.nanoTime() < warmUntil)
        val iterations = 20_000
        val samples = List(5) {
            measureTime { repeat(iterations) { sink = operation(it) } }.inWholeNanoseconds.toDouble() / iterations / 1000
        }
        val bytes = PlannerBenchmark.allocatedBytes { repeat(iterations) { sink = operation(it) } } / iterations
        println("[physics-hotspot] $name median-us=${samples.sorted()[2]} bytes/op=$bytes samples=$samples")
    }

    companion object {
        @Volatile private var sink: Any? = null
    }
}
