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

import androidx.compose.runtime.Composable
import com.lambda.Lambda.mc
import com.lambda.Lambda.typeFactory
import com.lambda.config.Config
import com.lambda.config.entries.ConfigEntryDsl
import com.lambda.config.entries.SettingEntryLayer
import com.lambda.config.serializers.ItemSerializer
import com.lambda.gui.settings.TradeOption
import net.minecraft.component.ComponentChanges
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.StringNbtReader

private const val NO_COMPONENTS = "{}"

@ConfigEntryDsl
fun Config.tradeSetSetting(
	name: String,
	defaultValue: Set<Trade>,
	options: () -> Collection<Trade>,
	description: String = "",
	priced: Boolean = false,
	onClear: () -> Unit = {},
	visibility: () -> Boolean = { true }
) = setting(name) { layer -> TradeCollectionSetting(name, description, this, layer, visibility, options, defaultValue.toMutableSet(), priced, onClear) }

class TradeCollectionSetting(
	name: String,
	description: String,
	config: Config,
	layer: SettingEntryLayer<CollectionSetting<Trade, MutableSet<Trade>>, MutableSet<Trade>>,
	visibility: () -> Boolean,
	options: () -> Collection<Trade>,
	defaultValue: MutableSet<Trade>,
	private val priced: Boolean,
	val clear: () -> Unit
) : CollectionSetting<Trade, MutableSet<Trade>>(
	name,
	description,
	config,
	layer,
	visibility,
	defaultValue,
	options,
	typeFactory.constructCollectionType(Collection::class.java, Trade::class.java),
	serialize = true,
	wrap = { SettingSet(it) }
) {
	override val option: @Composable (Trade) -> Unit = { trade -> TradeOption(trade, result(trade), takeIf { priced && trade in value }) }

	override fun label(item: Trade): String {
		val cost = listOfNotNull(item.buy, item.secondBuy).joinToString(" + ") { ItemSerializer.stringify(it) }
		return "$cost -> ${result(item)}"
	}

	override fun icon(item: Trade) = item.stack()

	fun maxPrice(trade: Trade) = value.firstOrNull { it == trade }?.maxPrice

	fun highestPrice(trade: Trade) = options().firstOrNull { it == trade }?.highestPrice

	fun price(trade: Trade, maxPrice: Int?) =
		replace(trade, trade.copy().also {
			it.name = trade.name
			it.maxPrice = maxPrice
		})

	private fun result(item: Trade) = item.name.ifEmpty { ItemSerializer.stringify(item.sell) }
}

data class Trade(
	val buy: Item,
	val secondBuy: Item?,
	val sell: Item,
	val components: String = NO_COMPONENTS
) {
	var name = ""
	var maxPrice: Int? = null
	var highestPrice: Int? = null
	var lowestPrice: Int? = null

	fun stack(): ItemStack {
		val stack = ItemStack(sell)
		val registries = mc.world?.registryManager ?: return stack
		if (components == NO_COMPONENTS) return stack
		ComponentChanges.CODEC
			.parse(registries.getOps(NbtOps.INSTANCE), StringNbtReader.readCompound(components))
			.result()
			.ifPresent(stack::applyChanges)
		return stack
	}
}
