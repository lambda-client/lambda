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

package com.lambda.module.modules.movement.airjump.modes

import com.lambda.config.Config
import com.lambda.context.SafeContext
import com.lambda.event.events.MovementEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.selection.ContainerSelection
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlot
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.interaction.manager.managers.inventory.DeepSwapManager
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.module.modules.movement.airjump.AirJump
import com.lambda.module.modules.movement.airjump.AirJump.affectBounce
import com.lambda.module.modules.movement.airjump.AirJumpMode
import com.lambda.module.modules.movement.elytrafly.ElytraFly
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.player.PlayerUtils.canStartGliding
import net.minecraft.item.BlockItem
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket
import net.minecraft.util.Hand
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import net.minecraft.world.EmptyBlockView

class GhostBlockAirJump(
	override val c: Config
) : AirJumpMode(AirJump.Mode.GhostBlock) {
	private companion object {
		const val FILLERS = 11
		const val KEEP_DISTANCE = 8.0

		val FULL_CUBES =
			stackSelection {
				predicate { stack, _ ->
					(stack.item as? BlockItem)
						?.block
						?.defaultState
						?.isFullCube(EmptyBlockView.INSTANCE, BlockPos.ORIGIN) == true
				}
			}
	}

	private var held = false
	//onGround gets set later on in the tick causing held to only be set after jumping off ground for a second time
	private var prevOnGround = false
	private val ghostBlocks = HashSet<BlockPos>()
	private var jumpQueued = false
	private var prevPressed = false
	private var prevGliding = false
	private var glidePress = false

	val affectingBounce
		get() = isEnabled && ElytraFly.bounceMode.isEnabled && affectBounce && ElytraFly.bounceMode.jump

	context(safeContext: SafeContext)
	val onGhostBlock: Boolean
		get() {
			if (!isEnabled || ghostBlocks.isEmpty() || !safeContext.player.isOnGround) return false
			val box = safeContext.player.boundingBox
			val below = box.minY - 0.01
			return BlockPos.iterate(
				BlockPos.ofFloored(box.minX, below, box.minZ),
				BlockPos.ofFloored(box.maxX, below, box.maxZ)
			).any { it in ghostBlocks }
		}

	init {
		listen<TickEvent.Pre> {
			ghostBlocks.removeIf { !it.isWithinDistance(player.pos, KEEP_DISTANCE) }

			val bounce = affectingBounce
			val pressed = player.input.playerInput.jump
			val jumping = pressed || bounce
			if (!pressed) glidePress = false
			else if (!prevPressed && !prevOnGround && !prevGliding && (player.isGliding || player.canStartGliding)) glidePress = true
			prevPressed = pressed
			prevGliding = player.isGliding
			held = jumping && (held || prevOnGround || bounce)
			prevOnGround = player.isOnGround
			if (player.isOnGround || player.velocity.y > 0) return@listen
			if (!jumping || (AirJump.holdingOnly && !held) || (!affectBounce && ElytraFly.bounceMode.isEnabled)) return@listen

			if (AirJump.allowGlide && (glidePress || (bounce && player.canStartGliding))) return@listen

			val pos = player.blockPos.down()
			if (pos in ghostBlocks || !blockState(pos).getCollisionShape(world, pos).isEmpty) return@listen
			val slot = findSlot(FULL_CUBES, ContainerSelection.HOTBAR_AND_INVENTORY) ?: return@listen
			val resolvedSlot = with(DeepSwapManager) {
				resolveSlot(GhostBlockAirJump, slot.index, priority = 5, restoreDelay = 2)
			}
			if (resolvedSlot !in 0..8) return@listen

			if (!hotbarRequest(resolvedSlot, nowOrNothing = true) { keepTicks(0) }.submit().done) return@listen

			val rotation = RotationManager.activeRotation
			repeat(FILLERS) {
				interaction.sendSequencedPacket(world) { sequence: Int ->
					PlayerInteractItemC2SPacket(Hand.MAIN_HAND, sequence, rotation.yawF, rotation.pitchF)
				}
			}
			val hit = BlockHitResult(Vec3d(player.x, pos.y + 1.0, player.z), Direction.UP, pos, false)
			interaction.sendSequencedPacket(world) { sequence: Int ->
				PlayerInteractBlockC2SPacket(Hand.MAIN_HAND, hit, sequence)
			}
			ghostBlocks += pos
			if (!bounce) jumpQueued = true
		}

		listen<MovementEvent.InputUpdate> { event ->
			if (!jumpQueued || !player.isOnGround) return@listen
			jumpQueued = false
			event.input.jump()
		}

		listen<WorldEvent.Collision> { event ->
			if (event.pos in ghostBlocks) event.shape = VoxelShapes.fullCube()
		}
	}

	override fun reset() {
		held = false
		jumpQueued = false
		glidePress = false
		ghostBlocks.clear()
	}
}
