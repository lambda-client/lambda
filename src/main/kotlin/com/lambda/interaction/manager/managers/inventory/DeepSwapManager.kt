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

package com.lambda.interaction.manager.managers.inventory

import com.lambda.config.automation.AutomationConfig
import com.lambda.context.SafeContext
import com.lambda.core.Loadable
import com.lambda.event.events.ConnectionEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.interaction.handler.handlers.PacketLimitHandler
import com.lambda.interaction.handler.handlers.PacketType
import com.lambda.interaction.manager.managers.hotbar.HotbarManager
import com.lambda.threading.runSafe
import net.minecraft.component.DataComponentTypes
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.screen.slot.SlotActionType
import net.minecraft.util.Hand
import kotlin.math.abs
import kotlin.math.max

/**
 * Temporarily moves items from the main inventory into the hotbar, then restores them once the requesting
 * module is done. Sessions are tracked per owner so multiple modules can stage items concurrently.
 */
object DeepSwapManager : Loadable {
	private const val MAX_SESSIONS = 3

	private class Session(
		val owner: Any,
		val hotbarSlot: Int,
		val homeSlot: Int,
		val homeStack: ItemStack,
		val stagedItem: Item,
		var priority: Int,
		var restoreTicks: Int,
		var restoring: Boolean = false
	) {
		fun recognizes(stack: ItemStack) = stack.isEmpty || stack.item == stagedItem
	}

	private val sessions = mutableListOf<Session>()

	override fun load(): String {
		listenUnsafe<WorldEvent.Leave>({ Int.MAX_VALUE }) { sessions.clear() }
		listenUnsafe<ConnectionEvent.Connect.Pre>({ Int.MAX_VALUE }) { sessions.clear() }

		listen<TickEvent.Pre>({ Int.MAX_VALUE - 1 }) {
			if (!player.isAlive) {
				sessions.clear()
				return@listen
			}

			val selected = realSelectedSlot()
			for (session in sessions.toList()) {
				if (!session.restoring && session.hotbarSlot == selected) session.restoring = true
				if (session.restoring) tryRestore(session)
			}
		}

		listen<TickEvent.Post>({ Int.MIN_VALUE + 1 }) {
			if (!player.isAlive) {
				sessions.clear()
				return@listen
			}

			for (session in sessions.toList()) {
				if (!session.restoring) {
					if (!verify(session)) continue
					if (session.restoreTicks > 0 && --session.restoreTicks == 0) session.restoring = true
				}
				if (session.restoring) tryRestore(session)
			}
		}

		return "Loaded Deep Swap Manager"
	}

	/**
	 * Resolves [slotIndex] (0..35) to a hotbar slot, staging the item first if it lives in the main inventory.
	 * Returns -1 when the item can't be staged this tick.
	 */
	fun SafeContext.resolveSlot(
		owner: Any,
		slotIndex: Int,
		priority: Int = 0,
		restoreDelay: Int = 2,
		preferredHotbarSlot: Int = -1
	): Int {
		if (slotIndex in 0..8) return slotIndex
		if (slotIndex !in 9..35) return -1
		return stage(owner, slotIndex, priority, restoreDelay, preferredHotbarSlot)
	}

	/**
	 * Stages the item in [invSlot] into a free hotbar slot, returning that slot or -1 if it isn't possible.
	 */
	fun SafeContext.stage(
		owner: Any,
		invSlot: Int,
		priority: Int = 0,
		restoreDelay: Int = 2,
		preferredHotbarSlot: Int = -1
	): Int {
		if (invSlot !in 9..35 || !player.isAlive) return -1

		val existing = session(owner)
		if (existing != null) {
			if (existing.homeSlot == invSlot && verify(existing)) {
				existing.restoring = false
				existing.priority = priority
				existing.restoreTicks = max(existing.restoreTicks, restoreDelay.coerceAtLeast(1))
				return existing.hotbarSlot
			}
			restoreNow(owner)
			if (session(owner) != null) return -1
		}

		if (isForeignHome(owner, invSlot)) return -1
		if (player.inventory.getStack(invSlot).isEmpty) return -1
		if (!canClick()) return -1
		if (!makeRoom(priority)) return -1

		val hotbarSlot = pickHotbarSlot(owner, preferredHotbarSlot)
		if (hotbarSlot !in 0..8) return -1

		val sourceStack = player.inventory.getStack(invSlot).copy()
		val homeStack = player.inventory.getStack(hotbarSlot).copy()

		if (!performSwapClick(invSlot, hotbarSlot)) return -1

		sessions.add(
			Session(
				owner = owner,
				hotbarSlot = hotbarSlot,
				homeSlot = invSlot,
				homeStack = homeStack,
				stagedItem = sourceStack.item,
				priority = priority,
				restoreTicks = restoreDelay.coerceAtLeast(1)
			)
		)
		return hotbarSlot
	}

	/**
	 * The stack currently at [slotIndex], accounting for an item staged there by [owner].
	 */
	fun SafeContext.effectiveStack(owner: Any, slotIndex: Int): ItemStack {
		val existing = session(owner)
		if (existing != null && existing.homeSlot == slotIndex && verify(existing)) {
			return player.inventory.getStack(existing.hotbarSlot)
		}
		return if (slotIndex in 0..35) player.inventory.getStack(slotIndex) else ItemStack.EMPTY
	}

	/**
	 * The hotbar slot where [owner]'s staged item currently is, or [slotIndex] itself if it's already in the
	 * hotbar, or -1 otherwise.
	 */
	fun stagedSlotOrSelf(owner: Any, slotIndex: Int): Int {
		if (slotIndex in 0..8) return slotIndex
		val existing = session(owner) ?: return -1
		if (existing.homeSlot == slotIndex && !existing.restoring) return existing.hotbarSlot
		return -1
	}

