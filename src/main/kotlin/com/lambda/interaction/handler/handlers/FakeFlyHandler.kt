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

import com.lambda.context.Automated
import com.lambda.context.SafeContext
import com.lambda.event.Muteable
import com.lambda.event.events.ConnectionEvent
import com.lambda.event.events.PacketEvent
import com.lambda.event.events.PlayerEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.interaction.container.containers.ArmorContainer
import com.lambda.interaction.container.selection.ContainerSelection
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlot
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlots
import com.lambda.interaction.handler.handlers.GlideHandler.ELYTRA_SELECTION
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.interaction.manager.managers.inventory.InvRequestBuilder
import com.lambda.interaction.manager.managers.inventory.inventoryRequest
import com.lambda.module.modules.movement.elytrafly.ElytraFly
import com.lambda.module.modules.movement.elytrafly.ElytraFly.fakeFly
import com.lambda.module.modules.movement.elytrafly.ElytraFly.fakeFlyInterval
import com.lambda.util.CommunicationUtils.logError
import com.lambda.util.PacketUtils.sendPacketSilently
import net.minecraft.entity.EquipmentSlot
import net.minecraft.item.Items
import net.minecraft.network.packet.c2s.common.CommonPongC2SPacket
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket
import net.minecraft.network.packet.c2s.play.PlayerInputC2SPacket
import net.minecraft.network.packet.c2s.play.TeleportConfirmC2SPacket
import net.minecraft.network.packet.s2c.common.CommonPingS2CPacket
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket
import net.minecraft.network.packet.s2c.play.ScreenHandlerSlotUpdateS2CPacket
import net.minecraft.util.Hand
import net.minecraft.util.PlayerInput

object FakeFlyHandler : Muteable, Automated by ElytraFly {
	private const val FLAGS_DATA_ID = 0
	private const val GLIDING_BIT = 1 shl 7
	private const val MIN_AIR_TICKS = 2
	private const val MIN_DEPLOY_GAP = 2
	private const val CLEAR_WAIT_TICKS = 24
	private const val HOLD_GRACE_TICKS = 8
	private const val FIREWORK_WAIT_TICKS = 20
	private const val CHEST_SLOT_ID = 6

	private enum class State {
		Idle,
		Pending,
		Deployed
	}

	private class GlideClear(val pingId: Int?)

	private class QueuedFirework(
		val hand: Hand,
		val slot: Int,
		var ticksLeft: Int
	)

	override val isMuted get() = ElytraFly.isDisabled

	var fakeGliding = false
		private set

	@Volatile private var state = State.Idle
	val isActive get() = state != State.Idle
	private var airTicks = 0
	private var ticksSinceDeploy = CLEAR_WAIT_TICKS
	private var jumpSpoofed = false

	@Volatile private var lastPingId: Int? = null
	@Volatile private var glideClear: GlideClear? = null

	private val heldPongs = ArrayDeque<CommonPongC2SPacket>()
	private var lastSentPong: Int? = null

	private var queuedFirework: QueuedFirework? = null

	private val flyMode get() = ElytraFly.mode.elytraFly

	init {
		listen<TickEvent.Pre>({ 100 }) {
			airTicks =
				if (player.isOnGround) 0
				else airTicks + 1
			ticksSinceDeploy++
			fakeGliding = fakeFly && fakeGliding && player.canGlide()

			if (jumpSpoofed) {
				jumpSpoofed = false
				val real = player.lastPlayerInput
				if (!real.jump) connection.sendPacketSilently(PlayerInputC2SPacket(real))
			}

			if (!fakeFly && state != State.Idle) end()
		}

		listen<TickEvent.Pre>({ -100 }) {
			if (fakeFly) service()
		}

		listenUnsafe<ConnectionEvent.Disconnect> { reset() }

		listen<PacketEvent.Receive.Pre>({ 100 }) { event ->
			when (val packet = event.packet) {
				is CommonPingS2CPacket -> lastPingId = packet.parameter
				is EntityTrackerUpdateS2CPacket -> {
					if (state != State.Deployed || glideClear != null || packet.id != player.id) return@listen
					val glideCleared =
						packet.trackedValues.any { entry ->
							val flags = entry.value as? Byte ?: return@any false
							entry.id == FLAGS_DATA_ID && (flags.toInt() and GLIDING_BIT) == 0
						}
					if (glideCleared) glideClear = GlideClear(lastPingId)
				}
				is InventoryS2CPacket -> {
					if (state == State.Idle || packet.syncId != 0) return@listen
					if (packet.contents.getOrNull(CHEST_SLOT_ID)?.item == Items.ELYTRA) event.cancel()
				}
				is ScreenHandlerSlotUpdateS2CPacket -> {
					if (state == State.Idle || packet.syncId != 0 || packet.slot != CHEST_SLOT_ID) return@listen
					if (packet.stack.item == Items.ELYTRA) event.cancel()
				}
			}
		}

		listen<PlayerEvent.Interact.Item> { event ->
			if (state == State.Idle) return@listen
			if (player.getStackInHand(event.hand).item != Items.FIREWORK_ROCKET) return@listen
			if (state == State.Deployed && ticksSinceDeploy == 0) return@listen
			event.cancel()
			queuedFirework =
				QueuedFirework(
					event.hand,
					player.inventory.selectedSlot,
					FIREWORK_WAIT_TICKS
				)
		}

		listen<PacketEvent.Send.Pre>({ 100 }) { event ->
			if (!mc.isOnThread) return@listen
			when (val packet = event.packet) {
				is TeleportConfirmC2SPacket -> releaseHold()
				is PlayerInputC2SPacket -> {
					if (!jumpSpoofed || packet.input.jump) return@listen
					event.cancel()
					connection.sendPacketSilently(PlayerInputC2SPacket(packet.input.withJump(true)))
				}
				is CommonPongC2SPacket -> {
					if (packet in heldPongs) return@listen
					val clear = glideClear
					val startsHold =
						state == State.Deployed &&
								clear != null &&
								(clear.pingId == null || clear.pingId == packet.parameter)
					if (heldPongs.isEmpty() && !startsHold) {
						lastSentPong = packet.parameter
						return@listen
					}
					heldPongs.addLast(packet)
					event.cancel()
				}
			}
		}
	}

