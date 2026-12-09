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
import com.lambda.config.blocks.HotbarConfig
import com.lambda.config.editSetting
import com.lambda.config.hideAllExcept
import com.lambda.config.settings.collections.blockCollectionSetting
import com.lambda.config.settings.collections.itemCollectionSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.PlayerEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.events.TickEvent.Companion.ALL_STAGES
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.containers.HotbarContainer
import com.lambda.interaction.container.containers.InventoryContainer
import com.lambda.interaction.container.selection.StackAndSlot
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.manager.managers.hotbar.HotbarManager
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.threading.withSafeAutomated
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.BlockUtils.calcItemBlockBreakingDelta
import com.lambda.util.Describable
import com.lambda.util.EnchantmentUtils.getEnchantment
import com.lambda.util.NamedEnum
import com.lambda.util.player.PlayerUtils.gamemode
import com.lambda.util.player.SlotUtils.hotbarAndInventorySlots
import com.lambda.util.player.SlotUtils.hotbarSlots
import net.minecraft.block.pattern.CachedBlockPosition
import net.minecraft.enchantment.Enchantments
import net.minecraft.item.ItemStack
import net.minecraft.screen.slot.Slot
import net.minecraft.util.math.BlockPos

@Suppress("unused")
object AutoTool : Module(
	name = "AutoTool",
	description = "Automatically selects the best tool from your hotbar or inventory when mining blocks",
	tag = ModuleTag.PLAYER
) {
	private val searchInventory by boolSetting("Search Inventory", true, "Also search the main inventory for a better tool and swap it into the hotbar")
	private val preferHotbar by boolSetting("Prefer Hotbar", true, "Prefer tools already in your hotbar when breaking speed is equal") { searchInventory }
	private val swapBack by boolSetting("Swap Back", true, "Restore your previous hotbar slot and swapped inventory item after finishing mining")
	private val ignoreCreative by boolSetting("Ignore Creative", true, "Do not swap tools while in creative mode")
	private val ignoreWhenHolding by itemCollectionSetting("Ignore When Holding", emptySet(), description = "Do not swap tools while holding any of these items")

	private val efficientOnly by boolSetting("Efficient Tools Only", false, "Only swap to tools that mine the block faster than bare hands")
	private val suitableToolsOnly by boolSetting("Suitable Tools Only", false, "Only swap to tools that can drop the block")
	private val silkTouch by enumSetting("Silk Touch", EnchantPreference.Any, "How to handle tools with Silk Touch")
	private val silkTouchBlocks by blockCollectionSetting("Silk Touch Blocks", emptySet(), description = "Specific blocks that always prefer Silk Touch tools")
	private val fortune by enumSetting("Fortune", EnchantPreference.Any, "How to handle tools with Fortune")
	private val fortuneBlocks by blockCollectionSetting("Fortune Blocks", emptySet(), description = "Specific blocks that always prefer Fortune tools")
	private val minDurability by intSetting("Min Durability", 0, 0..100, 1, "Ignore tools with durability below this percentage (0 to disable)", "%")

	private var isMining = false
	private var idleTicks = 0
	private var previousHotbarSlot: Int? = null
	private var swappedHotbarSlot: Slot? = null
	private var swappedInventorySlot: Slot? = null

	init {
		setDefaultAutomationConfig()
			.withEdits {
				hideAllExcept(::hotbarConfig, ::inventoryConfig)
				hotbarConfig.apply {
					::swapMode.editSetting { defaultValue(HotbarConfig.SwapMode.Permanent) }
					::keepTicks.editSetting { defaultValue(2) }
					::tickStageMask.editSetting { defaultValue(ALL_STAGES.toMutableSet()) }
				}
			}

		listen<PlayerEvent.Attack.Block> { event ->
			if (PacketMine.isEnabled || FastBreak.isEnabled) return@listen
			handleBlockBreak(event.pos)
		}

		listen<PlayerEvent.Breaking.Update> { event ->
			if (PacketMine.isEnabled || FastBreak.isEnabled) return@listen
			handleBlockBreak(event.pos)
		}

		listen<PlayerEvent.Breaking.Cancel> {
			if (isMining && swapBack) restore()
			else clearState()
		}

		listen<TickEvent.Post> {
			if (!isMining) return@listen
			if (!mc.options.attackKey.isPressed || idleTicks > 1) {
				if (swapBack) restore()
				else clearState()
			} else {
				idleTicks++
			}
		}

		onDisable {
			runSafe {
				if (isMining && swapBack) restore()
				else clearState()
			} ?: clearState()
		}
	}

	private fun SafeContext.handleBlockBreak(pos: BlockPos) {
		if (ignoreCreative && gamemode.isCreative) return
		if (player.mainHandStack.item in ignoreWhenHolding) return

		val state = blockState(pos)
		if (state.isAir || state.getHardness(world, pos) < 0f) return

		val currentHotbarIndex = HotbarManager.activeSlot.takeIf { it in 0..8 } ?: player.inventory.selectedSlot
		val canSearchInventory = searchInventory && player.currentScreenHandler === player.playerScreenHandler
		val candidateSlots = if (canSearchInventory) player.hotbarAndInventorySlots else player.hotbarSlots
		if (candidateSlots.isEmpty()) return

		val block = state.block
		val blockWantsSilkTouch = block in silkTouchBlocks
		val blockWantsFortune = !blockWantsSilkTouch && block in fortuneBlocks
		val effectiveSilkTouch = when {
			blockWantsSilkTouch -> if (silkTouch == EnchantPreference.Force) EnchantPreference.Force else EnchantPreference.Prefer
			blockWantsFortune -> EnchantPreference.Any
			else -> silkTouch
		}
		val effectiveFortune = when {
			blockWantsFortune -> if (fortune == EnchantPreference.Force) EnchantPreference.Force else EnchantPreference.Prefer
			blockWantsSilkTouch -> EnchantPreference.Any
			else -> fortune
		}

		val selection = stackSelection(1) {
			countEmptyAsOne()
			alwaysWholeStacks()
			canMine(state, pos)
			if (efficientOnly) isEfficientForBreaking(state)
			if (suitableToolsOnly) isSuitableForBreaking(state)
			when (effectiveSilkTouch) {
				EnchantPreference.Force -> withEnchantment(Enchantments.SILK_TOUCH)
				EnchantPreference.Avoid -> withoutEnchantment(Enchantments.SILK_TOUCH)
				else -> {}
			}
			when (effectiveFortune) {
				EnchantPreference.Force -> withEnchantment(Enchantments.FORTUNE)
				EnchantPreference.Avoid -> withoutEnchantment(Enchantments.FORTUNE)
				else -> {}
			}
			if (minDurability > 0) {
				predicate { stack, _ -> !stack.isBelowMinDurability() }
			}
			sortedWith {
				compareByDescending<StackAndSlot<*>> {
					it.stack.canBreak(CachedBlockPosition(world, pos, false))
				}.thenByDescending {
					if (blockWantsSilkTouch) it.stack.getEnchantment(Enchantments.SILK_TOUCH) > 0 else false
				}.thenByDescending {
					if (blockWantsFortune) it.stack.getEnchantment(Enchantments.FORTUNE) else 0
				}.thenByDescending {
					state.calcItemBlockBreakingDelta(pos, it.stack)
				}.thenByDescending {
					if (effectiveSilkTouch == EnchantPreference.Prefer) it.stack.getEnchantment(Enchantments.SILK_TOUCH) > 0 else false
				}.thenByDescending {
					if (effectiveFortune == EnchantPreference.Prefer) it.stack.getEnchantment(Enchantments.FORTUNE) else 0
				}.thenByDescending {
					val slot = it.slot
					if (preferHotbar && slot != null) slot.index in 0..8 else false
				}.thenByDescending {
					val slot = it.slot
					slot != null && slot.index == currentHotbarIndex
				}
			}
		}

		val bestSlot = selection.bestMatch(candidateSlots) ?: return
		isMining = true
		idleTicks = 0

		val hotbarIndex = if (bestSlot.index in 0..8) {
			bestSlot.index
		} else {
			if (!canSearchInventory) return
			withSafeAutomated {
				if (bestSlot == swappedInventorySlot && swappedHotbarSlot != null) {
					val restoredSlot = swappedHotbarSlot
					restoreInventorySwap()
					val restoredIndex = restoredSlot?.let { player.hotbarSlots.indexOf(it) } ?: -1
					return@withSafeAutomated restoredIndex.takeIf { it in 0..8 }
				}
				restoreInventorySwap()
				val targetHotbarSlot = HotbarContainer.findReplaceSlot(bestSlot.stack)
					?: player.hotbarSlots.getOrNull(currentHotbarIndex)
					?: return@withSafeAutomated null
				val targetIndex = player.hotbarSlots.indexOf(targetHotbarSlot)
				if (targetIndex !in 0..8) return@withSafeAutomated null
				if (!HotbarContainer.swap(targetHotbarSlot, bestSlot, InventoryContainer)) return@withSafeAutomated null
				swappedHotbarSlot = targetHotbarSlot
				swappedInventorySlot = bestSlot
				targetIndex
			} ?: return
		}

		if (previousHotbarSlot == null && hotbarIndex != currentHotbarIndex) {
			previousHotbarSlot = player.inventory.selectedSlot
		}

		if (hotbarIndex != currentHotbarIndex || hotbarConfig.swapMode == HotbarConfig.SwapMode.Temporary) {
			withSafeAutomated {
				hotbarRequest(hotbarIndex, nowOrNothing = false).submit()
			}
		}
	}

	private fun SafeContext.restore() {
		withSafeAutomated {
			restoreInventorySwap()
			val prevSlot = previousHotbarSlot
			if (prevSlot != null && prevSlot in 0..8 && hotbarConfig.swapMode == HotbarConfig.SwapMode.Permanent) {
				hotbarRequest(prevSlot, nowOrNothing = false).submit()
			}
		}
		clearState()
	}

	private fun SafeContext.restoreInventorySwap() {
		val hotbarSlot = swappedHotbarSlot
		val invSlot = swappedInventorySlot
		swappedHotbarSlot = null
		swappedInventorySlot = null
		if (hotbarSlot != null && invSlot != null && player.currentScreenHandler === player.playerScreenHandler) {
			withSafeAutomated {
				HotbarContainer.swap(hotbarSlot, invSlot, InventoryContainer)
			}
		}
	}

	private fun clearState() {
		isMining = false
		idleTicks = 0
		previousHotbarSlot = null
		swappedHotbarSlot = null
		swappedInventorySlot = null
	}

	private fun ItemStack.isBelowMinDurability(): Boolean =
		isDamageable && maxDamage > 0 && (1f - (damage.toFloat() / maxDamage.toFloat())) * 100f < minDurability

	private enum class EnchantPreference(
		override val displayName: String,
		override val description: String
	) : NamedEnum, Describable {
		Any("Any", "No preference"),
		Prefer("Prefer", "Prefer tools with this enchantment when breaking speed is equal"),
		Force("Force", "Only use tools with this enchantment"),
		Avoid("Avoid", "Never use tools with this enchantment")
	}
}
