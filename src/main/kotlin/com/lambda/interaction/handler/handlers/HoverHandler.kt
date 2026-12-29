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

import com.lambda.event.events.MovementEvent
import com.lambda.event.events.PacketEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.util.PacketUtils.sendPacketSilently
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket
import net.minecraft.network.packet.c2s.play.TeleportConfirmC2SPacket

object HoverHandler {
	var hovering = false
		private set
	private var requested = false
	private var keepLook = false
	private var answeringSetback = false

	init {
		listen<TickEvent.Pre>({ -1000 }) {
			hovering = requested && player.isGliding
			requested = false
		}

		listen<MovementEvent.Entity.Pre> { event ->
			if (hovering && event.entity == player) event.cancel()
		}

		listen<PacketEvent.Send.Pre> { event ->
			when (val packet: Any = event.packet) {
				is TeleportConfirmC2SPacket -> answeringSetback = true
				is PlayerMoveC2SPacket -> when {
					answeringSetback && packet.changesPosition() -> answeringSetback = false
					!hovering -> {}
					else -> {
						if (keepLook && packet.changesPosition()) {
							val look = PlayerMoveC2SPacket.LookAndOnGround(
								packet.getYaw(player.yaw),
								packet.getPitch(player.pitch),
								packet.isOnGround,
								packet.horizontalCollision()
							)
							connection.sendPacketSilently(look)
						}
						event.cancel()
					}
				}
			}
		}
	}

	fun hover(keepLook: Boolean = false) {
		requested = true
		this.keepLook = keepLook
	}
}
