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

package com.lambda.gametest.framework

import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext
import net.minecraft.block.Block
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.util.math.BlockPos

@Suppress("UnstableApiUsage")
internal class Arena(private val server: TestServerContext) {
	private class Region(val min: BlockPos, val max: BlockPos, val remote: Boolean)

	private val touched = ArrayList<Region>()

	fun fill(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, block: String) {
		server.runCommand("/fill $x1 $y1 $z1 $x2 $y2 $z2 minecraft:$block")
		touched += Region(BlockPos(x1, y1, z1), BlockPos(x2, y2, z2), remote = false)
	}

	fun set(x: Int, y: Int, z: Int, block: String) {
		server.runCommand("/setblock $x $y $z minecraft:$block")
		touched += Region(BlockPos(x, y, z), BlockPos(x, y, z), remote = false)
	}

	fun clear(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int) = fill(x1, y1, z1, x2, y2, z2, "air")

	fun remote(x1: Int, y1: Int, z1: Int, x2: Int, y2: Int, z2: Int, state: BlockState) {
		val region = Region(BlockPos(x1, y1, z1), BlockPos(x2, y2, z2), remote = true)
		place(BlockPos.iterate(region.min, region.max), state)
		touched += region
	}

	fun cells(cells: Collection<BlockPos>, state: BlockState) {
		if (cells.isEmpty()) return
		place(cells, state)
		touched += Region(
			BlockPos(cells.minOf { it.x }, cells.minOf { it.y }, cells.minOf { it.z }),
			BlockPos(cells.maxOf { it.x }, cells.maxOf { it.y }, cells.maxOf { it.z }),
			remote = true,
		)
	}

	fun reset() {
		for (region in touched) {
			if (region.remote) place(BlockPos.iterate(region.min, region.max), Blocks.AIR.defaultState)
			else server.runCommand("/fill ${region.min.x} ${region.min.y} ${region.min.z} ${region.max.x} ${region.max.y} ${region.max.z} minecraft:air")
		}
		touched.clear()
		server.runCommand("/fill -$DECK_RADIUS $DECK_Y -$DECK_RADIUS $DECK_RADIUS $DECK_Y $DECK_RADIUS minecraft:stone")
	}

	private fun place(cells: Iterable<BlockPos>, state: BlockState) {
		server.runOnServer<RuntimeException> { minecraft ->
			val world = minecraft.overworld
			for (cell in cells) world.setBlockState(cell, state, Block.NOTIFY_ALL)
		}
	}

	companion object {
		const val DECK_Y = 99
		const val DECK_RADIUS = 8
	}
}
