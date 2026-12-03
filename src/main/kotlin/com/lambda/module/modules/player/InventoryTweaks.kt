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
import com.lambda.config.hideAllExcept
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.withEdits
import com.lambda.event.events.InventoryEvent
import com.lambda.event.events.PlayerEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.ContainerType
import com.lambda.interaction.container.NestedContainer
import com.lambda.interaction.container.OpenedContainerContext
import com.lambda.interaction.container.containers.external.EnderChestContainer
import com.lambda.interaction.container.identity
import com.lambda.interaction.container.selection.containerSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.findContainer
import com.lambda.interaction.handler.handlers.ContainerSearchScope
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.task.Task
import com.lambda.task.start
import com.lambda.task.tasks.wrappers.then
import com.lambda.util.CommunicationUtils.warn
import com.lambda.util.item.ItemUtils.SHULKER_BOXES
import net.minecraft.item.Items
import net.minecraft.screen.ScreenHandler
import net.minecraft.screen.slot.SlotActionType
import java.util.*

@Suppress("unused")
object InventoryTweaks : Module(
    name = "InventoryTweaks",
    tag = ModuleTag.PLAYER,
) {
    private val instantShulker by boolSetting("Instant Shulker", true, description = "Right-click shulker boxes in your inventory to instantly place them and open them.")
    private val instantEChest by boolSetting("Instant Ender-Chest", true, description = "Right-click ender chests in your inventory to instantly place them and open them.")

    private val openContexts = LinkedList<OpenedContainerContext>()
    var lastOpenScreen: ScreenHandler? = null
    private var isClosing = false
    private var task: Task<*>? = null

    init {
        setDefaultAutomationConfig()
            .withEdits {
                hideAllExcept(::breakConfig, ::interactConfig, ::inventoryConfig, ::hotbarConfig)
            }

        listen<PlayerEvent.SlotClick> { event ->
            if (event.action != SlotActionType.PICKUP || event.button != 1) return@listen
            val slot = event.screenHandler.slots.getOrNull(event.slot) ?: return@listen
            val stack = slot.stack

            when (stack.item) {
                in SHULKER_BOXES -> if (!instantShulker) return@listen
                Items.ENDER_CHEST -> if (!instantEChest) return@listen
                else -> return@listen
            }

            val targetContainer =
                if (stack.item == Items.ENDER_CHEST) EnderChestContainer
                else findContainer(
                    containerSelection(ContainerSearchScope.Accessed) {
                        ofAnyType(ContainerType.ShulkerBox)
                        predicate { container ->
                            container is NestedContainer && container.slotIdentity == slot.identity()
                        }
                    }
                ) ?: return@listen

            event.cancel()

            task?.cancel()
            task = targetContainer
                .access()
                ?.onSuccess { ctx ->
                    openContexts.push(ctx)
                    lastOpenScreen = player.currentScreenHandler
                }
                ?.onFailure { e -> warn("Failed to open ${stack.name.string}: ${e.message}") }
                ?.onCompletion { task = null }
                ?.start()
        }

        listen<InventoryEvent.Close> { event ->
            if (isClosing || task != null) return@listen
            if (event.screenHandler != lastOpenScreen || openContexts.isEmpty()) return@listen

            isClosing = true
            val contextsToClose = mutableListOf<OpenedContainerContext>()
            while (openContexts.isNotEmpty()) {
                contextsToClose.add(openContexts.pop())
            }

            task?.cancel()
            task =
                contextsToClose.fold<OpenedContainerContext, Task<*>?>(null) { acc, ctx ->
                    val task = ctx.close() ?: return@fold acc
	                acc?.then(task) ?: task
                }?.onFailure { e -> warn("Failed to close containers: ${e.message}") }
                    ?.onCompletion { isClosing = false }
                    ?.start()
                    ?: run {
                        isClosing = false
                        return@listen
                    }
        }

        onDisable {
            openContexts.clear()
            isClosing = false
        }
    }
}
