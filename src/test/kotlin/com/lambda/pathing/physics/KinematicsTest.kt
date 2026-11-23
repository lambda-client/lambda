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

package com.lambda.pathing.physics

import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.launch.BallisticProfile
import kotlin.test.Test
import kotlin.test.assertEquals

class KinematicsTest {
    @Test
    fun `fall step is gravity then vanilla drag, and the coarse fall table is built from it`() {
        val drag = Vanilla.VERTICAL_DRAG.toDouble()
        assertEquals((0.0 + Vanilla.GRAVITY) * drag, BallisticProfile.VANILLA.fallStep(0.0))
        assertEquals((-0.5 + Vanilla.GRAVITY) * drag, BallisticProfile.VANILLA.fallStep(-0.5))
        var velocity = 0.0
        var fallen = 0.0
        var tick = 0
        var depth = 1
        val expected = DoubleArray(13)
        while (depth <= 12) {
            tick++
            velocity = (velocity + Vanilla.GRAVITY) * drag
            fallen += velocity
            while (depth <= 12 && fallen >= depth) {
                expected[depth] = tick.toDouble()
                depth++
            }
        }
        for (d in 1..12) assertEquals(expected[d], CoarseMoveRates.fallTicks(d), "depth $d")
    }
}
