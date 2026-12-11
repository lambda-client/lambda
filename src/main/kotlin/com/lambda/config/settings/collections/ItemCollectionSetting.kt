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
import com.lambda.config.serializers.ItemSerializer
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.registry.Registries

@ConfigEntryDsl
@JvmName("itemSetSetting2")
fun Config.itemSetSetting(
	name: String,
	defaultValue: Set<Item>,
	immutableCollection: Collection<Item> = Registries.ITEM.toList(),
	description: String = "",
	visibility: () -> Boolean = { true }
) = itemSetSetting(name, defaultValue, { immutableCollection }, description, visibility)

@ConfigEntryDsl
@JvmName("itemSetSetting7")
fun Config.itemSetSetting(
	name: String,
	defaultValue: Set<Item>,
	options: () -> Collection<Item>,
	description: String = "",
	visibility: () -> Boolean = { true }
) = setting(name) { layer -> ItemCollectionSetting(name, description, this, layer, visibility, options, defaultValue.toMutableSet()) }

class ItemCollectionSetting(
	name: String,
	description: String,
	config: Config,
	layer: SettingEntryLayer<CollectionSetting<Item, MutableSet<Item>>, MutableSet<Item>>,
	visibility: () -> Boolean,
	options: () -> Collection<Item>,
	defaultValue: MutableSet<Item>
) : CollectionSetting<Item, MutableSet<Item>>(
	name,
	description,
	config,
	layer,
	visibility,
	defaultValue,
	options,
	typeFactory.constructCollectionType(Collection::class.java, Item::class.java),
	serialize = true,
	wrap = { items, missing -> SettingSet(items, missing) }
) {
	override fun label(item: Item) = ItemSerializer.stringify(item)
	override fun icon(item: Item) = ItemStack(item)
}
