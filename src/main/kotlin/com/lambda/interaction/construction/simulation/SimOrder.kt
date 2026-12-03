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

package com.lambda.interaction.construction.simulation

import com.lambda.config.blocks.ActionConfig.SortMode
import com.lambda.context.AutomatedSafeContext
import com.lambda.interaction.construction.verify.TargetState
import com.lambda.interaction.manager.managers.breaking.BreakManager
import com.lambda.interaction.manager.managers.rotating.Rotation.Companion.dist
import com.lambda.interaction.manager.managers.rotating.Rotation.Companion.rotationTo
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.util.BlockUtils.FLUIDS
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.EntityUtils.getClosestPointTo
import com.lambda.util.extension.Structure
import com.lambda.util.math.distSq
import net.minecraft.block.BlockState
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import kotlin.math.pow
import kotlin.random.Random

private const val REACH_MARGIN = 1.0

private val CANDIDATE_ORDER =
	compareByDescending<SimCandidate> { it.active }
		.thenByDescending { it.placing }
		.thenBy { it.fluidOrder }
		.thenByDescending { it.fluidHeight }
		.thenByDescending { it.fluidLevel }
		.thenBy { it.sortValue }

private class SimCandidate(
	val pos: BlockPos,
	val targetState: TargetState,
	val active: Boolean,
	val placing: Boolean,
	val fluidOrder: Int,
	val fluidHeight: Int,
	val fluidLevel: Int,
	val sortValue: Double
)

class SimOrder(
	val reachable: List<Pair<BlockPos, TargetState>>,
	val remaining: Structure
)

@SimDsl
context(automatedSafeContext: AutomatedSafeContext)
fun Structure.simOrder(pov: Vec3d): SimOrder =
	with(automatedSafeContext) {
		val reachSq = (buildConfig.blockReach + REACH_MARGIN).pow(2)
		val active = BreakManager.blockedPositions.toSet()
		val candidates = mutableListOf<SimCandidate>()
		val remaining = hashMapOf<BlockPos, TargetState>()

		forEach { (pos, targetState) ->
			val state = blockState(pos)
			val reachable = Box(pos).getClosestPointTo(pov) distSq pov <= reachSq
			if (!reachable || targetState.matches(state, pos)) {
				remaining[pos] = targetState
				return@forEach
			}
			candidates += candidate(pos, state, targetState, pov, pos in active)
		}

		SimOrder(
			candidates
				.sortedWith(CANDIDATE_ORDER)
				.map { it.pos to it.targetState },
			remaining
		)
	}

private fun AutomatedSafeContext.candidate(
	pos: BlockPos,
	state: BlockState,
	targetState: TargetState,
	pov: Vec3d,
	active: Boolean
): SimCandidate {
	val interacting = !targetState.isEmpty()
	val fluidState = state.fluidState
	val center = pos.toCenterPos()
	val sorter =
		if (interacting) interactConfig.sorter
		else breakConfig.sorter
	val fluidOrder =
		if (interacting) FLUIDS.indexOf(fluidState.fluid)
		else FLUIDS.size - 1
	val fluidHeight =
		if (interacting && fluidState.level != 0) pos.y
		else Int.MIN_VALUE
	val fluidLevel =
		if (interacting) fluidState.level
		else Int.MIN_VALUE
	val sortValue =
		when (sorter) {
			SortMode.Tool,
			SortMode.Closest -> pov distSq center
			SortMode.Farthest -> -(pov distSq center)
			SortMode.Rotation -> pov.rotationTo(center) dist RotationManager.activeRotation
			SortMode.Random -> Random.nextDouble()
		}
	return SimCandidate(pos, targetState, active, interacting, fluidOrder, fluidHeight, fluidLevel, sortValue)
}
