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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.gui.core.observeSafe
import com.lambda.gui.hud.HudText
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import kotlin.math.roundToInt

@Suppress("unused")
object Facing : HudModule(
	name = "Facing",
	description = "Shows the compass direction you face",
	tag = ModuleTag.HUD,
) {
	private const val SECTOR = 45f

	private enum class Heading(val displayName: String, val axes: String) {
		South("South", "+Z"),
		SouthWest("South West", "-X +Z"),
		West("West", "-X"),
		NorthWest("North West", "-X -Z"),
		North("North", "-Z"),
		NorthEast("North East", "+X -Z"),
		East("East", "+X"),
		SouthEast("South East", "+X +Z"),
	}

	private val showAxes by boolSetting("Show Axes", true, "Add the axes you move along by walking that way, such as +X -Z for North East")

	@Composable
	override fun Content() {
		val text by
			observeSafe {
				val heading = Heading.entries[Math.floorMod((player.yaw / SECTOR).roundToInt(), Heading.entries.size)]
				if (showAxes) "${heading.displayName} (${heading.axes})"
				else heading.displayName
			}
		text?.let { HudText(it) }
	}
}
