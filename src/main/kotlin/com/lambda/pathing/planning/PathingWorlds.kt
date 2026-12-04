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
		private val avoidMobs: Boolean,
		private val searchDistance: Int,
		val world: PathingWorld,
		val recorder: TerrainRecorder?,
	) {
		internal var users = 0

		internal fun serves(player: ClientPlayerEntity, preparation: PlanningPreparation): Boolean =
			level === player.entityWorld && this.player === player && hazards == preparation.moveOptions.hazards &&
					avoidMobs == preparation.moveOptions.avoidMobs && searchDistance == preparation.searchDistance &&
					(recorder != null) == (preparation.dumpDirectory != null)
	}

	private val open = ArrayList<Terrain>()

	@Synchronized
	fun acquire(player: ClientPlayerEntity, preparation: PlanningPreparation): Terrain {
		val terrain = open.firstOrNull { it.serves(player, preparation) } ?: build(player, preparation).also { open += it }
		terrain.users++
		return terrain
	}

	@Synchronized
	fun release(terrain: Terrain) {
		if (--terrain.users > 0 || !open.remove(terrain)) return
		terrain.world.close()
	}

	@Synchronized
	fun clear() {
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
		val source = MinecraftTerrainSource(level, player, preparation.moveOptions.avoidMobs, searchDistance = preparation.searchDistance)
		val world = PathingWorld(preparation.bounds, source, preparation.moveOptions.hazards, recorder)
		return Terrain(level, player, preparation.moveOptions.hazards, preparation.moveOptions.avoidMobs, preparation.searchDistance, world, recorder)
	}
}
