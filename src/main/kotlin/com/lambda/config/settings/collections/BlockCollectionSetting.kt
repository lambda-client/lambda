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
import com.lambda.config.serializers.BlockSerializer
import net.minecraft.block.Block
import net.minecraft.item.ItemStack
import net.minecraft.registry.Registries

@ConfigEntryDsl
@JvmName("blockSetSetting1")
fun Config.blockSetSetting(
	name: String,
	defaultValue: Set<Block>,
	immutableCollection: Collection<Block> = Registries.BLOCK.toList(),
	description: String = "",
	visibility: () -> Boolean = { true }
) = blockSetSetting(name, defaultValue, { immutableCollection }, description, visibility)

@ConfigEntryDsl
@JvmName("blockSetSetting6")
fun Config.blockSetSetting(
	name: String,
	defaultValue: Set<Block>,
	options: () -> Collection<Block>,
	description: String = "",
	visibility: () -> Boolean = { true }
) = setting(name) { layer -> BlockCollectionSetting(name, description, this, layer, visibility, options, defaultValue.toMutableSet()) }

class BlockCollectionSetting(
	name: String,
	description: String,
	config: Config,
	layer: SettingEntryLayer<CollectionSetting<Block, MutableSet<Block>>, MutableSet<Block>>,
	visibility: () -> Boolean,
	options: () -> Collection<Block>,
	defaultValue: MutableSet<Block>
) : CollectionSetting<Block, MutableSet<Block>>(
	name,
	description,
	config,
	layer,
	visibility,
	defaultValue,
	options,
	typeFactory.constructCollectionType(MutableCollection::class.java, Block::class.java),
	serialize = true,
	wrap = { items, missing -> SettingSet(items, missing) }
) {
	override fun label(item: Block) = BlockSerializer.stringify(item)
	override fun icon(item: Block) = ItemStack(item.asItem())
}
