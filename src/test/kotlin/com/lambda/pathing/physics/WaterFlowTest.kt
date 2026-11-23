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

package com.lambda.pathing.physics

import minecraft.MinecraftBootstrap
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.block.FluidBlock
import net.minecraft.block.entity.BlockEntity
import net.minecraft.fluid.FluidState
import net.minecraft.state.property.Properties
import net.minecraft.util.math.BlockPos
import net.minecraft.world.BlockView
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class WaterFlowTest {
	init {
		MinecraftBootstrap.ensure()
	}

	private class StatesView(private val states: Map<BlockPos, BlockState>) : BlockView {
		override fun getBlockState(pos: BlockPos): BlockState = states[pos] ?: Blocks.AIR.defaultState
		override fun getFluidState(pos: BlockPos): FluidState = getBlockState(pos).fluidState
		override fun getBlockEntity(pos: BlockPos): BlockEntity? = null
		override fun getHeight(): Int = 384
		override fun getBottomY(): Int = -64
	}

	@Test
	fun `water amid identical water does not flow`() {
		val states = HashMap<BlockPos, BlockState>()
		for (x in -1..1) for (z in -1..1) states[BlockPos(x, 64, z)] = Blocks.WATER.defaultState
		val centre = BlockPos(0, 64, 0)
		val view = StatesView(states)
		assertSame(view.getFluidState(centre).getVelocity(view, centre), view.getFluidState(centre).flow(view, centre))
	}

	@Test
	fun `the flow of every cell in random water matches vanilla`() {
		val random = Random(7)
		val palette = listOf(
			Blocks.AIR.defaultState, Blocks.STONE.defaultState, Blocks.WATER.defaultState, Blocks.WATER.defaultState, Blocks.WATER.defaultState,
			Blocks.OAK_SLAB.defaultState.with(Properties.WATERLOGGED, true), Blocks.LAVA.defaultState,
		) + (1..15).map { Blocks.WATER.defaultState.with(FluidBlock.LEVEL, it) }
		repeat(40) {
			val states = HashMap<BlockPos, BlockState>()
			for (x in 0..7) for (y in 60..63) for (z in 0..7) states[BlockPos(x, y, z)] = palette[random.nextInt(palette.size)]
			val view = StatesView(states)
			var checked = 0
			for ((pos, state) in states) {
				val fluid = state.fluidState
				if (fluid.isEmpty) continue
				assertEquals(fluid.getVelocity(view, pos), fluid.flow(view, pos), "flow of $state at $pos")
				checked++
			}
			assertEquals(true, checked > 20)
		}
	}
}
