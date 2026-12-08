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

package com.lambda.task.tasks

import com.lambda.config.blocks.EatConfig
import com.lambda.config.blocks.EatConfig.Companion.reasonEating
import com.lambda.context.Automated
import com.lambda.context.AutomatedSafeContext
import com.lambda.context.SafeContext
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.containers.HotbarContainer
import com.lambda.interaction.container.containers.InventoryContainer
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlot
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.task.Task
import com.lambda.task.TaskMarker
import com.lambda.threading.withSafeAutomated
import net.minecraft.item.ItemStack
import net.minecraft.util.ActionResult
import net.minecraft.util.Hand

@TaskMarker
context(automated: Automated)
fun eat(
	finishOnDone: Boolean = true,
	failOnNoStack: Boolean = true,
) = EatTask(
	finishOnDone,
	failOnNoStack,
	automated
)

class EatTask @TaskMarker internal constructor(
	private val finishOnDone: Boolean = true,
	private val failOnNoStack: Boolean = true,
	automated: Automated
) : Task<Unit>(), Automated by automated {
	override val name: String
		get() = reason?.message(eatStack ?: ItemStack.EMPTY) ?: "Eat Task"

	private var eatStack: ItemStack? = null
	private var reason: EatConfig.Reason? = null
	private var holdingUse = false

	init {
		listen<TickEvent.Input.Post> {
			withSafeAutomated {
				reason?.let { previousReason ->
					if (holdingUse && !previousReason.shouldKeepEating(eatStack)) {
						stopEating()
						clearReason()
						return@listen
					}
				}

				val reasons =
					reasonEating()
						.ifEmpty { listOfNotNull(reason.takeIf { holdingUse }) }
						.toMutableList()
				if (reasons.isEmpty()) {
					clearReason()
					if (finishOnDone) success()
					return@listen
				}
				while (true) {
					val reason = reasons.removeFirstOrNull() ?: break
					this@EatTask.reason = reason
					val foundStack = eat(reason)
					if (foundStack) break
					if (reasons.isEmpty()) {
						clearReason()
						if (failOnNoStack) {
							failure("No stack found for reason: $reason")
							break
						}
					}
				}
			}
		}
	}

	override fun SafeContext.onCancel() = stopEating()

	private fun clearReason() {
		reason = null
		eatStack = null
	}

	private fun SafeContext.stopEating() {
		if (!holdingUse) return
		mc.options.useKey.isPressed = false
		holdingUse = false
		interaction.stopUsingItem(player)
	}

	private fun AutomatedSafeContext.eat(reason: EatConfig.Reason): Boolean {
		val selection = reason.selector()
		val hotbarSlot = findSlot(selection, HotbarContainer.select())
		if (hotbarSlot != null) {
			val request =
				hotbarRequest(hotbarSlot.index) {
					keepTicks(hotbarConfig.keepTicks.coerceAtLeast(1))
				}.submit()
			if (!request.done) return true
		} else {
			if (selection isIn InventoryContainer) {
				stopEating()
				withSafeAutomated {
					transfer(
						selection,
						InventoryContainer.select(),
						HotbarContainer.select()
					).start()
				}
				return true
			}
			if (holdingUse) {
				mc.options.useKey.isPressed = false
				holdingUse = false
			}
			return false
		}

		if (player.isUsingItem) {
			if (!holdingUse) {
				mc.options.useKey.isPressed = true
				holdingUse = true
			}
			return true
		}

		eatStack = player.mainHandStack

		(interaction.interactItem(player, Hand.MAIN_HAND) as? ActionResult.Success)?.let {
			if (it.swingSource == ActionResult.SwingSource.CLIENT) player.swingHand(Hand.MAIN_HAND)
			mc.gameRenderer.firstPersonRenderer.resetEquipProgress(Hand.MAIN_HAND)
			mc.options.useKey.isPressed = true
			holdingUse = true
		}
		return true
	}
}