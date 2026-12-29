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

package com.lambda.module.modules.world

import com.lambda.config.automation.setDefaultAutomationConfig
import com.lambda.config.editTypedSettings
import com.lambda.config.entries.onValueChange
import com.lambda.config.hide
import com.lambda.config.hideBlock
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.blockSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.construction.blueprint.EMPTY_STRUCTURE
import com.lambda.interaction.construction.blueprint.TickingBlueprint.Companion.tickingBlueprint
import com.lambda.interaction.construction.verify.TargetState
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.task.Task
import com.lambda.task.start
import com.lambda.task.tasks.build
import com.lambda.util.BlockUtils.blockPos
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.math.dist
import net.minecraft.block.Blocks
import net.minecraft.util.math.BlockPos

@Suppress("unused")
object BlockReplacer : Module(
	name = "BlockReplacer",
	description = "Replaces 'from' blocks with 'to' blocks around the player",
	tag = ModuleTag.WORLD
) {
	private val range by intSetting("Range", 5, 1..7, 1)
	private val from by blockSetting("From", Blocks.AIR)
		.onValueChange { from, _ -> replace.removeIf { blockState(it).block === from } }
	private val to by blockSetting("To", Blocks.AIR)
	private val onlyTopLayer by boolSetting("Only Top Layer", false)
	private val replaceable by boolSetting("Replaceable", true) { onlyTopLayer }

	private var task: Task<*>? = null
	private val replace = hashSetOf<BlockPos>()

	init {
		setDefaultAutomationConfig()
			.withEdits {
				hideBlock(::eatConfig)
				hide(buildConfig::spleefEntities)
				breakConfig.apply {
					editTypedSettings(::avoidFluids, ::fillFluids) {
						defaultValue(false)
						hide()
					}
				}
			}

		listen<TickEvent.Pre> {
			if (task?.isActive == true) return@listen
			task =
				tickingBlueprint {
					replace.removeIf {
						it dist player.blockPos >= 16 ||
								blockState(it).block === to
					}

					if (from === to) return@tickingBlueprint EMPTY_STRUCTURE

					val target = TargetState.Block(to)
					val replaceBlocks = BlockPos.iterateOutwards(player.blockPos, range, range, range)
						.map { it.blockPos }
						.asSequence()
						.filter {
							val up = it.up()
							val upState = blockState(up)
							(blockState(it).block === from &&
									(!onlyTopLayer || ((upState.isAir || (replaceable && upState.isReplaceable)) && !replace.contains(up)))) ||
									replace.contains(it)
						}
						.associateWith { target }

					replace.addAll(replaceBlocks.keys)
					replaceBlocks
				}.build(finishOnDone = false)
					.start()
		}

		onDisable {
			task?.cancel()
			task = null
			replace.clear()
		}
	}
}