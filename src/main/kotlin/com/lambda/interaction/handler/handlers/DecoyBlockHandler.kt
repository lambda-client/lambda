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
import com.lambda.core.Loadable
import com.lambda.util.BlockUtils.calcItemBlockBreakingDelta
import com.lambda.util.world.ScanRegion
import com.lambda.util.world.WorldScanner
import net.minecraft.block.Block
import net.minecraft.block.BlockState
import net.minecraft.item.ItemStack
import net.minecraft.util.math.BlockPos
import java.util.concurrent.ConcurrentHashMap

private const val MIN_DISTANCE_SQUARED = 64

object DecoyBlockHandler : Loadable {
	private val candidatesBySection = ConcurrentHashMap<Long, Map<Block, BlockPos>>()
	private val sectionsByBlock = ConcurrentHashMap<Block, MutableSet<Long>>()

	private val BlockState.isCandidate get() = !isAir && block.hardness > 0f

	override fun load() = "Loaded Decoy Block Handler"

	init {
		WorldScanner(
			isRelevant = { oldState, newState ->
				oldState.block != newState.block && (oldState.isCandidate || newState.isCandidate)
			},
			onUpdate = { key, candidates -> store(key, candidates) },
			onRemove = { key -> store(key, null) },
			onClear = ::clear
		) { region -> scanRegion(region) }
	}

	context(safeContext: SafeContext)
	fun findDecoy(heldStack: ItemStack = safeContext.player.mainHandStack): BlockPos? {
		val player = safeContext.player
		val origin = player.blockPos
		val hotbarStacks = (0..8).map { player.inventory.getStack(it) }

		sectionsByBlock.forEach { (block, keys) ->
			val pos =
				keys.firstNotNullOfOrNull { key ->
					candidatesBySection[key]?.get(block)?.takeIf {
						origin.getSquaredDistance(it) >= MIN_DISTANCE_SQUARED
					}
				} ?: return@forEach

			val state = safeContext.world.getBlockState(pos)
			if (state.block != block) return@forEach
			if (state.calcItemBlockBreakingDelta(pos, heldStack) >= 1) return@forEach
			if (hotbarStacks.none { state.calcItemBlockBreakingDelta(pos, it) >= 1 }) return@forEach

			return pos
		}

		return null
	}

	@Synchronized
	private fun store(key: Long, candidates: Map<Block, BlockPos>?) {
		val previous =
			if (candidates == null) candidatesBySection.remove(key)
			else candidatesBySection.put(key, candidates)

		previous?.keys?.forEach { block ->
			if (candidates?.containsKey(block) != true) sectionsByBlock[block]?.remove(key)
		}
		candidates?.keys?.forEach { block ->
			sectionsByBlock.getOrPut(block) { ConcurrentHashMap.newKeySet() }.add(key)
		}
	}

	@Synchronized
	private fun clear() {
		candidatesBySection.clear()
		sectionsByBlock.clear()
	}

	private fun scanRegion(region: ScanRegion): Map<Block, BlockPos>? {
		val candidates = HashMap<Block, BlockPos>()

		region.forEachState { x, y, z, state ->
			if (!state.isCandidate) return@forEachState
			candidates.getOrPut(state.block) { BlockPos(x, y, z) }
		}

		return candidates.ifEmpty { null }
	}
}