	fun SafeContext.request() {
		if (state == State.Deployed) return
		state = State.Pending
		if (deploy()) useQueuedFirework()
	}

	fun SafeContext.end() {
		flushPongs()
		reset()
	}

	private fun reset() {
		heldPongs.clear()
		state = State.Idle
		fakeGliding = false
		lastPingId = null
		glideClear = null
		lastSentPong = null
		queuedFirework = null
	}

	fun SafeContext.sendGlideStart() {
		val real = player.lastPlayerInput
		if (real.jump) connection.sendPacketSilently(PlayerInputC2SPacket(real.withJump(false)))
		connection.sendPacket(ClientCommandC2SPacket(player, ClientCommandC2SPacket.Mode.START_FALL_FLYING))
		connection.sendPacketSilently(PlayerInputC2SPacket(real.withJump(true)))
		jumpSpoofed = true
	}

	private fun SafeContext.service() {
		queuedFirework?.let { queued ->
			if (--queued.ticksLeft < 0) queuedFirework = null
		}

		when (state) {
			State.Idle -> return
			State.Pending -> {
				if (player.isOnGround) end()
				else if (deploy()) useQueuedFirework()
			}
			State.Deployed -> {
				if (!flyMode.isGliding()) {
					end()
					return
				}
				val clear = glideClear
				val holding = heldPongs.isNotEmpty()
				val exposed = clear != null && !holding && clear.pingId != null && clear.pingId == lastSentPong
				val clearReady = clear != null && (holding || clear.pingId == null)
				val wait = if (clearReady) fakeFlyInterval else fakeFlyInterval + CLEAR_WAIT_TICKS
				val fireworkDue = clearReady && queuedFirework != null
				if ((exposed || fireworkDue || ticksSinceDeploy >= wait) && deploy()) {
					useQueuedFirework()
					return
				}

				if (holding && ticksSinceDeploy > fakeFlyInterval + HOLD_GRACE_TICKS) releaseHold()
			}
		}
	}

	private fun SafeContext.useQueuedFirework() {
		val queued = queuedFirework ?: return
		queuedFirework = null
		if (queued.hand == Hand.MAIN_HAND) {
			val hotbarRequest =
				hotbarRequest(queued.slot, nowOrNothing = true) {
					keepTicks(0)
				}.submit()
			if (!hotbarRequest.done) return
		}
		if (player.getStackInHand(queued.hand).item != Items.FIREWORK_ROCKET) return
		interaction.interactItem(player, queued.hand)
	}

	private fun SafeContext.deploy(): Boolean {
		if (player.isOnGround || airTicks < MIN_AIR_TICKS || ticksSinceDeploy < MIN_DEPLOY_GAP) return false

		if (player.inventory.equipment.get(EquipmentSlot.CHEST).item == Items.ELYTRA) {
			logError("Fake Fly requires that you don't have an elytra equipped")
			ElytraFly.disable()
			return false
		}

		val elytraSlot = findSlot(ELYTRA_SELECTION, ContainerSelection.HOTBAR_AND_INVENTORY)
			?: run {
				logError("Fake Fly requires an elytra in your inventory, preferably in your hotbar")
				ElytraFly.disable()
				return false
			}
		val elytraInHotbar = elytraSlot.index in 0..8

		val chestSlot = findSlots(containerSelection = ArmorContainer.select())
			.orEmpty()
			.getOrNull(1)
			?: return false

		if (elytraInHotbar) {
			val hotbarRequest =
				hotbarRequest(elytraSlot.index, nowOrNothing = true) {
					keepTicks(0)
				}.submit()
			if (!hotbarRequest.done) return false
		}

		fun InvRequestBuilder.swapChest() {
			if (elytraInHotbar) {
				action { interaction.interactItem(player, Hand.MAIN_HAND) }
			} else {
				moveSlot(elytraSlot.id, chestSlot.id)
				if (!chestSlot.stack.isEmpty) pickup(elytraSlot.id)
			}
		}

		val inventoryRequest =
			inventoryRequest {
				action { flushPongs() }
				swapChest()
				action {
					with(flyMode) { startFly() }
					fakeGliding = true
					state = State.Deployed
					ticksSinceDeploy = 0
					glideClear = null
				}
				swapChest()
			}.submit(false)

		return inventoryRequest.done
	}

	private fun SafeContext.releaseHold() {
		if (state == State.Deployed && !flyMode.isGliding()) {
			end()
			return
		}
		flushPongs()
		if (state == State.Deployed) state = State.Pending
	}

	private fun SafeContext.flushPongs() {
		heldPongs.forEach { connection.sendPacket(it) }
		heldPongs.clear()
	}

	private fun PlayerInput.withJump(jump: Boolean) =
		PlayerInput(forward, backward, left, right, jump, sneak, sprint)
}
