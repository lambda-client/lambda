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
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.gui.core.observe
import com.lambda.gui.hud.HudText
import com.lambda.interaction.handler.handlers.ServerTpsHandler
import com.lambda.interaction.handler.handlers.ServerTpsHandler.recentData
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import com.lambda.util.FormattingUtils.format

@Suppress("unused")
object Tps : HudModule(
	name = "TPS",
	description = "Display the server's tick rate",
	tag = ModuleTag.HUD,
) {
	private val format by enumSetting("Tick format", ServerTpsHandler.TickFormat.Tps)

	@Composable
	override fun Content() {
		val format by observe { format }
		val data by observe { recentData(format).toList() }
		val missing = "No ${format.displayName} data yet"
		val average = data.average().toFloat()
		HudText(
			if (data.isEmpty()) missing
			else "${format.displayName}: ${average.format()}${format.unit}"
		)
	}
}
