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
