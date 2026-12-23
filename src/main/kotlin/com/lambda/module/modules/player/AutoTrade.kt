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

package com.lambda.module.modules.player

import com.lambda.config.automation.setDefaultAutomationConfig
import com.lambda.config.settings.collections.Trade
import com.lambda.config.settings.collections.tradeSetSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.context.AutomatedSafeContext
import com.lambda.context.SafeContext
import com.lambda.event.events.GuiEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.graphics.util.DynamicAABB.Companion.interpolatedBox
import com.lambda.interaction.manager.managers.inventory.InventoryManager
import com.lambda.interaction.manager.managers.inventory.inventoryRequest
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.interaction.manager.managers.rotating.rotationRequest
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.threading.withSafeAutomated
import com.lambda.util.Describable
import com.lambda.util.NamedEnum
import com.lambda.util.PacketUtils.sendPacket
import com.lambda.util.math.setAlpha
import com.lambda.util.player.RotationUtils.lookAtEntity
import com.lambda.util.world.entitySearch
import com.lambda.util.world.raycast.RayCastUtils.entityResult
import net.minecraft.client.gui.screen.ingame.MerchantScreen
import net.minecraft.client.gui.widget.ButtonWidget
import net.minecraft.component.ComponentChanges
import net.minecraft.component.DataComponentTypes
import net.minecraft.entity.passive.MerchantEntity
import net.minecraft.entity.passive.VillagerEntity
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.nbt.NbtOps
import net.minecraft.network.packet.c2s.play.SelectMerchantTradeC2SPacket
import net.minecraft.screen.MerchantScreenHandler
import net.minecraft.text.Text
import net.minecraft.util.Hand
import net.minecraft.util.hit.EntityHitResult
import net.minecraft.village.TradeOffer
import net.minecraft.village.TradedItem
import net.minecraft.village.VillagerProfession
import java.awt.Color
import kotlin.jvm.optionals.getOrNull
import kotlin.math.pow

