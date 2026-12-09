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

package com.lambda.module.modules.hud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import com.lambda.config.Tab
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.context.SafeContext
import com.lambda.gui.core.observe
import com.lambda.gui.hud.HudConfig
import com.lambda.gui.hud.HudText
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.NamedEnum
import com.lambda.util.math.toCompose
import net.minecraft.entity.Entity
import net.minecraft.entity.ItemEntity
import net.minecraft.entity.SpawnGroup
import net.minecraft.entity.mob.AmbientEntity
import net.minecraft.entity.mob.HostileEntity
import net.minecraft.entity.mob.WaterCreatureEntity
import net.minecraft.entity.passive.PassiveEntity
import net.minecraft.entity.player.PlayerEntity
import kotlin.random.Random

@Suppress("unused")
object EntityList : HudModule(
	name = "EntityList",
	description = "Displays nearby players, item drops, mobs, and other entities",
	tag = ModuleTag.HUD
) {
	private const val GENERAL_TAB = "General"
	private const val FILTER_TAB = "Filters"
	private const val ORDER_TAB = "Order"
	private const val COUNT_ALPHA = 0.65f

	@Tab(GENERAL_TAB) private val showCount by boolSetting("Show Count", true, "Shows the number of entities or stacked items (e.g. x3)")
	@Tab(GENERAL_TAB) private val maxEntries by intSetting("Max Entries", 15, 1..50, 1, "Maximum number of rows to display")
	@Tab(GENERAL_TAB) private val rowSpacing by floatSetting("Row Spacing", 1f, 0f..8f, 0.5f, "Vertical spacing between rows")

	@Tab(FILTER_TAB) private val showPlayers by boolSetting("Players", true, "Include players")
	@Tab(FILTER_TAB) private val excludeSelf by boolSetting("Exclude Self", true, "Do not include yourself in the list") { showPlayers }
	@Tab(FILTER_TAB) private val showItems by boolSetting("Items / Drops", true, "Include dropped items")
	@Tab(FILTER_TAB) private val showHostile by boolSetting("Hostile Mobs", true, "Include hostile mobs")
	@Tab(FILTER_TAB) private val showPassive by boolSetting("Passive Mobs", true, "Include passive and neutral mobs")
	@Tab(FILTER_TAB) private val showOther by boolSetting("Other Entities", false, "Include other entities (crystals, boats, minecarts, projectiles, etc.)")

	@Tab(ORDER_TAB) private val orderMode by enumSetting("Order Mode", OrderMode.Custom, "How to sort the entity list")
	@Tab(ORDER_TAB) private val playersPriority by intSetting("Players Priority", 1, 1..5, 1, "Lower number appears first") { orderMode == OrderMode.Custom }
	@Tab(ORDER_TAB) private val itemsPriority by intSetting("Items Priority", 2, 1..5, 1, "Lower number appears first") { orderMode == OrderMode.Custom }
	@Tab(ORDER_TAB) private val hostilePriority by intSetting("Hostile Priority", 3, 1..5, 1, "Lower number appears first") { orderMode == OrderMode.Custom }
	@Tab(ORDER_TAB) private val passivePriority by intSetting("Passive Priority", 4, 1..5, 1, "Lower number appears first") { orderMode == OrderMode.Custom }
	@Tab(ORDER_TAB) private val otherPriority by intSetting("Other Priority", 5, 1..5, 1, "Lower number appears first") { orderMode == OrderMode.Custom }

	private val randomSeed = Random.nextInt()

	private enum class OrderMode(override val displayName: String) : NamedEnum {
		Custom("Custom Priority"),
		Random("Random"),
		Count("Count"),
		Alphabetical("Alphabetical")
	}

	private enum class EntityCategory {
		Player,
		Item,
		Hostile,
		Passive,
		Other;

		fun priority(): Int = when (this) {
			Player -> playersPriority
			Item -> itemsPriority
			Hostile -> hostilePriority
			Passive -> passivePriority
			Other -> otherPriority
		}
	}

	private data class EntityEntry(
		val category: EntityCategory,
		val name: String,
		val count: Int
	)

	@Composable
	override fun Content() {
		val entries by observe { runSafe { collectEntries() } ?: placeholders() }
		val counts by observe { showCount }
		val spacing by observe { rowSpacing.dp }
		val mutedColor by observe { HudConfig.textColor.toCompose().run { copy(alpha = alpha * COUNT_ALPHA) } }

		Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
			entries.forEach { entry ->
				Row {
					HudText(entry.name)
					if (counts && entry.count > 1) {
						HudText(" x${entry.count}", color = mutedColor)
					}
				}
			}
		}
	}

	private fun SafeContext.collectEntries(): List<EntityEntry> {
		val counts = LinkedHashMap<Pair<EntityCategory, String>, Int>()

		for (entity in world.entities) {
			val category = classify(entity) ?: continue
			if (!isCategoryEnabled(category)) continue
			if (category == EntityCategory.Player && excludeSelf && entity == player) continue

			val name = when (entity) {
				is PlayerEntity -> entity.name.string
				is ItemEntity -> entity.stack.name.string
				else -> entity.type.name.string
			}
			val amount = if (entity is ItemEntity) entity.stack.count else 1
			val key = category to name
			counts[key] = (counts[key] ?: 0) + amount
		}

		val list = counts.map { (key, count) -> EntityEntry(key.first, key.second, count) }

		val sorted = when (orderMode) {
			OrderMode.Custom -> list.sortedWith(
				compareBy<EntityEntry> { it.category.priority() }
					.thenByDescending { it.count }
					.thenBy { it.name.lowercase() }
			)
			OrderMode.Random -> list.sortedBy { entry ->
				(entry.category.ordinal * 31 + entry.name.hashCode()) xor randomSeed
			}
			OrderMode.Count -> list.sortedWith(
				compareByDescending<EntityEntry> { it.count }
					.thenBy { it.name.lowercase() }
			)
			OrderMode.Alphabetical -> list.sortedBy { it.name.lowercase() }
		}

		return sorted.take(maxEntries)
	}

	private fun classify(entity: Entity): EntityCategory? = when {
		entity is PlayerEntity -> EntityCategory.Player
		entity is ItemEntity -> EntityCategory.Item
		entity is HostileEntity || entity.type.spawnGroup == SpawnGroup.MONSTER -> EntityCategory.Hostile
		entity is PassiveEntity || entity is WaterCreatureEntity || entity is AmbientEntity -> EntityCategory.Passive
		else -> EntityCategory.Other
	}

	private fun isCategoryEnabled(category: EntityCategory): Boolean = when (category) {
		EntityCategory.Player -> showPlayers
		EntityCategory.Item -> showItems
		EntityCategory.Hostile -> showHostile
		EntityCategory.Passive -> showPassive
		EntityCategory.Other -> showOther
	}

	private fun placeholders(): List<EntityEntry> = listOf(
		EntityEntry(EntityCategory.Player, "Player", 1),
		EntityEntry(EntityCategory.Item, "Diamond", 4),
		EntityEntry(EntityCategory.Hostile, "Zombie", 2)
	)
}
