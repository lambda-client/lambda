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

import androidx.compose.ui.unit.dp
import com.lambda.config.Config
import com.lambda.config.ConfigBlock
import com.lambda.config.Group
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.intSetting
import java.awt.Color

class ScreenLineSettings(override val c: Config) : ConfigBlock {
	companion object {
		private const val COLOR_GROUP = "Color"
		private const val WIDTH_STEP = 0.025f
	}

	val widthSetting by c.intSetting("Width", 20, 1..100, 1, "The width of the line")
	val width get() = (widthSetting * WIDTH_STEP).dp

	@Group(COLOR_GROUP) val startColor by c.colorSetting("Start Color", Color.WHITE, "The color at the start of the line")
	@Group(COLOR_GROUP) val endColor by c.colorSetting("End Color", Color.WHITE, "The color at the end of the line")
}
