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
import com.lambda.config.blocks.BuildConfig
import com.lambda.config.editSetting
import com.lambda.config.editTypedSettings
import com.lambda.config.hide
import com.lambda.config.hideAllExcept
import com.lambda.config.settings.collections.blockCollectionSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.AutomatedSafeContext
import com.lambda.context.SafeContext
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.construction.simulation.context.BuildContext
import com.lambda.interaction.construction.simulation.context.InteractContext
import com.lambda.interaction.construction.simulation.result.Dependent
import com.lambda.interaction.construction.simulation.result.results.InteractResult
import com.lambda.interaction.construction.simulation.sim
import com.lambda.interaction.construction.verify.TargetState
import com.lambda.interaction.container.containers.HotbarContainer
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.findStack
import com.lambda.interaction.manager.ManagerUtils.isPosBlocked
import com.lambda.interaction.manager.managers.interacting.interactRequest
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.withSafeAutomated
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.EntityUtils.getClosestPointTo
import com.lambda.util.InputUtils.isSatisfied
import com.lambda.util.item.ItemUtils.block
import com.lambda.util.item.ItemUtils.blockItem
import com.lambda.util.math.distSq
import net.minecraft.block.BlockState
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

private const val MOVING_SPEED_SQ = 1.0E-4

@Suppress("unused")
object Scaffold : Module(
	name = "Scaffold",
	description = "Places blocks under the player",
	tag = ModuleTag.WORLD,
) {
	private val blacklistedBlocks by blockCollectionSetting("Blacklisted Blocks", mutableSetOf())
	private val width by intSetting("Width", 1, 1..5, 1, "The width of the scaffold, centered on the player", unit = " blocks")
	private val length by intSetting("Length", 1, 1..5, 1, "How many blocks the scaffold covers in the direction the player is looking, starting under the player", unit = " blocks")
	private val movementLength by intSetting("Movement Length", 0, 0..5, 1, "How many blocks the scaffold covers ahead of the player in the direction of movement while moving", unit = " blocks")
	private val bridgeRange by intSetting("Bridge Range", 5, 0..5, 1, "The maximum amount of blocks to place in a row to connect the scaffold to a supporting block", unit = " blocks")
	private val onlyBelow by boolSetting("Only Below", true, "Restricts bridging to only below the player to avoid place spam if it's impossible to reach the supporting position") { bridgeRange > 0 }
	private val descend by bindSetting("Descend", Bind.EMPTY, "Lower the place position by one to allow the player to lower y level")
	private val descendAmount by intSetting("Descend Amount", 1, 1..5, 1, "The amount to lower the place position by when descending", unit = " blocks") { descend != Bind.EMPTY }

	private val pendingActions = ConcurrentLinkedQueue<BuildContext>()

	init {
		setDefaultAutomationConfig()
			.withEdits {
				buildConfig.apply {
					editTypedSettings(::pathing, ::spleefEntities) {
						defaultValue(false)
						hide()
					}
					::pointSelection.editSetting { defaultValue(BuildConfig.PointSelection.ByRotation) }
					hide(::breakBlocks)
				}
				hotbarConfig::keepTicks.editSetting { defaultValue(0) }
				hideAllExcept(::buildConfig, ::interactConfig, ::rotationConfig, ::hotbarConfig)
			}

		listen<TickEvent.Pre> {
			val selection =
				stackSelection {
					predicate { stack, _ ->
						stack.blockItem.let { blockItem -> blockItem != null && blockItem.block !in blacklistedBlocks }
					}
				}
			val stack = player.mainHandStack.takeIf { selection.matches(it) }
				?: findStack(selection, HotbarContainer.select(), sorted = false)
				?: return@listen
			val state = stack.item.block.defaultState
			val height = state.getCollisionShape(world, player.blockPos).getMax(Direction.Axis.Y)
			val targets = scaffoldTargets(height).filter { state.canPlaceAt(world, it) }
			if (targets.isEmpty()) return@listen
			withSafeAutomated {
				val contexts = scaffoldPlacements(targets, state, height)
				if (contexts.isNotEmpty()) interactRequest(contexts, pendingActions).submit()
			}
		}
	}

	private fun SafeContext.scaffoldTargets(height: Double): List<BlockPos> {
		val feet = player.blockPos
		val drop = if (descend.isSatisfied()) descendAmount else 0
		val look = Vec3d.fromPolar(0f, player.yaw)
		val velocity = player.velocity.multiply(1.0, 0.0, 1.0)
		val travel = velocity.normalize().takeIf { movementLength > 0 && velocity.lengthSquared() > MOVING_SPEED_SQ }
		val range = max(length, movementLength + 1) + (width / 2) + 1
		return (-range..range)
			.asSequence()
			.flatMap { x -> (-range..range).map { z -> feet.add(x, 0, z) } }
			.filter {
				it == feet ||
						inFootprint(it, look, length) ||
						(travel != null && inFootprint(it, travel, movementLength + 1))
			}
			.filter { blockState(it).isReplaceable && (!hasFloor(it) || levelsFloor(it, height)) }
			.map { if (canWalkOnto(it, height)) it else it.down() }
			.map { it.down(drop) }
			.filter { blockState(it).isReplaceable && !isPosBlocked(it) }
			.sortedBy { player.squaredDistanceTo(it.toCenterPos()) }
			.toList()
	}

	private fun SafeContext.inFootprint(pos: BlockPos, forward: Vec3d, reach: Int): Boolean {
		val offset = pos.toCenterPos().subtract(player.pos)
		val ahead = (offset.x * forward.x) + (offset.z * forward.z)
		val aside = (offset.x * forward.z) - (offset.z * forward.x)
		return ahead >= -0.5 && ahead < reach - 0.5 && abs(aside) <= width / 2.0
	}

	private fun SafeContext.hasFloor(pos: BlockPos) =
		blockState(pos.down()).hasSolidTopSurface(world, pos.down(), player)

	private fun SafeContext.levelsFloor(pos: BlockPos, height: Double) =
		player.isOnGround &&
			canWalkOnto(pos, height) &&
			abs((pos.y + height) - player.y) < player.y - pos.y

	private fun SafeContext.canWalkOnto(pos: BlockPos, height: Double) =
		height > 0.0 &&
			height < 1.0 &&
			(pos.y + height) - player.y <= player.stepHeight &&
			!placedBox(pos, height).intersects(player.boundingBox)

	private fun placedBox(pos: BlockPos, height: Double) =
		Box(
			pos.x.toDouble(),
			pos.y.toDouble(),
			pos.z.toDouble(),
			pos.x + 1.0,
			pos.y + height.coerceIn(0.0, 1.0),
			pos.z + 1.0
		)

	private fun AutomatedSafeContext.scaffoldPlacements(
		targets: List<BlockPos>,
		state: BlockState,
		height: Double
	): List<InteractContext> {
		val limit = interactConfig.interactionsPerTick
		if (interactConfig.airPlace.isEnabled) return simPlacements(targets, state, limit)
		val attachable = targets.filter { canAttach(it) }
		val primary = targets.first()
		if (primary in attachable) return simPlacements(attachable, state, limit)
		val bridge = bridgeLayers(primary, height)
			.firstNotNullOfOrNull { simPlacements(it, state, 1).firstOrNull() }
			?: return simPlacements(attachable, state, limit)
		return listOf(bridge) + simPlacements(attachable - bridge.blockPos, state, limit - 1)
	}

	private fun AutomatedSafeContext.simPlacements(
		positions: List<BlockPos>,
		state: BlockState,
		limit: Int
	): List<InteractContext> {
		if (limit <= 0) return emptyList()
		return positions
			.asSequence()
			.chunked(limit)
			.flatMap { chunk ->
				chunk
					.associateWith { TargetState.State(state) }
					.sim()
					.asSequence()
					.map { if (it is Dependent) it.lastDependency else it }
					.filterIsInstance<InteractResult.Interact>()
					.sorted()
					.map { it.context }
					.filter { it.blockPos in chunk }
					.distinctBy { it.blockPos }
					.sortedBy { chunk.indexOf(it.blockPos) }
			}
			.take(limit)
			.toList()
	}

	private fun SafeContext.bridgeLayers(origin: BlockPos, height: Double): Sequence<List<BlockPos>> =
		sequence {
			val eye = player.eyePos
			val reachSq = buildConfig.blockReach.pow(2)
			val visited = hashSetOf(origin)
			var layer = listOf(origin)
			repeat(bridgeRange) {
				layer = layer
					.flatMap { pos -> Direction.entries.map { pos.offset(it) } }
					.filter { visited.add(it) && canBridgeThrough(it, origin.y, height) }
				if (layer.isEmpty() || layer.any { isPosBlocked(it) }) return@sequence
				yield(
					layer
						.filter { canAttach(it) && (Box(it).getClosestPointTo(eye) distSq eye <= reachSq) }
						.sortedBy { eye distSq it.toCenterPos() }
				)
			}
		}

	private fun SafeContext.canBridgeThrough(pos: BlockPos, ceiling: Int, height: Double) =
		(!onlyBelow || pos.y <= ceiling) &&
			blockState(pos).isReplaceable &&
			!placedBox(pos, height).intersects(player.boundingBox)

	private fun SafeContext.canAttach(pos: BlockPos) =
		!blockState(pos).getOutlineShape(world, pos).isEmpty ||
			Direction.entries.any { side ->
				val neighbor = pos.offset(side)
				val neighborState = blockState(neighbor)
				!neighborState.isReplaceable && !neighborState.getOutlineShape(world, neighbor).isEmpty
			}
}
