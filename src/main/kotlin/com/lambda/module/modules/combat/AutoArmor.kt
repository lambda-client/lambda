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

package com.lambda.module.modules.combat

import com.lambda.config.automation.setDefaultAutomationConfig
import com.lambda.config.hideAllExcept
import com.lambda.config.hideBlockExcept
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.containers.ArmorContainer
import com.lambda.interaction.container.selection.ContainerSelection
import com.lambda.interaction.container.selection.StackAndSlot
import com.lambda.interaction.container.selection.StackSelection
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlots
import com.lambda.interaction.manager.managers.inventory.inventoryRequest
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.module.modules.movement.elytrafly.ElytraFly
import com.lambda.util.EnchantmentUtils.getEnchantment
import com.lambda.util.item.ItemUtils.armorSlot
import net.minecraft.component.DataComponentTypes
import net.minecraft.enchantment.Enchantment
import net.minecraft.enchantment.Enchantments
import net.minecraft.entity.attribute.EntityAttributes
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.registry.RegistryKey
import net.minecraft.registry.tag.ItemTags
import net.minecraft.screen.slot.ArmorSlot
import net.minecraft.screen.slot.Slot

@Suppress("unused")
object AutoArmor : Module(
	name = "AutoArmor",
	description = "Automatically equips armor",
	tag = ModuleTag.COMBAT
) {
	var elytraPriority by boolSetting("Elytra Priority", true, "Prioritizes elytra's over other armor pieces in the chest slot")
	private val toggleElytraPriority by bindSetting("Toggle Elytra Priority", Bind.EMPTY)
		.onPress { elytraPriority = !elytraPriority }
	private val minDurabilityPercentage by intSetting("Min Durability", 5, 0..100, 1, "Minimum durability percentage before being swapped for a new piece", "%")
	private val headProtection by enumSetting("Preferred Head Protection", Protection.Protection)
	private val chestProtection by enumSetting("Preferred Chest Protection", Protection.Protection)
	private val legProtection by enumSetting("Preferred Leg Protection", Protection.BlastProtection)
	private val feetProtection by enumSetting("Preferred Feet Protection", Protection.Protection)
	private val ignoreBinding by boolSetting("Ignore Binding", true, "Ignores curse of binding armor pieces")

	private var tickedThisTick = false

	var overriddenElytraPriority: Boolean? = null
	private val fakeFlyActive get() = ElytraFly.isEnabled && ElytraFly.fakeFly

	val SORTER =
		compareByDescending<StackAndSlot<*>> {
			if (it.stack.isDamageable && 1 - (it.stack.damage.toFloat() / it.stack.maxDamage) < minDurabilityPercentage.toFloat() / 100)
				-Double.MAX_VALUE
			else 0.0
		}.thenByDescending {
			if (!fakeFlyActive && (overriddenElytraPriority ?: elytraPriority)) {
				if (it.stack.item == Items.ELYTRA) 1.0
				else 0.0
			} else 0.0
		}.thenByDescending {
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
			val stack = it.stack
			when {
				stack.isIn(ItemTags.FOOT_ARMOR) -> stack.getEnchantment(feetProtection.enchant)
				stack.isIn(ItemTags.LEG_ARMOR) -> stack.getEnchantment(legProtection.enchant)
				stack.isIn(ItemTags.CHEST_ARMOR) -> stack.getEnchantment(chestProtection.enchant)
				else -> stack.getEnchantment(headProtection.enchant)
			}
		}.thenByDescending { stackAndSlot ->
			Protection.entries.fold(0) { acc, protection ->
				acc + stackAndSlot.stack.getEnchantment(protection.enchant)
			}
		}.thenByDescending { stackAndSlot ->
			stackAndSlot.stack.getEnchantment(Enchantments.UNBREAKING) +
					stackAndSlot.stack.getEnchantment(Enchantments.MENDING)
		}.thenByDescending { stackAndSlot ->
			stackAndSlot.slot is ArmorSlot || stackAndSlot.slot?.index in 0..8
		}

	init {
		setDefaultAutomationConfig()
			.withEdits {
				hideAllExcept(::buildConfig, ::inventoryConfig)
				hideBlockExcept(::buildConfig, buildConfig::inventoryLimit)
			}

		listen<TickEvent.Pre> {
			if (!tickedThisTick) tick()
		}

		listen<TickEvent.Post>({ Int.MIN_VALUE }) {
			tickedThisTick = false
		}
	}

	fun SafeContext.tick() {
		tickedThisTick = true
		val armorSlots = findSlots(containerSelection = ArmorContainer.select())
			?.toList()
			?: return

		val swappable =
			findSlots(
				stackSelection(StackSelection.UNBOUNDED) {
					predicate { stack, _ ->
						stack.isEquipable(armorSlots) && !(fakeFlyActive && stack.item == Items.ELYTRA)
					}
					if (ignoreBinding) withoutEnchantment(Enchantments.BINDING_CURSE)
					sortedWith(SORTER)
				},
				ContainerSelection.HOTBAR_AND_INVENTORY
			)?.distinctBy { it.stack.armorSlot }
				?: return

		val swaps = mutableListOf<Pair<Slot, Slot>>()
		armorSlots
			.map { StackAndSlot(it.stack, it) }
			.forEach { equipped ->
				val new =
					swappable.find { new ->
						equipped.slot.canInsert(new.stack) &&
								SORTER.compare(equipped, StackAndSlot(new.stack, new)) > 0
					} ?: return@forEach

				swaps.add(Pair(new, equipped.slot))
			}

		if (swaps.isEmpty()) return
		inventoryRequest {
			swaps.forEach {
				moveSlot(it.first.id, it.second.id)
				if (!it.second.stack.isEmpty) pickup(it.first.id)
			}
		}.submit()
	}

	context(_: SafeContext)
	private fun ItemStack.isEquipable(armorSlots: List<Slot>) = armorSlots.any { it.canInsert(this) }

	private enum class Protection(val enchant: RegistryKey<Enchantment>) {
		Protection(Enchantments.PROTECTION),
		BlastProtection(Enchantments.BLAST_PROTECTION),
		ProjectileProtection(Enchantments.PROJECTILE_PROTECTION),
		FireProtection(Enchantments.FIRE_PROTECTION);
	}
}