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

package com.lambda.pathing.world.streaming

import com.lambda.pathing.physics.EntityBodies
import com.lambda.pathing.world.block.BlockPhysicsTable
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import net.minecraft.world.chunk.ChunkSection

internal interface TerrainSource {
	fun isReadable(chunkX: Int, chunkZ: Int): Boolean

	fun mayLoad(chunkX: Int, chunkZ: Int): Boolean

	fun derive(sectionKey: Long, table: BlockPhysicsTable): ImmutableSnapshotSection?

	fun physicsAt(x: Int, y: Int, z: Int, table: BlockPhysicsTable): SnapshotBlockPhysics?

	fun physicsReader(table: BlockPhysicsTable): (Int, Int, Int) -> SnapshotBlockPhysics? = { x, y, z -> physicsAt(x, y, z, table) }

	fun reloadUnchanged(chunkX: Int, chunkZ: Int): Boolean = false

	fun forgetFingerprint(chunkX: Int, chunkZ: Int) {}

	fun chunkFlags(chunkX: Int, chunkZ: Int, table: BlockPhysicsTable): Int

	fun forEachReadableChunk(action: (chunkX: Int, chunkZ: Int) -> Unit)

	fun attach(chunkX: Int, chunkZ: Int): Boolean

	fun detach(chunkX: Int, chunkZ: Int, sections: Array<ChunkSection>?): LongArray

	val playerChunkX: Int

	val playerChunkZ: Int

	val viewDistance: Int

	fun isOnClientThread(): Boolean

	fun trackBodies(): EntityBodies = EntityBodies.NONE

	fun admits(chunkX: Int, chunkZ: Int): Boolean = true

	fun forgetBeyondLive(): LongArray = LongArray(0)

	fun growAdmission(): Boolean = false

	fun restartAdmission(radius: Int) {}

	val admissionComplete: Boolean get() = true

	fun admissions(admit: (chunkX: Int, chunkZ: Int) -> Unit) {}

	companion object {
		val NO_CELLS = LongArray(0)
	}
}