	fun keepAlive(owner: Any, restoreDelay: Int = 2) {
		val existing = session(owner) ?: return
		if (existing.restoring) return
		existing.restoreTicks = max(existing.restoreTicks, restoreDelay.coerceAtLeast(1))
	}

	fun restoreNow(owner: Any) {
		val existing = session(owner) ?: return
		existing.restoring = true
		runSafe { tryRestore(existing) }
	}

	/**
	 * The original stack that belongs in hotbar [slot], used while rendering so a staged item stays hidden.
	 */
	@JvmStatic
	fun maskedStack(slot: Int, currentStack: ItemStack): ItemStack? {
		if (sessions.isEmpty() || slot !in 0..8) return null
		val session = sessions.firstOrNull { it.hotbarSlot == slot } ?: return null
		if (!currentStack.isEmpty && currentStack.item != session.stagedItem) return null
		return session.homeStack
	}

	// The hotbar manager may be pointing at a different slot, so bypass its masking while reading the real one.
	private fun SafeContext.realSelectedSlot(): Int {
		HotbarManager.pushVisualMask()
		return try {
			player.inventory.selectedSlot
		} finally {
			HotbarManager.popVisualMask()
		}
	}

	private fun session(owner: Any) = sessions.firstOrNull { it.owner === owner }

	private fun isForeignHome(owner: Any, invSlot: Int) =
		sessions.any { it.owner !== owner && it.homeSlot == invSlot }

	private fun isReservedByOther(owner: Any, slot: Int) =
		sessions.any { it.owner !== owner && (it.hotbarSlot == slot || it.homeSlot == slot) }

	private fun SafeContext.makeRoom(priority: Int): Boolean {
		if (sessions.size < MAX_SESSIONS) return true
		val weakest = sessions
			.filter { !it.restoring && it.priority < priority }
			.minByOrNull { it.priority }
			?: return false
		weakest.restoring = true
		tryRestore(weakest)
		return sessions.size < MAX_SESSIONS
	}

	private fun SafeContext.usableHotbarSlot(owner: Any, slot: Int): Boolean {
		if (slot !in 0..8) return false
		if (slot == realSelectedSlot()) return false
		if (HotbarManager.activeSlot == slot) return false
		return !isReservedByOther(owner, slot)
	}

	private fun SafeContext.pickHotbarSlot(owner: Any, preferred: Int): Int {
		if (usableHotbarSlot(owner, preferred)) return preferred
		val selected = realSelectedSlot()
		var bestSlot = -1
		var bestCost = Int.MAX_VALUE
		var bestDist = -1

		for (i in 8 downTo 0) {
			if (!usableHotbarSlot(owner, i)) continue
			val stack = player.inventory.getStack(i)
			val cost = when {
				stack.isEmpty -> 0
				stack.item != Items.TOTEM_OF_UNDYING &&
					!stack.contains(DataComponentTypes.TOOL) &&
					!stack.contains(DataComponentTypes.WEAPON) -> 1
				else -> 2
			}
			val dist = abs(i - selected)
			if (cost < bestCost || (cost == bestCost && dist > bestDist)) {
				bestSlot = i
				bestCost = cost
				bestDist = dist
			}
		}
		return bestSlot
	}

	private fun SafeContext.canClick(): Boolean {
		if (!player.isAlive || player.isSpectator) return false
		if (player.currentScreenHandler !== player.playerScreenHandler) return false
		if (!player.currentScreenHandler.cursorStack.isEmpty) return false
		if (player.isUsingItem && player.activeHand == Hand.MAIN_HAND) return false
		return with(AutomationConfig.DEFAULT) {
			PacketLimitHandler.canSendPackets(1, PacketType.Inventory)
		}
	}

	private fun SafeContext.verify(session: Session): Boolean {
		if (session !in sessions) return false
		if (!player.isAlive) {
			sessions.remove(session)
			return false
		}
		val inHotbar = player.inventory.getStack(session.hotbarSlot)
		if (session.recognizes(inHotbar) && restoreSlot(session) != -1) return true
		sessions.remove(session)
		return false
	}

	private fun SafeContext.restoreSlot(session: Session): Int {
		val atHome = player.inventory.getStack(session.homeSlot)
		if (ItemStack.areItemsAndComponentsEqual(atHome, session.homeStack) && atHome.count == session.homeStack.count) {
			return session.homeSlot
		}
		if (session.homeStack.isEmpty) {
			for (i in 9..35) {
				if (player.inventory.getStack(i).isEmpty && !isForeignHome(session.owner, i)) return i
			}
		}
		return -1
	}

	private fun SafeContext.tryRestore(session: Session) {
		if (!verify(session)) return
		val target = restoreSlot(session)
		if (target == -1) {
			sessions.remove(session)
			return
		}
		if (player.inventory.getStack(session.hotbarSlot).isEmpty && session.homeStack.isEmpty) {
			sessions.remove(session)
			return
		}
		if (!canClick()) return
		if (HotbarManager.activeSlot == session.hotbarSlot) return
		if (performSwapClick(target, session.hotbarSlot)) sessions.remove(session)
	}

	private fun SafeContext.performSwapClick(invSlot: Int, hotbarSlot: Int): Boolean {
		val syncId = player.playerScreenHandler.syncId
		interaction.clickSlot(syncId, invSlot, hotbarSlot, SlotActionType.SWAP, player)
		PacketLimitHandler.sentPackets(1, PacketType.Inventory)
		with(InventoryManager) { clickSent() }
		return true
	}
}
