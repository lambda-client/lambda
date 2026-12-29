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

package com.lambda.interaction.handler.handlers

import com.lambda.context.SafeContext
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.selection.ContainerSelection
import com.lambda.interaction.container.selection.StackAndSlot
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.stacksAvailable
import com.lambda.module.modules.combat.AutoArmor
import com.lambda.module.modules.movement.elytrafly.ElytraFly
import com.lambda.module.modules.movement.elytrafly.ElytraFly.mode
import com.lambda.module.modules.player.AutoElytraSwap
import com.lambda.module.modules.player.AutoElytraSwap.elytraFlyOnly
import com.lambda.module.modules.player.AutoElytraSwap.glideDelay
import com.lambda.util.EnchantmentUtils.getEnchantment
import com.lambda.util.player.PlayerUtils.canGlideWithChestPiece
import com.lambda.util.player.PlayerUtils.canStartGliding
import com.lambda.util.player.PlayerUtils.canTakeoff
import net.minecraft.component.DataComponentTypes
import net.minecraft.enchantment.Enchantments
import net.minecraft.entity.attribute.EntityAttributes
import net.minecraft.item.Items
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket
import net.minecraft.registry.tag.ItemTags
import net.minecraft.util.PlayerInput

object GlideHandler {
	val ELYTRA_SELECTION =
		stackSelection {
			isItem(Items.ELYTRA)
			predicate { stack, _ -> stack.damage < stack.maxDamage }
			sortedWith {
				compareByDescending<StackAndSlot<*>> {
					it.stack.getEnchantment(Enchantments.UNBREAKING)
				}.thenByDescending {
					it.stack.getEnchantment(Enchantments.MENDING)
				}.thenBy { it.slot?.index }
			}
		}
	val CHESTPLATE_SELECTION =
		stackSelection {
			withTag(ItemTags.CHEST_ARMOR)
			notItem(Items.ELYTRA)
			predicate { stack, _ -> stack.damage < stack.maxDamage }
			sortedWith {
				compareByDescending<StackAndSlot<*>> {
					it.stack.getOrDefault(DataComponentTypes.ATTRIBUTE_MODIFIERS, null)
						?.modifiers
						?.find { modifier -> modifier.attribute == EntityAttributes.ARMOR }
						?.modifier?.value
						?: 0.0
				}.thenByDescending {
					it.stack.getOrDefault(DataComponentTypes.ATTRIBUTE_MODIFIERS, null)
						?.modifiers
						?.find { modifier -> modifier.attribute == EntityAttributes.ARMOR_TOUGHNESS }
						?.modifier?.value
						?: 0.0
				}.thenByDescending {
					it.stack.getEnchantment(Enchantments.UNBREAKING)
				}.thenByDescending {
					it.stack.getEnchantment(Enchantments.MENDING)
				}.thenBy { it.slot?.index }
			}
		}

	@JvmStatic val overridingGlide
		get() = (AutoElytraSwap.isEnabled && !elytraFlyOnly) || ElytraFly.isEnabled
	private val autoSwapChecking
		get() = AutoElytraSwap.isEnabled && (!elytraFlyOnly || ElytraFly.isEnabled)

	var swapped = false
	var manuallySwapped = false
	private val pendingGlides = mutableListOf<PendingGlideAction>()

	init {
		listen<TickEvent.Pre>({ -1000 }) {
			if (pendingGlides.isEmpty()) {
				if (swapped && !player.isGliding) AutoElytraSwap.restore()
				return@listen
			}
			tickPendingGlides()
		}

		listen<TickEvent.Player.Pre> {
			if (!overridingGlide) return@listen
			if (player.isGliding || pendingGlides.isNotEmpty()) return@listen

			val preJump = player.input?.playerInput?.jump ?: false
			val postJump = mc.options.jumpKey.isPressed

			if (postJump && !preJump && player.canStartGliding) onGlide()
		}
	}

	context(safeContext: SafeContext)
	fun onGlide() {
		if (pendingGlides.isNotEmpty()) return
		if (!safeContext.prepForGlide()) return
		val delay = if (swapped) glideDelay else 0
		if (ElytraFly.isEnabled) {
			val elytraFly = mode.elytraFly
			registerOnGlide(delay) {
				with(elytraFly) { startGlide() }
				true
			}
		} else {
			registerOnGlide(delay) {
				if (!player.canStartGliding) return@registerOnGlide false
				player.startGliding()
				sendGlideStart()
				true
			}
		}

		safeContext.tickPendingGlides()
	}

	context(safeContext: SafeContext)
	fun takeoff(): Boolean {
		val player = safeContext.player
		if (!player.canTakeoff || !player.canStartGliding) return false
		onGlide()
		return true
	}

	private fun SafeContext.sendGlideStart() {
		if (player.lastPlayerInput.jump) sendJumpKey(false)
		connection.sendPacket(ClientCommandC2SPacket(player, ClientCommandC2SPacket.Mode.START_FALL_FLYING))
		sendJumpKey(true)
	}

	private fun SafeContext.sendJumpKey(down: Boolean) {
		val last = player.lastPlayerInput
		val input = PlayerInput(last.forward, last.backward, last.left, last.right, down, last.sneak, last.sprint)
		connection.sendPacket(PlayerInputC2SPacket(input))
		player.lastPlayerInput = input
	}

	private fun SafeContext.tickPendingGlides() {
		val iterator = pendingGlides.iterator()
		while (iterator.hasNext()) {
			val next = iterator.next()
			if (next.delay <= 0) {
				if (!next.block(this)) {
					pendingGlides.clear()
					break
				} else iterator.remove()
			} else {
				next.delay--
				break
			}
		}
	}

	private fun SafeContext.prepForGlide(): Boolean {
		val elytra = ElytraFly.isDisabled || !ElytraFly.fakeFly
		val readyToGlide = player.canGlideWithChestPiece() == elytra
		if (!autoSwapChecking || readyToGlide) return readyToGlide

		swapped = true

		AutoArmor.overriddenElytraPriority = elytra
		if (AutoArmor.isEnabled)  {
			with(AutoArmor) { tick() }
			return elytra == player.canGlideWithChestPiece()
		}

		manuallySwapped = AutoElytraSwap.manualSwap(elytra)
		return manuallySwapped
	}

	@JvmStatic
	fun registerOnGlide(delay: Int = 0, block: SafeContext.() -> Boolean) {
		pendingGlides.add(PendingGlideAction(delay, block))
	}

	@JvmStatic
	context(safeContext: SafeContext)
	fun canGlide(): Boolean =
		with(safeContext) {
			val fakeFly = ElytraFly.isEnabled && ElytraFly.fakeFly
			val canGlideAlready = player.canGlideWithChestPiece() != fakeFly
			if (!autoSwapChecking || canGlideAlready) return canGlideAlready
			val selection = if (fakeFly) CHESTPLATE_SELECTION else ELYTRA_SELECTION
			return with(ElytraFly) {
				stacksAvailable(selection, ContainerSelection.HOTBAR_AND_INVENTORY)
			}
		}

	private class PendingGlideAction(
		var delay: Int,
		val block: SafeContext.() -> Boolean
	)
}