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

import com.lambda.gui.clickgui.ClickGuiState.developerMode
import com.lambda.module.ModuleTag.Companion.DEBUG
import com.lambda.module.ModuleTag.Companion.HUD

object ModuleTagRegistry {
	val tags = mutableListOf<ModuleTag>()

	val canShowInClickGui: List<ModuleTag>
		get() {
			val all = tags - HUD
			return if (developerMode) all
			else all - DEBUG
		}

	val shownInClickGui: List<ModuleTag>
		get() {
			val all = (tags - HUD).filter(ModuleTag::showInClickGui)
			return if (developerMode) all
			else all - DEBUG
		}
}