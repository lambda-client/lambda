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
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.gui.LambdaGui
import java.awt.Color

class ScreenLineSettings(override val c: Config) : LineConfig, ConfigBlock {
	override val color by c.colorSetting("Color", Color.WHITE, "The color of the line")
	val widthSetting by c.floatSetting("Width", 0.5f, 0.025f..5f, 0.025f, "The width of the line. 0.5 is one pixel at 1080p")
	override val width get() = -LambdaGui.screenFraction(widthSetting.dp)
}
