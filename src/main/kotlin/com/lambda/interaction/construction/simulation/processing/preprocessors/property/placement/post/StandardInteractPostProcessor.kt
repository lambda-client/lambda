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

package com.lambda.interaction.construction.simulation.processing.preprocessors.property.placement.post

import com.lambda.context.SafeContext
import com.lambda.interaction.construction.simulation.processing.PreProcessingInfoAccumulator
import com.lambda.interaction.construction.simulation.processing.ProcessorRegistry.standardInteractProperties
import com.lambda.interaction.construction.simulation.processing.PropertyPostProcessor
import net.minecraft.block.BlockState
import net.minecraft.block.DoorBlock
import net.minecraft.block.TrapdoorBlock
import net.minecraft.block.enums.DoubleBlockHalf
import net.minecraft.state.property.Properties
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction

@Suppress("unused")
object StandardInteractPostProcessor : PropertyPostProcessor {
	override fun acceptsState(state: BlockState, targetState: BlockState) =
		state.canBeModifiedByHand() && standardInteractProperties.any {
			it in targetState && state.get(it) != targetState.get(it)
		}

	context(safeContext: SafeContext)
	override fun PreProcessingInfoAccumulator.preProcess(state: BlockState, targetState: BlockState, pos: BlockPos) {
		setItem(null)
		setPlacing(false)
		setSneak(false)
		if (Properties.DOUBLE_BLOCK_HALF in state) {
			val lower = state.get(Properties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
			linkSides(if (lower) Direction.UP else Direction.DOWN)
		}
	}

	fun BlockState.canBeModifiedByHand() =
		when (val block = block) {
			is DoorBlock -> block.blockSetType.canOpenByHand
			is TrapdoorBlock -> block.blockSetType.canOpenByHand
			else -> true
		}
}