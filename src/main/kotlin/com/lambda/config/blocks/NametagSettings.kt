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
import com.lambda.config.Group
import com.lambda.config.Tab
import com.lambda.config.editSetting
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import java.awt.Color

class NametagSettings(override val c: Config) : NametagConfig, ConfigBlock {
	companion object {
		private const val GENERAL_TAB = "General"
		private const val TEXT_TAB = "Text"
		private const val BACKGROUND_TAB = "Background"
		private const val FRIEND_GROUP = "Friends"
		private const val OTHER_GROUP = "Others"
	}

	@Tab(GENERAL_TAB) override val textSize by c.floatSetting("Text Size", 10f, 3f..24f, 0.5f)
	@Tab(GENERAL_TAB) override val itemSize by c.floatSetting("Item Size", 16f, 4f..32f, 0.5f)
	@Tab(GENERAL_TAB) override val yOffset by c.doubleSetting("Y Offset", 0.2, 0.0..1.0, 0.01)
	@Tab(GENERAL_TAB) override val textSpacing by c.intSetting("Text Spacing", 3, 0..10, 1)
	@Tab(GENERAL_TAB) override val health by c.boolSetting("Health", true)
	@Tab(GENERAL_TAB) override val healthDecimals by c.intSetting("Health Decimals", 1, 0..3, 1) { health }
	@Tab(GENERAL_TAB) override val ping by c.boolSetting("Ping", true)
	@Tab(GENERAL_TAB) override val gear by c.boolSetting("Gear", true)
	@Tab(GENERAL_TAB) override val mainItem by c.boolSetting("Main Item", true) { gear }
	@Tab(GENERAL_TAB) override val offhandItem by c.boolSetting("Offhand Item", true) { gear }
	@Tab(GENERAL_TAB) override val enchantments by c.boolSetting("Enchantments", true) { gear }
	@Tab(GENERAL_TAB) override val itemName by c.boolSetting("Item Name", true)
	@Tab(GENERAL_TAB) override val itemNameScale by c.floatSetting("Item Name Scale", 0.7f, 0.1f..1.0f, 0.01f) { itemName }
	@Tab(GENERAL_TAB) override val armorOffset by c.floatSetting("Armor Offset", 0f, -4f..8f, 0.5f) { gear }
	@Tab(GENERAL_TAB) override val armorSpacing by c.floatSetting("Armor Spacing", 0f, 0f..8f, 0.5f) { gear }
	@Tab(GENERAL_TAB) override val durabilityMode by c.enumSetting("Durability Mode", NametagConfig.DurabilityMode.Bar) { gear }
	@Tab(GENERAL_TAB) override val distanceScaling by c.boolSetting("Distance Scaling", true, "Shrinks nametags the further away they are")
	@Tab(GENERAL_TAB) override val scalingAmount by c.floatSetting("Scaling Amount", 0.15f, 0.01f..0.3f, 0.01f, "How quickly nametags shrink as they get further away") { distanceScaling }

	@Tab(TEXT_TAB) @Group(FRIEND_GROUP) override val friendTextConfig by c.configBlock(ScreenTextSettings(c))
		.withEdits(c) {
			hide(::sizeSetting, ::outlineEnabled, ::outlineColor, ::outlineWidth, ::glowEnabled, ::glowColor, ::glowRadius)
			::textColor.editSetting { defaultValue(Color(0, 255, 255, 255)) }
		}
	@Tab(TEXT_TAB) @Group(OTHER_GROUP) override val otherTextConfig by c.configBlock(ScreenTextSettings(c))
		.withEdits(c) { hide(::sizeSetting, ::outlineEnabled, ::outlineColor, ::outlineWidth, ::glowEnabled, ::glowColor, ::glowRadius) }

	@Tab(BACKGROUND_TAB) override val background by c.boolSetting("Background", true)
	@Tab(BACKGROUND_TAB) override val backgroundColor by c.colorSetting("Background Color", Color(0, 0, 0, 60)) { background }
	@Tab(BACKGROUND_TAB) override val backgroundPadding by c.floatSetting("Background Padding", 1f, 0f..8f, 0.5f) { background }
}
