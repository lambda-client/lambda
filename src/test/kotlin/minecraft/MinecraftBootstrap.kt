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

package minecraft

import net.minecraft.Bootstrap
import net.minecraft.SharedConstants
import net.minecraft.registry.DynamicRegistryManager
import net.minecraft.registry.Registries
import net.minecraft.registry.tag.TagGroupLoader
import net.minecraft.resource.LifecycledResourceManagerImpl
import net.minecraft.resource.ResourceType
import net.minecraft.resource.VanillaDataPackProvider

/**
 * The game's registries with the vanilla data pack's tags bound, as a server has them after
 * loading its data packs: enough to turn block states into the physics the planner captures.
 * The console streams the bootstrap routes into its logger are put back, so test output keeps
 * its format.
 */
object MinecraftBootstrap {
	private val bootstrapped: Unit by lazy {
		val out = System.out
		val err = System.err
		SharedConstants.createGameVersion()
		Bootstrap.initialize()
		System.setOut(out)
		System.setErr(err)
		LifecycledResourceManagerImpl(ResourceType.SERVER_DATA, listOf(VanillaDataPackProvider.createDefaultPack())).use { resources ->
			TagGroupLoader.startReload(resources, DynamicRegistryManager.of(Registries.REGISTRIES)).forEach { it.apply() }
		}
	}

	fun ensure() = bootstrapped
}
