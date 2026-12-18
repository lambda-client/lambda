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
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.ColorPlus
import com.lambda.config.settings.complex.colorPlusSetting
import com.lambda.gui.theme.GuiFont
import com.lambda.util.NamedEnum
import java.awt.Color

class HudFontSettings(
	override val c: Config,
	private val inherited: () -> GuiFont,
	visibility: () -> Boolean = { true }
) : ConfigBlock {
	enum class Choice(override val displayName: String, val font: GuiFont?) : NamedEnum {
		Default("Default", null),
		Minecraft(GuiFont.Minecraft.displayName, GuiFont.Minecraft),
		FiraSans(GuiFont.FiraSans.displayName, GuiFont.FiraSans),
		System(GuiFont.System.displayName, GuiFont.System),
	}

	private val choice by c.enumSetting("Font", Choice.Default, "The font the text is written in. Default on an element is the font in HUD Settings, and Default in HUD Settings is the font of the interface", visibility)
	val font get() = choice.font ?: inherited()

	val color by c.colorPlusSetting("Text Color", ColorPlus(Color.WHITE), "Colour of the text. Rainbow runs every colour across it", visibility)
	val shadow by c.boolSetting("Text Shadow", true, "Draw a shadow under the text", visibility)
}
