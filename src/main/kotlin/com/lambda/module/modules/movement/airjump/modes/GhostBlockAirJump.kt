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
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.containers.HotbarContainer
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlot
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.module.modules.movement.airjump.AirJump
import com.lambda.module.modules.movement.airjump.AirJumpMode
import com.lambda.util.BlockUtils.blockState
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

	private val holdingOnly by c.boolSetting("Holding Only", false, "Only air jumps while jump has been held since the last time you were on the ground")

	private var held = false
	private val ghostBlocks = HashSet<BlockPos>()

	init {
		listen<TickEvent.Pre> {
			ghostBlocks.removeIf { !it.isWithinDistance(player.pos, KEEP_DISTANCE) }

			val jumping = player.input.playerInput.jump
			held = jumping && (held || player.isOnGround)
			if (player.isOnGround || player.velocity.y > 0) return@listen
			if (!jumping || (holdingOnly && !held)) return@listen

			val pos = player.blockPos.down()
			if (pos in ghostBlocks || !blockState(pos).getCollisionShape(world, pos).isEmpty) return@listen
			val slot = findSlot(FULL_CUBES, HotbarContainer.select()) ?: return@listen

			if (!hotbarRequest(slot.index, nowOrNothing = true) { keepTicks(0) }.submit().done) return@listen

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
		}

		listen<WorldEvent.Collision> { event ->
			if (event.pos in ghostBlocks) event.shape = VoxelShapes.fullCube()
		}
	}

	override fun reset() {
		held = false
		ghostBlocks.clear()
	}
}