@Suppress("unused")
object AutoTrade : Module(
	name = "AutoTrade",
	description = "Automatically trades with merchants",
	tag = ModuleTag.PLAYER
) {
	private var seen by property(emptyArray<Trade>(), equals = { other -> contentEquals(other) })
	private val mode by enumSetting("Trade Mode", Mode.Selective, "The type of trade selection used")
	private val whitelist by tradeSetSetting("Whitelist", emptySet(), { seen.asList() }, "Only these selected trades are made, each up to its max price if one is set. A trade is listed once a merchant has offered it", true, ::clearSeen) { mode == Mode.Whitelist }
	private val blacklist by tradeSetSetting("Blacklist", emptySet(), { seen.asList() }, "These selected trades are never made. A trade is listed once a merchant has offered it", false, ::clearSeen) { mode == Mode.Blacklist }
	private val tradeDelay by intSetting("Trade Delay", 1, 1..40, 1, "Ticks to wait between trades", " ticks")
	private val interactMerchants by boolSetting("Interact Merchants", true, "Open nearby merchants and wandering traders, and close them again once there is nothing left to trade")
	private val merchantInteractDelay by intSetting("Merchant Interact Delay", 10, 0..20, 1, "Ticks to wait between interacting with merchants", " ticks") { interactMerchants }
	private val revisitDelay by intSetting("Revisit Delay", 5, 0..500, 5, "Seconds before the same merchant is interacted again", "s") { interactMerchants }
	private val rotate by boolSetting("Rotate", false, "Look at the merchant before interacting with it") { interactMerchants }
	private val highlight by boolSetting("Highlight Out Of Stock", true, "Highlight merchants that ran out of the selected trades until they are interacted again") { interactMerchants }
	private val highlightColor by colorSetting("Highlight Color", Color(255, 80, 80), "The color of the out of stock highlight") { interactMerchants && highlight }

	private const val OUTPUT_SLOT = 2
	private const val INVENTORY_START = 3
	private const val HIGHLIGHT_FILL = 0.2

	private val picked = HashSet<Trade>()
	private val visited = HashMap<Int, Int>()
	private val outOfStock = HashSet<Int>()
	private var ticks = 0
	private var tradeWait = 0
	private var openWait = 0
	private var opened = false
	private var pickButton: ButtonWidget? = null
	private var selectedScreen: MerchantScreen? = null

	private var prevMerchant: MerchantEntity? = null
	private var validPrevRotation = false

	init {
		setDefaultAutomationConfig()

		listen<GuiEvent.ScreenInit>(alwaysListen = true) {
			val screen = it.screen
			if (screen is MerchantScreen) addPickButton(screen)
		}

		listen<GuiEvent.TradeSelect>(alwaysListen = true) {
			selectedScreen = it.screen
		}

		listen<TickEvent.Pre>(alwaysListen = true) {
			updatePickButton()
		}

		listen<TickEvent.Pre> {
			ticks++
			if (tradeWait > 0) tradeWait--
			if (openWait > 0) openWait--

			val merchantSh = player.currentScreenHandler as? MerchantScreenHandler
			if (merchantSh == null) {
				if (openWait > 0) return@listen
				opened = false
				if (interactMerchants && affordsAny()) withSafeAutomated { openNext() }
				return@listen
			}

			val offers = merchantSh.recipes
			offers.forEach { remember(it) }
			if (tradeWait > 0 || offers.isEmpty() || InventoryManager.awaitingClickAnswers) return@listen

			val index =
				offers.indexOfFirst {
					wanted(it) &&
							!it.isDisabled &&
							merchantSh.affords(it) &&
							merchantSh.fits(it)
				}
			if (index != -1) {
				trade(merchantSh, index)
				tradeWait = tradeDelay
			} else if (opened) {
				if (offers.any { wanted(it) && it.isDisabled }) prevMerchant?.let { outOfStock += it.id }
				player.closeHandledScreen()
				opened = false
				openWait = tradeDelay
			}
		}

		immediateRenderer("AutoTrade Immediate Renderer") {
			if (!highlight || !interactMerchants) return@immediateRenderer
			runSafe {
				world.entities.forEach {
					if (it.id !in outOfStock || ticks >= (visited[it.id] ?: 0)) return@forEach
					box(it.interpolatedBox) {
						colors(highlightColor.setAlpha(HIGHLIGHT_FILL), highlightColor)
					}
				}
			}
		}

		onDisable {
			picked.clear()
			visited.clear()
			outOfStock.clear()
			tradeWait = 0
			openWait = 0
			opened = false
			prevMerchant = null
			validPrevRotation = false
		}
	}

	private fun SafeContext.remember(offer: TradeOffer) {
		val trade = toTrade(offer)
		val price = offer.displayedFirstBuyItem.count
		val known = seen.firstOrNull { it == trade }
		val highest = maxOf(price, known?.highestPrice ?: price)
		val lowest = minOf(price, known?.lowestPrice ?: price)
		if (known != null && known.highestPrice == highest && known.lowestPrice == lowest) return
		trade.highestPrice = highest
		trade.lowestPrice = lowest
		seen =
			if (known == null) seen + trade
			else seen.map { if (it == trade) trade else it }.toTypedArray()
	}

	private fun addPickButton(screen: MerchantScreen) {
		val button =
			ButtonWidget.builder(Text.empty()) { togglePick(screen) }
				.dimensions(screen.x + 5, screen.y + 168, 88, 16)
				.build()
		button.visible = false
		pickButton = screen.addDrawableChild(button)
	}

	private fun SafeContext.updatePickButton() {
		val button = pickButton ?: return
		val screen = mc.currentScreen as? MerchantScreen ?: return
		button.visible = isEnabled && mode == Mode.Selective
		val offer =
			if (screen === selectedScreen) screen.screenHandler.recipes.getOrNull(screen.selectedIndex)
			else null
		button.active = offer != null
		button.message =
			Text.literal(
				if (offer != null && toTrade(offer) in picked) "Stop Trading"
				else "Auto Trade"
			)
	}

	private fun togglePick(screen: MerchantScreen) {
		val offer = screen.screenHandler.recipes.getOrNull(screen.selectedIndex) ?: return
		runSafe {
			val trade = toTrade(offer)
			if (picked.remove(trade)) return@runSafe
			remember(offer)
			trade.maxPrice = offer.displayedFirstBuyItem.count
			picked.add(trade)
		}
	}

	private fun clearSeen() {
		seen = seen.filter { it in whitelist || it in blacklist || it in picked }.toTypedArray()
	}

	private fun SafeContext.wanted(offer: TradeOffer): Boolean {
		val trade = toTrade(offer)
		if (mode == Mode.Blacklist) return trade !in blacklist
		val source =
			if (mode == Mode.Selective) picked
			else whitelist
		val selected = source.firstOrNull { it == trade } ?: return false
		return offer.displayedFirstBuyItem.count <= (selected.maxPrice ?: Int.MAX_VALUE)
	}

	private fun SafeContext.affordsAny(): Boolean {
		val candidates =
			when (mode) {
				Mode.Whitelist -> seen.filter { it in whitelist }
				Mode.Blacklist -> seen.filter { it !in blacklist }
				Mode.Selective -> seen.filter { it in picked }
			}
		if (candidates.isEmpty()) return mode != Mode.Selective
		return candidates.any {
					holds(it.buy) >= (it.lowestPrice ?: 1) &&
							(it.secondBuy == null || holds(it.secondBuy) > 0)
				}
	}

	private fun SafeContext.holds(item: Item) =
		player.inventory.mainStacks.sumOf { if (it.isOf(item)) it.count else 0 }

	private fun trade(handler: MerchantScreenHandler, index: Int) {
		inventoryRequest {
			action {
				handler.setRecipeIndex(index)
				handler.switchTo(index)
				connection.sendPacket { SelectMerchantTradeC2SPacket(index) }
			}
			quickMove(OUTPUT_SLOT)
		}.submit()
	}

	private fun AutomatedSafeContext.openNext() {
		val reach = buildConfig.entityReach
		val merchant =
			entitySearch<MerchantEntity>(reach + 2.0) {
				it.trades() &&
						ticks >= (visited[it.id] ?: 0) &&
						it.boundingBox.squaredMagnitude(player.eyePos) <= reach.pow(2)
			}.minByOrNull { it.boundingBox.squaredMagnitude(player.eyePos) } ?: return

		if (merchant !== prevMerchant) validPrevRotation = false
		prevMerchant = merchant

		if (!rotate) {
			interact(merchant, EntityHitResult(merchant))
			return
		}

		val validPrevRotation = validPrevRotation
		this@AutoTrade.validPrevRotation = false
		val checkedHit = lookAtEntity(merchant) ?: return
		val hit = checkedHit.hit.entityResult ?: return
		val rotationRequest = rotationRequest { rotation(checkedHit.rotation) }.submit()
		this@AutoTrade.validPrevRotation = rotationRequest.done
		if (rotationRequest.done && validPrevRotation) interact(merchant, hit)
	}

	private fun SafeContext.interact(merchant: MerchantEntity, hit: EntityHitResult) {
		RotationManager.withoutVanillaOverrides {
			interaction.interactEntityAtLocation(player, merchant, hit, Hand.MAIN_HAND)
			interaction.interactEntity(player, merchant, Hand.MAIN_HAND)
		}
		player.swingHand(Hand.MAIN_HAND)
		visited[merchant.id] = ticks + (revisitDelay * 20)
		outOfStock -= merchant.id
		openWait = merchantInteractDelay
		opened = true
	}

	private fun MerchantEntity.trades(): Boolean {
		if (!isAlive || isBaby) return false
		if (this !is VillagerEntity) return true
		val profession = villagerData.profession()
		return !profession.matchesKey(VillagerProfession.NONE) && !profession.matchesKey(VillagerProfession.NITWIT)
	}

	private fun SafeContext.toTrade(offer: TradeOffer): Trade {
		val changes =
			offer.sellItem.componentChanges.withRemovedIf {
				it == DataComponentTypes.MAP_ID || it == DataComponentTypes.MAP_DECORATIONS
			}
		val components =
			ComponentChanges.CODEC
				.encodeStart(world.registryManager.getOps(NbtOps.INSTANCE), changes)
				.getOrThrow()
				.toString()
		return Trade(
			offer.firstBuyItem.item().value(),
			offer.secondBuyItem.getOrNull()?.item()?.value(),
			offer.sellItem.item,
			components
		).also { it.name = describe(offer.sellItem) }
	}

	private fun describe(stack: ItemStack): String {
		val enchantments =
			listOf(DataComponentTypes.ENCHANTMENTS, DataComponentTypes.STORED_ENCHANTMENTS)
				.flatMap { stack.get(it)?.enchantmentEntries.orEmpty() }
				.joinToString { "${it.key.idAsString.substringAfter(':').replace('_', ' ')} ${it.intValue}" }
		return if (enchantments.isEmpty()) stack.name.string
		else "${stack.name.string} ($enchantments)"
	}

	private fun MerchantScreenHandler.affords(offer: TradeOffer) =
		holds(offer.firstBuyItem, offer.displayedFirstBuyItem.count) &&
				offer.secondBuyItem.getOrNull()?.let { holds(it, it.count()) } != false

	private fun MerchantScreenHandler.holds(item: TradedItem, count: Int) =
		slots
			.filter { it.id != OUTPUT_SLOT }
			.sumOf { if (item.matches(it.stack)) it.stack.count else 0 } >= count

	private fun MerchantScreenHandler.fits(offer: TradeOffer): Boolean {
		val stacks = slots.drop(INVENTORY_START).map { it.stack.copy() }.toMutableList()
		if (!slots.take(OUTPUT_SLOT).all { stacks.insert(it.stack.copy()) }) return false
		val result = offer.sellItem
		val payments =
			listOfNotNull(
				stacks.payment(offer.firstBuyItem, offer.displayedFirstBuyItem.count),
				offer.secondBuyItem.getOrNull()?.let { stacks.payment(it, it.count()) }
			)
		val trades = minOf(offer.maxUses - offer.uses, payments.minOf { it.taken / it.price })
		val leftovers = payments.count { it.taken > trades * it.price }
		val freed = (payments.sumOf { it.freed } - leftovers).coerceAtLeast(0)
		val room =
			stacks.sumOf {
				when {
					it.isEmpty -> result.maxCount
					ItemStack.areItemsAndComponentsEqual(it, result) -> result.maxCount - it.count
					else -> 0
				}
			}
		return trades * result.count <= room + (freed * result.maxCount)
	}

	private fun MutableList<ItemStack>.insert(stack: ItemStack): Boolean {
		indices.reversed().forEach {
			val target = this[it]
			if (!ItemStack.areItemsAndComponentsEqual(target, stack)) return@forEach
			val moved = minOf(stack.count, target.maxCount - target.count)
			target.increment(moved)
			stack.decrement(moved)
		}
		if (stack.isEmpty) return true
		val empty = indexOfLast { it.isEmpty }
		if (empty == -1) return false
		this[empty] = stack
		return true
	}

	private fun List<ItemStack>.payment(item: TradedItem, price: Int): Payment {
		val limit = item.itemStack().maxCount
		var left = limit
		var freed = 0
		filter { item.matches(it) }.forEach {
			if (left >= it.count) freed++
			left -= minOf(left, it.count)
		}
		return Payment(limit - left, freed, price)
	}

	private class Payment(val taken: Int, val freed: Int, val price: Int)

	private enum class Mode(
		override val displayName: String,
		override val description: String
	) : NamedEnum, Describable {
		Whitelist("Whitelist", "Only make trades in the whitelist"),
		Blacklist("Blacklist", "Only make trades not in the blacklist"),
		Selective("Selective", "Only make trades picked with the button in the merchant screen, at that price or lower, until the module is disabled")
	}
}
