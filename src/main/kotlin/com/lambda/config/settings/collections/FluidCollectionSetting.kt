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

package com.lambda.config.settings.collections

import com.lambda.Lambda.typeFactory
import com.lambda.config.Config
import com.lambda.config.entries.ConfigEntryDsl
import com.lambda.config.entries.SettingEntryLayer
import com.lambda.config.serializers.FluidSerializer
import net.minecraft.fluid.Fluid
import net.minecraft.registry.Registries

@ConfigEntryDsl
@JvmName("fluidSetSetting3")
fun Config.fluidSetSetting(
	name: String,
	defaultValue: Set<Fluid>,
	immutableCollection: Collection<Fluid> = Registries.FLUID.toList(),
	description: String = "",
	visibility: () -> Boolean = { true }
) = fluidSetSetting(name, defaultValue, { immutableCollection }, description, visibility)

@ConfigEntryDsl
@JvmName("fluidSetSetting8")
fun Config.fluidSetSetting(
	name: String,
	defaultValue: Set<Fluid>,
	options: () -> Collection<Fluid>,
	description: String = "",
	visibility: () -> Boolean = { true }
) = setting(name) { layer -> FluidCollectionSetting(name, description, this, layer, visibility, options, defaultValue.toMutableSet()) }

class FluidCollectionSetting(
	name: String,
	description: String,
	config: Config,
	layer: SettingEntryLayer<CollectionSetting<Fluid, MutableSet<Fluid>>, MutableSet<Fluid>>,
	visibility: () -> Boolean,
	options: () -> Collection<Fluid>,
	defaultValue: MutableSet<Fluid>
) : CollectionSetting<Fluid, MutableSet<Fluid>>(
	name,
	description,
	config,
	layer,
	visibility,
	defaultValue,
	options,
	typeFactory.constructCollectionType(MutableCollection::class.java, Fluid::class.java),
	serialize = true,
	wrap = { items, missing -> SettingSet(items, missing) }
) {
	override fun label(item: Fluid) = FluidSerializer.stringify(item)
}
