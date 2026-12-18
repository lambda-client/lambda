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

import com.lambda.Lambda.mc
import com.lambda.config.Config
import com.lambda.config.ConfigBlock
import com.lambda.config.settings.collections.setSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.interaction.handler.handlers.AngerHandler
import com.lambda.util.EntityUtils.blockEntityMap
import com.lambda.util.EntityUtils.bossEntityMap
import com.lambda.util.EntityUtils.decorationEntityMap
import com.lambda.util.EntityUtils.miscEntityMap
import com.lambda.util.EntityUtils.mobEntityMap
import com.lambda.util.EntityUtils.passiveEntityMap
import com.lambda.util.EntityUtils.playerEntityMap
import com.lambda.util.EntityUtils.projectileEntityMap
import com.lambda.util.EntityUtils.vehicleEntityMap
import net.minecraft.block.entity.BlockEntity
import net.minecraft.entity.Entity
import net.minecraft.entity.ItemEntity
import net.minecraft.entity.SpawnGroup

class EntitySelectionSettings(override val c: Config) : ConfigBlock, EntitySelectionConfig {
	override val self by c.boolSetting("Self", true, "Render own player in third person")
	override val enablePlayerEntities by c.boolSetting("Enable Player Entities", true)
	override val playerEntities by c.setSetting("Player Entities", playerEntityMap.values.toSet(), playerEntityMap.values.toSet(), "Player entities to omit from rendering") { enablePlayerEntities }
	override val enableMobEntities by c.boolSetting("Enable Mob Entities", true)
	override val mobEntities by c.setSetting("Mob Entities", mobEntityMap.values.toSet(), mobEntityMap.values.toSet(), "Mob entities to omit from rendering") { enableMobEntities }
	override val enablePassiveEntities by c.boolSetting("Enable Passive Entities", false)
	override val passiveEntities by c.setSetting("Passive Entities", emptySet(), passiveEntityMap.values.toSet(), "Passive entities to omit from rendering") { enablePassiveEntities }
	override val onlyAngryNeutrals by c.boolSetting("Only Angry Neutrals", false, "Only select neutral mobs like endermen, zombified piglins and iron golems once they are after you")
	override val enableVehicleEntities by c.boolSetting("Enable Vehicle Entities", false)
	override val vehicleEntities by c.setSetting("Vehicle Entities", emptySet(), vehicleEntityMap.values.toSet(), "Vehicle entities to omit from rendering") { enableVehicleEntities }
	override val enableProjectileEntities by c.boolSetting("Enable Projectile Entities", false)
	override val projectileEntities by c.setSetting("Projectile Entities", emptySet(), projectileEntityMap.values.toSet(), "Projectile entities to omit from rendering") { enableProjectileEntities }
	override val enableBossEntities by c.boolSetting("Enable Boss Entities", true)
	override val bossEntities by c.setSetting("Boss Entities", bossEntityMap.values.toSet(), bossEntityMap.values.toSet(), "Boss entities to omit from rendering") { enableBossEntities }
	override val enableDecorationEntities by c.boolSetting("Enable Decoration Entities", false)
	override val decorationEntities by c.setSetting("Decoration Entities", emptySet(), decorationEntityMap.values.toSet(), "Decoration entities to omit from rendering") { enableDecorationEntities }
	override val enableBlockEntities by c.boolSetting("Enable Block Entities", false)
	override val blockEntities by c.setSetting("Block Entities", emptySet(), blockEntityMap.values.toSet(), "Block entities to omit from rendering") { enableBlockEntities }
	override val enableMiscEntities by c.boolSetting("Enable Misc Entities", true)
	override val miscEntities by c.setSetting("Misc Entities", setOfNotNull(miscEntityMap[ItemEntity::class.simpleName]), miscEntityMap.values.toSet(), "Miscellaneous entities to omit from rendering") { enableMiscEntities }

	fun isSelected(entity: Entity): Boolean {
		val name = entity::class.simpleName
		return if (entity == mc.player) self
		else if (onlyAngryNeutrals && AngerHandler.isCalm(entity)) false
		else when (entity.type.spawnGroup) {
			SpawnGroup.MISC ->
				(enableMiscEntities && miscEntityMap[name] in miscEntities) ||
						(enablePlayerEntities && playerEntityMap[name] in playerEntities) ||
						(enableProjectileEntities && projectileEntityMap[name] in projectileEntities) ||
						(enableVehicleEntities && vehicleEntityMap[name] in vehicleEntities) ||
						(enableDecorationEntities && decorationEntityMap[name] in decorationEntities) ||
						(enablePassiveEntities && passiveEntityMap[name] in passiveEntities) ||
						(enableMobEntities && mobEntityMap[name] in mobEntities) ||
						(enableBossEntities && bossEntityMap[name] in bossEntities)
			SpawnGroup.WATER_AMBIENT,
			SpawnGroup.WATER_CREATURE,
			SpawnGroup.AMBIENT,
			SpawnGroup.AXOLOTLS,
			SpawnGroup.CREATURE,
			SpawnGroup.UNDERGROUND_WATER_CREATURE -> (enablePassiveEntities && passiveEntityMap[name] in passiveEntities)
			SpawnGroup.MONSTER ->
				(enableMobEntities && mobEntityMap[name] in mobEntities) ||
						(enableBossEntities && bossEntityMap[name] in bossEntities)
		}
	}

	fun isSelected(blockEntity: BlockEntity) =
		(enableBlockEntities && blockEntityMap[blockEntity.javaClass.simpleName] in blockEntities)
}