package com.lambda.pathing.session

import com.lambda.Lambda.mc
import net.minecraft.client.network.ClientPlayerEntity

object FlightPermissionHold {
	@Volatile
	private var heldId = Int.MIN_VALUE

	@Volatile
	private var heldAge = Int.MIN_VALUE

	internal fun hold() {
		val player = mc.player ?: return
		heldId = player.id
		heldAge = player.age
	}

	@JvmStatic
	fun holds(player: ClientPlayerEntity): Boolean = player.id == heldId && player.age == heldAge
}
