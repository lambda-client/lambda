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

package com.lambda.pathing.planning

import com.lambda.pathing.world.block.HazardRules
import com.lambda.pathing.world.store.TerrainRecorder
import com.lambda.pathing.world.store.TerrainStores
import com.lambda.pathing.world.streaming.MinecraftTerrainSource
import com.lambda.pathing.world.streaming.PathingWorld
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.client.world.ClientWorld
import net.minecraft.util.math.BlockPos
import net.minecraft.world.chunk.ChunkSection

internal object PathingWorlds {
	class Terrain internal constructor(
		private val level: ClientWorld,
		private val player: ClientPlayerEntity,
		private val hazards: HazardRules,
		private val searchDistance: Int,
		val world: PathingWorld,
		val recorder: TerrainRecorder?,
	) {
		internal var users = 0

		internal var idleSince = 0L

		val shelf = EdgeShelf(world)

		internal fun serves(player: ClientPlayerEntity, preparation: PlanningPreparation): Boolean =
			level === player.entityWorld && this.player === player && hazards == preparation.moveOptions.hazards &&
					searchDistance == preparation.searchDistance &&
					(recorder != null) == (preparation.dumpDirectory != null)
	}

	private val open = ArrayList<Terrain>()

	@Synchronized
	fun acquire(player: ClientPlayerEntity, preparation: PlanningPreparation): Terrain {
		val kept = open.firstOrNull { it.serves(player, preparation) }?.takeIf {
			it.users > 0 || it.world.forgetBeyondLive().also { forgot -> if (forgot) it.world.restartAdmission(preparation.startDistance) }
		}
		val terrain = kept ?: build(player, preparation).also { open += it }
		for (idle in open.filter { it !== terrain && it.users == 0 }) close(idle)
		terrain.users++
		return terrain
	}

	@Synchronized
	fun release(terrain: Terrain) {
		if (--terrain.users > 0 || terrain !in open) return
		terrain.idleSince = System.nanoTime()
	}

	@Synchronized
	fun expire() {
		if (open.isEmpty()) return
		val now = System.nanoTime()
		for (idle in open.filter { it.users == 0 && now - it.idleSince > KEEP_WARM_NANOS }) close(idle)
	}

	private fun close(terrain: Terrain) {
		open.remove(terrain)
		terrain.shelf.close()
		terrain.world.close()
	}

	@Synchronized
	fun clear() {
		for (terrain in open) terrain.shelf.close()
		open.clear()
	}

	@Synchronized
	fun onBlockChanged(pos: BlockPos) {
		for (terrain in open) terrain.world.onBlockChanged(pos)
	}

	@Synchronized
	fun onChunkLoaded(chunkX: Int, chunkZ: Int) {
		for (terrain in open) terrain.world.onChunkLoaded(chunkX, chunkZ)
	}

	@Synchronized
	fun onChunkUnloaded(chunkX: Int, chunkZ: Int, sections: Array<ChunkSection>?) {
		for (terrain in open) terrain.world.onChunkUnloaded(chunkX, chunkZ, sections)
	}

	private fun build(player: ClientPlayerEntity, preparation: PlanningPreparation): Terrain {
		val level = player.entityWorld as ClientWorld
		val recorder = preparation.dumpDirectory?.let { TerrainRecorder(level, TerrainStores.of(level)) }
		val source = MinecraftTerrainSource(level, player, searchDistance = preparation.searchDistance, startDistance = preparation.startDistance)
		val world = PathingWorld(preparation.bounds, source, preparation.moveOptions.hazards, recorder)
		return Terrain(level, player, preparation.moveOptions.hazards, preparation.searchDistance, world, recorder)
	}

	private const val KEEP_WARM_NANOS = 180_000_000_000L
}
