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

package com.lambda.config.blocks

import com.lambda.config.Config
import com.lambda.config.ConfigBlock
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.context.SafeContext
import com.lambda.interaction.handler.handlers.AngerHandler
import com.lambda.interaction.handler.handlers.AngerHandler.isNeutral
import com.lambda.interaction.handler.handlers.FriendHandler.isFriend
import com.lambda.util.EntityUtils.EntityGroup
import com.lambda.util.EntityUtils.entityGroup
import com.lambda.util.extension.blockColor
import com.lambda.util.extension.entityColor
import com.lambda.util.math.dist
import com.lambda.util.math.lerp
import net.minecraft.block.entity.BlockEntity
import net.minecraft.client.network.OtherClientPlayerEntity
import net.minecraft.entity.Entity
import net.minecraft.entity.player.PlayerEntity
import java.awt.Color

class EntityColorSettings(override val c: Config) : ConfigBlock, EntityColorsConfig {
	override val useNaturalColors by c.boolSetting("Use Natural Colors", false, "Uses an average color from the entities texture")
	override val playerColor by c.colorSetting("Player Color", Color(255, 50, 50)) { !useNaturalColors }
	override val playerDistanceGradient by c.boolSetting("Player Distance Gradient", true)
	override val playerDistanceColorFar by c.colorSetting("Player Far Color", Color.GREEN) { playerDistanceGradient }
	override val playerDistanceColorClose by c.colorSetting("Player Close Color", Color.RED) { playerDistanceGradient }
	override val separateFriendColor by c.boolSetting("Separate Friend Color", true) { useNaturalColors }
	override val friendColor by c.colorSetting("Friend Color", Color(0, 255, 255)) { !useNaturalColors || separateFriendColor }
	override val mobColor by c.colorSetting("Mob Color", Color(255, 70, 50)) { !useNaturalColors }
	override val passiveColor by c.colorSetting("Passive Color", Color(0, 255, 0)) { !useNaturalColors }
	override val separateAngerColors by c.boolSetting("Separate Anger Colors", true, "Colors neutral mobs like endermen, zombified piglins and iron golems by whether they are after you")
	override val angryColor by c.colorSetting("Angry Color", Color(255, 0, 0), "Neutral mobs that are after you") { separateAngerColors }
	override val calmColor by c.colorSetting("Calm Color", Color(255, 200, 0), "Neutral mobs that leave you alone") { separateAngerColors }
	override val vehicleColor by c.colorSetting("Vehicle Color", Color(200, 150, 100)) { !useNaturalColors }
	override val projectileColor by c.colorSetting("Projectile Color", Color(200, 200, 200)) { !useNaturalColors }
	override val bossColor by c.colorSetting("Boss Color", Color(255, 100, 0)) { !useNaturalColors }
	override val decorationColor by c.colorSetting("Decoration Color", Color(100, 100, 255)) { !useNaturalColors }
	override val blockColor by c.colorSetting("Block Color", Color(200, 200, 200)) { !useNaturalColors }
	override val miscColor by c.colorSetting("Misc Color", Color(255, 0, 255)) { !useNaturalColors }

	context(safeContext: SafeContext)
	fun getColor(entity: Entity): Color {
		val group = entity.entityGroup
		return if (useNaturalColors && !hasSpecialCase(entity, group)) entityColor(entity)
		else if (separateAngerColors && entity.isNeutral) if (AngerHandler.isCalm(entity)) calmColor else angryColor
		else when (group) {
			EntityGroup.Player ->
				when {
					entity is PlayerEntity && entity.isFriend && separateFriendColor -> friendColor
					else ->
						if (playerDistanceGradient)
							lerp(
								entity.dist(safeContext.player) / 60.0,
								playerDistanceColorClose,
								playerDistanceColorFar
							)
						else playerColor
				}
			EntityGroup.Mob -> mobColor
			EntityGroup.Passive -> passiveColor
			EntityGroup.Vehicle -> vehicleColor
			EntityGroup.Projectile -> projectileColor
			EntityGroup.Boss -> bossColor
			EntityGroup.Decoration -> decorationColor
			else -> miscColor
		}
	}

	context(safeContext: SafeContext)
	fun getColor(blockEntity: BlockEntity): Color =
		if (useNaturalColors) safeContext.blockColor(blockEntity.cachedState, blockEntity.pos)
		else blockColor

	private fun hasSpecialCase(entity: Entity, group: EntityGroup) =
		(separateAngerColors && entity.isNeutral) || group == EntityGroup.Player &&
				((entity is OtherClientPlayerEntity && entity.isFriend && separateFriendColor) || playerDistanceGradient)
}