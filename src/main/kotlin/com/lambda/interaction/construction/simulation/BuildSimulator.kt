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

import com.lambda.context.AutomatedSafeContext
import com.lambda.context.SafeContext
import com.lambda.interaction.construction.simulation.result.BuildResult
import com.lambda.interaction.construction.simulation.result.Contextual
import com.lambda.interaction.construction.simulation.result.Dependent
import com.lambda.interaction.construction.simulation.result.results.PostSimResult
import com.lambda.interaction.construction.simulation.sims.simBreak
import com.lambda.interaction.construction.simulation.sims.simInteraction
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.extension.Structure
import io.ktor.util.collections.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import net.minecraft.util.math.Vec3d
import kotlin.math.max
import kotlin.math.min

/**
 * Iterates over the blueprint and performs the best suited simulation. Each simulation adds [BuildResult]s to
 * the provided concurrent set. This method uses coroutines to perform the simulations in parallel. The results
 * will likely not be returned in the same order they were simulated due to the parallel nature of the simulations.
 *
 * @see SimInfo.sim
 * @see simInteraction
 * @see simBreak
 */
@SimDsl
context(automatedSafeContext: AutomatedSafeContext)
fun Structure.sim(
	pov: Vec3d = automatedSafeContext.player.eyePos
) = sim(this, pov)

@JvmName("simExt")
@SimDsl
context(automatedSafeContext: AutomatedSafeContext)
fun sim(
	structure: Structure,
	pov: Vec3d = automatedSafeContext.player.eyePos
): Set<BuildResult> =
	with(automatedSafeContext) {
		runBlocking(Dispatchers.Default) {
			val results = ConcurrentSet<BuildResult>()
			with(BuildSimulator(structure, pov, results)) { sim() }
			results
		}
	}

@SimDsl
context(automatedSafeContext: AutomatedSafeContext)
fun Structure.simLimited(
	pov: Vec3d = automatedSafeContext.player.eyePos,
	actionLimit: Int =
		max(
			automatedSafeContext.breakConfig.breaksPerTick,
			automatedSafeContext.interactConfig.interactionsPerTick
		),
	resultFilter: SafeContext.(BuildResult) -> Boolean = { true }
): Set<BuildResult> {
	if (actionLimit <= 0) return emptySet()
	val order = simOrder(pov)
	val results = mutableSetOf<BuildResult>()
	var index = 0
	var batchSize = actionLimit

	while (index < order.reachable.size) {
		results += order.reachable
			.subList(index, min(index + batchSize, order.reachable.size))
			.toMap()
			.sim(pov)
		if (results.actionCount(resultFilter) >= actionLimit) return results
		index += batchSize
		batchSize *= 2
	}

	if (results.actionCount(resultFilter) > 0) return results
	return results + order.remaining.sim(pov)
}

context(safeContext: SafeContext)
private fun Collection<BuildResult>.actionCount(resultFilter: SafeContext.(BuildResult) -> Boolean) =
	asSequence()
		.filter { resultFilter(safeContext, it) }
		.mapNotNull { ((it as? Dependent)?.lastDependency ?: it) as? Contextual }
		.filter { it.context.canUse() }
		.distinctBy { it.context.blockPos }
		.count()

@JvmName("simExt")
@SimDsl
context(automatedSafeContext: AutomatedSafeContext)
fun simLimited(
	structure: Structure,
	pov: Vec3d = automatedSafeContext.player.eyePos,
	actionLimit: Int =
		max(
			automatedSafeContext.breakConfig.breaksPerTick,
			automatedSafeContext.interactConfig.interactionsPerTick
		),
	resultFilter: SafeContext.(BuildResult) -> Boolean = { true }
) = structure.simLimited(
	pov,
	actionLimit,
	resultFilter
)

class BuildSimulator internal constructor(
	private val structure: Structure,
	private val pov: Vec3d,
	private val resultsCollection: MutableSet<BuildResult>
) : Sim<PostSimResult>() {
	override suspend fun AutomatedSafeContext.sim() {
		supervisorScope {
			structure.forEach { (pos, targetState) ->
				launch {
					sim(
						pos,
						blockState(pos),
						targetState,
						pov,
						resultsCollection
					)
				}
			}
		}
	}
}
