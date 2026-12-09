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

package com.lambda.module.modules.render

import com.lambda.config.settings.comparable.boolSetting
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import net.minecraft.client.gui.hud.ClientBossBar
import net.minecraft.entity.EntityType
import net.minecraft.text.Text
import java.util.IdentityHashMap

@Suppress("unused")
object BossStack : Module(
	name = "BossStack",
	description = "Stacks duplicate boss bars (such as Withers) into a single bar",
	tag = ModuleTag.RENDER
) {
	private val onlyWithers by boolSetting("Only Withers", false, "Only stack Wither boss bars instead of all duplicate boss bars")
	private val showCount by boolSetting("Show Count", true, "Displays the stacked count next to the boss bar name (e.g. Wither x3)")

	private val stackedCounts = IdentityHashMap<ClientBossBar, Int>()

	@JvmStatic
	fun stackBossBars(bossBars: Collection<ClientBossBar>): Collection<ClientBossBar> {
		stackedCounts.clear()
		if (isDisabled || bossBars.size <= 1) return bossBars

		val witherName = EntityType.WITHER.name.string
		val grouped = LinkedHashMap<String, ClientBossBar>()
		val result = ArrayList<ClientBossBar>(bossBars.size)

		for (bar in bossBars) {
			val name = bar.name.string
			if (onlyWithers && !name.equals(witherName, ignoreCase = true) && !name.contains("wither", ignoreCase = true)) {
				result.add(bar)
				continue
			}

			val existing = grouped[name]
			if (existing == null) {
				grouped[name] = bar
				stackedCounts[bar] = 1
				result.add(bar)
			} else {
				stackedCounts[existing] = (stackedCounts[existing] ?: 1) + 1
			}
		}

		return result
	}

	@JvmStatic
	fun formatBossBarName(bar: ClientBossBar, original: Text): Text {
		if (isDisabled || !showCount) return original
		val count = stackedCounts[bar] ?: 1
		return if (count > 1) original.copy().append(" x$count") else original
	}
}
