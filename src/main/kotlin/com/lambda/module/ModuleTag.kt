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

package com.lambda.module

import com.lambda.config.Config
import com.lambda.config.categories.ModuleTagCategory
import com.lambda.config.settings.comparable.boolSetting

/**
 * The [ModuleTag] class represents a tag, that can be associated in any cardinality with a [java.lang.Module].
 *
 * Tags are used to categorize and organize modules, making them easier to find.
 * They can be custom created as per the user's needs.
 *
 * Additionally, [ModuleTag] can be used to create groups of tags, which can be useful for creating new GUI windows.
 *
 * The companion object provides a set of predefined `ModuleTag` instances for common categories like "Combat",
 * "Movement", "Render", etc.
 *
 * @param name The name of the tag.
 */
class ModuleTag(name: String) : Config(
    name = name,
    configCategory = ModuleTagCategory
) {
    var showInClickGui by boolSetting("Show In Click GUI", true, "Shows the category and its associated modules (as long as they have Show In Click GUI enabled too) in the Click GUI") { false }
	var collapsed by boolSetting("Collapsed", false, "Hides the modules of the category in the Click GUI") { false }

    init { ModuleTagRegistry.tags.add(this) }

    companion object {
        val COMBAT = ModuleTag("Combat")
        val MOVEMENT = ModuleTag("Movement")
        val RENDER = ModuleTag("Render")
        val PLAYER = ModuleTag("Player")
        val WORLD = ModuleTag("World")
        val CHAT = ModuleTag("Chat")
        val CLIENT = ModuleTag("Client")
        val NETWORK = ModuleTag("Network")
        val DEBUG = ModuleTag("Debug")
        val HUD = ModuleTag("Hud")
    }
}