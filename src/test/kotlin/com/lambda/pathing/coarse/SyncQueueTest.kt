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

import com.lambda.pathing.core.Stance
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyncQueueTest {
    private fun key(x: Int, y: Int = 64, z: Int = 0) = PackedStance.stanceKey(PackedStance.pack(Stance(x, y, z), SpeedClass.STOPPED))

    @Test
    fun `a budget takes the lowest keys and leaves the rest queued`() {
        val queue = SyncQueue()
        val keys = listOf(key(5), key(1), key(3)).sorted()
        keys.reversed().forEach { queue.add(SyncQueue.Mode.CHANGED, it) }
        assertContentEquals(keys.take(2).toLongArray(), queue.poll(SyncQueue.Mode.CHANGED, 2))
        assertEquals(1, queue.size)
        assertContentEquals(longArrayOf(), queue.poll(SyncQueue.Mode.LOCAL, 4))
        assertContentEquals(keys.drop(2).toLongArray(), queue.poll(SyncQueue.Mode.CHANGED, 4))
        assertTrue(queue.isEmpty)
    }

    @Test
    fun `the nearest stances are taken across modes`() {
        val queue = SyncQueue()
        queue.add(SyncQueue.Mode.CHANGED, key(40))
        queue.add(SyncQueue.Mode.CHANGED, key(2))
        queue.add(SyncQueue.Mode.LOCAL, key(1))
        queue.add(SyncQueue.Mode.ARRIVED, key(30))
        val taken = queue.pollNearest(Stance(0, 64, 0), 2)
        assertContentEquals(longArrayOf(key(2)), taken[SyncQueue.Mode.CHANGED.ordinal])
        assertContentEquals(longArrayOf(key(1)), taken[SyncQueue.Mode.LOCAL.ordinal])
        assertContentEquals(longArrayOf(), taken[SyncQueue.Mode.ARRIVED.ordinal])
        assertEquals(2, queue.size)
        assertContentEquals(longArrayOf(key(40)), queue.poll(SyncQueue.Mode.CHANGED, 8))
        assertContentEquals(longArrayOf(key(30)), queue.poll(SyncQueue.Mode.ARRIVED, 8))
    }
}
