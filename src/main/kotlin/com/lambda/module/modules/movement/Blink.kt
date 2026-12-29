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

package com.lambda.module.modules.movement

import com.lambda.Lambda.mc
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.context.SafeContext
import com.lambda.event.events.PacketEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.graphics.mc.renderer.TickedRenderer.Companion.tickedRenderer
import com.lambda.graphics.util.DynamicAABB
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.module.modules.combat.KillAura
import com.lambda.threading.runSafe
import com.lambda.util.PacketUtils.handlePacketSilently
import com.lambda.util.PacketUtils.sendPacketSilently
import com.lambda.util.ServerPacket
import com.lambda.util.extension.tickDelta
import com.lambda.util.math.minus
import com.lambda.util.math.setAlpha
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import java.awt.Color
import java.util.concurrent.ConcurrentLinkedDeque

object Blink : Module(
    name = "Blink",
    description = "Holds packets",
    tag = ModuleTag.MOVEMENT,
) {
	private val BOX_COLOR = Color(130, 200, 255)

    private var delay by intSetting("Delay", 500, 50..10000, 10)
    private val shiftVelocity by boolSetting("Shift velocity", true)
    private val requiresAura by boolSetting("Requires Aura", false)

    private val isActive get() = (KillAura.isEnabled && KillAura.target != null) || !requiresAura

    private var packetPool = ConcurrentLinkedDeque<ServerPacket>()
    private var lastVelocity: EntityVelocityUpdateS2CPacket? = null
    private var lastUpdate = 0L

    private var box = DynamicAABB()
    private var lastBox = Box(BlockPos.ORIGIN)

    init {
        tickedRenderer("Blink Ticked Renderer") {
            val time = System.currentTimeMillis()

            if (isActive && time - lastUpdate < delay) return@tickedRenderer
            lastUpdate = time

            runSafe { poolPackets() }
        }

        immediateRenderer("Blink Immediate Renderer") {
			val color = BOX_COLOR
            box(box.update(lastBox).box(mc.tickDelta) ?: return@immediateRenderer) {
                colors(color.setAlpha(0.3), color)
            }
        }

        listen<PacketEvent.Send.Pre> { event ->
            if (!isActive) return@listen

            packetPool.add(event.packet)
            event.cancel()
            return@listen
        }

        listen<PacketEvent.Send.Post> { event ->
            val packet = event.packet
            if (packet !is PlayerMoveC2SPacket) return@listen

            val vec = Vec3d(packet.getX(0.0), packet.getY(0.0), packet.getZ(0.0))
            if (vec == Vec3d.ZERO) return@listen

            lastBox = player.boundingBox.offset(vec - player.pos)
        }

        listen<PacketEvent.Receive.Pre> { event ->
            if (!isActive || !shiftVelocity) return@listen

            if (event.packet !is EntityVelocityUpdateS2CPacket) return@listen
            if (event.packet.entityId != player.id) return@listen

            lastVelocity = event.packet
            event.cancel()
            return@listen
        }

        onDisable {
            poolPackets()
        }
    }

    private fun SafeContext.poolPackets() {
        while (packetPool.isNotEmpty()) {
            packetPool.poll().let { packet ->
                connection.sendPacketSilently(packet)
            }
        }

        lastVelocity?.let { velocity ->
            connection.handlePacketSilently(velocity)
            lastVelocity = null
        }
    }
}
