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

package com.lambda.pathing.physics.live

import com.lambda.pathing.physics.EntityBodies
import com.lambda.pathing.physics.EntityBody
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.client.world.ClientWorld
import net.minecraft.entity.Entity
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.decoration.ArmorStandEntity
import net.minecraft.entity.passive.BatEntity
import net.minecraft.scoreboard.AbstractTeam

fun entityBodiesAround(world: ClientWorld, player: ClientPlayerEntity): EntityBodies =
	pushingEntities(world, player).let { if (it.isEmpty()) EntityBodies.NONE else EntityBodies(it) }

fun pushingEntities(world: ClientWorld, player: ClientPlayerEntity): Array<EntityBody> {
	if (player.isSpectator || player.hasPassengers() || player.noClip) return NO_BODIES
	val bodies = ArrayList<EntityBody>()
	var first = true
	world.entityList.forEach { entity ->
		if (entity === player) first = false
		else if (pushes(entity, player)) bodies += EntityBody(entity.x, entity.z, entity.boundingBox, first)
	}
	return if (bodies.isEmpty()) NO_BODIES else bodies.toTypedArray()
}

private fun pushes(entity: Entity, player: ClientPlayerEntity): Boolean =
	entity is LivingEntity && entity !is ArmorStandEntity && entity !is BatEntity && entity.isAlive && !entity.hasVehicle() &&
			!entity.noClip && !player.isConnectedThroughVehicle(entity) && teamsCollide(entity, player)

private fun teamsCollide(entity: Entity, player: ClientPlayerEntity): Boolean {
	val team = entity.scoreboardTeam
	val rule = team?.collisionRule ?: AbstractTeam.CollisionRule.ALWAYS
	if (rule == AbstractTeam.CollisionRule.NEVER) return false
	val playerTeam = player.scoreboardTeam
	val playerRule = playerTeam?.collisionRule ?: AbstractTeam.CollisionRule.ALWAYS
	if (playerRule == AbstractTeam.CollisionRule.NEVER) return false
	val same = team != null && team.isEqual(playerTeam)
	if ((rule == AbstractTeam.CollisionRule.PUSH_OWN_TEAM || playerRule == AbstractTeam.CollisionRule.PUSH_OWN_TEAM) && same) return false
	return rule != AbstractTeam.CollisionRule.PUSH_OTHER_TEAMS && playerRule != AbstractTeam.CollisionRule.PUSH_OTHER_TEAMS || same
}

private val NO_BODIES = emptyArray<EntityBody>()
