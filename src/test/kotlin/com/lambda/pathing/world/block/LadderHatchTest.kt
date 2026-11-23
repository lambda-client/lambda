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

package com.lambda.pathing.world.block

import com.lambda.pathing.world.Medium
import minecraft.MinecraftBootstrap
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.block.LadderBlock
import net.minecraft.block.TrapdoorBlock
import net.minecraft.block.entity.BlockEntity
import net.minecraft.fluid.FluidState
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.world.BlockView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class LadderHatchTest {
	init {
		MinecraftBootstrap.ensure()
	}

	private val table = BlockPhysicsTable.of(HazardRules.AVOID_ALL)
	private val hatch = Blocks.OAK_TRAPDOOR.defaultState.with(TrapdoorBlock.OPEN, true).with(TrapdoorBlock.FACING, Direction.NORTH)
	private val ladder = Blocks.LADDER.defaultState.with(LadderBlock.FACING, Direction.NORTH)

	@Test
	fun `an open trapdoor above a ladder with the same facing is climbed like vanilla`() {
		assertEquals(Medium.CLIMBABLE, mediumOf(hatch, ladder))
	}

	@Test
	fun `a trapdoor that vanilla does not climb stays a plain panel`() {
		assertNotEquals(Medium.CLIMBABLE, mediumOf(hatch, ladder.with(LadderBlock.FACING, Direction.EAST)), "the ladder faces another way")
		assertNotEquals(Medium.CLIMBABLE, mediumOf(hatch.with(TrapdoorBlock.OPEN, false), ladder), "the trapdoor is closed")
		assertNotEquals(Medium.CLIMBABLE, mediumOf(hatch, Blocks.STONE.defaultState), "there is no ladder below")
	}

	@Test
	fun `an open trapdoor is captured per position because it depends on the block below`() {
		assertNull(table.entry(hatch).physics)
	}

	private fun mediumOf(top: BlockState, below: BlockState): Medium {
		val pos = BlockPos(0, 65, 0)
		return table.physics(top, StatesView(mapOf(pos to top, pos.down() to below)), pos).coarseVoxel.medium
	}

	private class StatesView(private val states: Map<BlockPos, BlockState>) : BlockView {
		override fun getBlockState(pos: BlockPos): BlockState = states[pos] ?: Blocks.AIR.defaultState
		override fun getFluidState(pos: BlockPos): FluidState = getBlockState(pos).fluidState
		override fun getBlockEntity(pos: BlockPos): BlockEntity? = null
		override fun getHeight(): Int = 384
		override fun getBottomY(): Int = -64
	}
}
