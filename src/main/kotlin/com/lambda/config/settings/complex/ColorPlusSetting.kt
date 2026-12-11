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

package com.lambda.config.settings.complex

import androidx.compose.runtime.Composable
import com.lambda.config.Config
import com.lambda.config.entries.ConfigEntryDsl
import com.lambda.config.entries.Setting
import com.lambda.config.entries.SettingEntryLayer
import com.lambda.gui.settings.ColorPlusPicker
import java.awt.Color

@ConfigEntryDsl
fun Config.colorPlusSetting(
	name: String,
	defaultValue: ColorPlus,
	description: String = "",
	visibility: () -> Boolean = { true }
) = setting(name) { layer -> ColorPlusSetting(name, description, this, layer, visibility, defaultValue) }

class ColorPlusSetting(
	name: String,
	description: String,
	config: Config,
	layer: SettingEntryLayer<ColorPlusSetting, ColorPlus>,
	visibility: () -> Boolean,
	defaultValue: ColorPlus
) : Setting<ColorPlus>(name, description, defaultValue, layer, config, visibility) {
	@Composable
	override fun Gui() = ColorPlusPicker(this)
}

data class ColorPlus(
	val color: Color,
	val rainbow: Boolean = false,
	val speed: Float = 0.25f,
	val angle: Float = 60f,
	val size: Float = 60f,
	val offset: Float = 0f,
	val saturation: Float = 0.7f,
	val brightness: Float = 1f,
)
