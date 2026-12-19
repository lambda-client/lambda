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

package com.lambda.module.modules.movement.elytrafly

import com.lambda.config.ConfigBlock
import com.lambda.context.Automated
import com.lambda.context.SafeContext
import com.lambda.event.Muteable
import com.lambda.event.OwnerPriority
import com.lambda.interaction.handler.handlers.FakeFlyHandler
import com.lambda.module.modules.movement.elytrafly.ElytraFly.FlyMode
import com.lambda.module.modules.movement.elytrafly.ElytraFly.fakeFly
import com.lambda.threading.runSafe
import net.minecraft.entity.Entity

abstract class ElytraFlyMode(
	val flyMode: FlyMode
) : Muteable, OwnerPriority by ElytraFly, Automated by ElytraFly, ConfigBlock {
	override val isMuted get() = !isEnabled
	val isEnabled get() = ElytraFly.isEnabled && ElytraFly.mode == flyMode

	val onEnableListeners = mutableListOf<SafeContext.() -> Unit>()
	val onDisableListeners = mutableListOf<SafeContext.() -> Unit>()
	val onFlagListeners = mutableListOf<SafeContext.() -> Unit>()

	init {
		onDisableListeners.add { with(FakeFlyHandler) { end() } }
	}

	protected fun onEnable(callback: SafeContext.() -> Unit) { onEnableListeners.add(callback) }
	protected fun onDisable(callback: SafeContext.() -> Unit) { onDisableListeners.add(callback) }

	protected fun onFlag(callback: SafeContext.() -> Unit) { onFlagListeners.add(callback) }

	fun SafeContext.startGlide() {
		if (fakeFly) with(FakeFlyHandler) { request() }
		else startFly()
	}

	fun SafeContext.startFly() {
		player.setFlag(Entity.GLIDING_FLAG_INDEX, true)
		startFlyPacket()
	}

	protected open fun SafeContext.startFlyPacket() = with(FakeFlyHandler) { sendGlideStart() }

	open fun isGliding() =
		runSafe { player.getFlag(Entity.GLIDING_FLAG_INDEX) || (fakeFly && FakeFlyHandler.fakeGliding) } == true

	open fun pausingMovement() = false
}
