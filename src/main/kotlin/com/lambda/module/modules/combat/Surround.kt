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
import com.lambda.config.editTypedSettings
import com.lambda.config.hideBlock
import com.lambda.config.settings.collections.blockCollectionSetting
import com.lambda.config.withEdits
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.construction.blueprint.TickingBlueprint.Companion.tickingBlueprint
import com.lambda.interaction.construction.verify.TargetState
import com.lambda.interaction.container.selection.ContainerSelection
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.findStack
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.module.modules.combat.PlayerTrap.getTrapPositions
import com.lambda.task.Task
import com.lambda.task.start
import com.lambda.task.tasks.build
import com.lambda.util.item.ItemUtils.block
import net.minecraft.block.Blocks
import net.minecraft.item.BlockItem

@Suppress("unused")
object Surround : Module(
	name = "Surround",
	description = "Surrounds your players feet with any given block",
	tag = ModuleTag.COMBAT
) {
	private val blocks by blockCollectionSetting("Blocks", setOf(Blocks.OBSIDIAN, Blocks.ENDER_CHEST, Blocks.CRYING_OBSIDIAN))

	private var task: Task<*>? = null

	init {
		setDefaultAutomationConfig()
			.withEdits {
				buildConfig.apply {
					editTypedSettings(
						::pathing,
						::spleefEntities
					) { defaultValue(false); hide() }
				}
				hideBlock(::eatConfig)
			}

		listen<TickEvent.Pre> {
			if (task?.isActive == true) return@listen
			task =
				tickingBlueprint {
					val selection =
						stackSelection {
							predicate { stack, _ ->
								stack.item is BlockItem && blocks.contains(stack.item.block)
							}
						}

					val block = findStack(selection, ContainerSelection.HOTBAR_AND_INVENTORY, sorted = false)
						?.item?.block
						?: return@tickingBlueprint emptyMap()

					getTrapPositions(player)
						.filter { it.y <= player.blockPos.y }
						.associateWith { TargetState.Block(block) }
				}.build(finishOnDone = false)
					.start()
		}
		onDisable { task?.cancel(); task = null }
	}
}