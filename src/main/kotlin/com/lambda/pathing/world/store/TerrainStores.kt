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

package com.lambda.pathing.world.store

import com.lambda.util.FolderRegistry
import net.minecraft.client.MinecraftClient
import net.minecraft.util.WorldSavePath
import net.minecraft.world.World
import java.nio.file.Path

object TerrainStores {
	private var open: TerrainStore? = null

	@Synchronized
	fun of(world: World): TerrainStore {
		val directory = directoryOf(world)
		open?.takeIf { it.directory == directory }?.let { return it }
		close()
		return TerrainStore(directory).also { open = it }
	}

	fun directoryOf(world: World): Path {
		val dimension = world.registryKey.value
		return FolderRegistry.cache.resolve("terrain").resolve(worldName()).resolve(dimension.namespace).resolve(dimension.path)
	}

	@Synchronized
	fun sync(directory: Path) {
		open?.takeIf { it.directory == directory }?.sync()
	}

	@Synchronized
	fun close() {
		open?.close()
		open = null
	}

	private fun worldName(): String {
		val client = MinecraftClient.getInstance()
		val server = client.server
		val name = when {
			server != null -> "${server.getSavePath(WorldSavePath.ROOT).normalize().fileName}-%08x".format(server.overworld.seed.hashCode())
			else -> client.currentServerEntry?.address ?: "unknown"
		}
		return name.lowercase().replace(UNSAFE, "_")
	}

	private val UNSAFE = Regex("[^a-z0-9._-]")
}
