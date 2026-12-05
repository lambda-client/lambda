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
import com.llamalad7.mixinextras.injector.wrapoperation.Operation
import net.minecraft.entity.EntityPose
import net.minecraft.network.packet.s2c.play.EntityAttributesS2CPacket
import net.minecraft.network.packet.s2c.play.EntityTrackerUpdateS2CPacket

object OwnStateEcho {
	private val MOVEMENT_POSES = setOf(EntityPose.STANDING, EntityPose.CROUCHING, EntityPose.SWIMMING)

	@JvmStatic
	fun tracked(packet: EntityTrackerUpdateS2CPacket, original: Operation<Void>) {
		val player = mc.player
		if (player == null || !mc.isOnThread || packet.id() != player.id || !FlightPermissionHold.holds(player)) {
			original.call(packet)
			return
		}
		val sprinting = player.isSprinting
		val swimming = player.isSwimming
		val pose = player.pose
		original.call(packet)
		if (player.isSprinting != sprinting) player.isSprinting = sprinting
		if (player.isSwimming != swimming) player.isSwimming = swimming
		if (player.pose != pose && pose in MOVEMENT_POSES && player.pose in MOVEMENT_POSES) player.pose = pose
	}

	@JvmStatic
	fun attributes(packet: EntityAttributesS2CPacket, original: Operation<Void>) {
		original.call(packet)
		val player = mc.player ?: return
		if (!mc.isOnThread || packet.entityId != player.id || !FlightPermissionHold.holds(player)) return
		player.isSprinting = player.isSprinting
	}
}
