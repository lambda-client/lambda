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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.numeric.intSetting
import com.lambda.gui.core.observe
import com.lambda.gui.hud.HudText
import com.lambda.module.HudModule
import com.lambda.module.ModuleRegistry
import com.lambda.module.ModuleTag

@Suppress("unused")
object ModuleList : HudModule(
    name = "ModuleList",
    tag = ModuleTag.HUD,
) {
	val onlyBound by boolSetting("Only Bound", false, "Only displays modules with a keybind")
	val showKeybind by boolSetting("Show Keybind", true, "Display keybind next to a module")
	val animate by boolSetting("Animate", true, "Smoothly animate modules entering and leaving the list")
	val animationDuration by intSetting("Animation Duration", 180, 40..600, 10, "Duration of the module list animation", "ms") { animate }

    init {
        drawSetting.value = false
    }

	@Composable
	override fun Content() {
		val showKeybind by observe { showKeybind }
		val animated by observe { animate }
		val duration by observe { animationDuration }
		val fromRight by observe { anchor.x >= 0.5f }
		val candidates = ModuleRegistry.modules.filter { !it.alwaysEnabled }

		Column {
			candidates.forEach { module ->
				key(module) {
					val visible by observe {
						val bind = module.keybind.takeIf { it.key != 0 || it.mouse != -1 }
						module.isEnabled && module.draw && (bind != null || !onlyBound)
					}
					val bind by observe { module.keybind.takeIf { it.key != 0 || it.mouse != -1 } }

					if (animated) {
						val slideOffset: (Int) -> Int = { width -> if (fromRight) width / 2 else -width / 2 }
						AnimatedVisibility(
							visible = visible,
							enter = fadeIn(tween(duration)) +
								expandVertically(tween(duration)) +
								slideInHorizontally(tween(duration), slideOffset),
							exit = fadeOut(tween(duration)) +
								shrinkVertically(tween(duration)) +
								slideOutHorizontally(tween(duration), slideOffset)
						) {
							ModuleRow(module.name, bind, showKeybind)
						}
					} else if (visible) {
						ModuleRow(module.name, bind, showKeybind)
					}
				}
			}
        }
    }

	@Composable
	private fun ModuleRow(name: String, bind: Bind?, showKeybind: Boolean) {
		Row {
			HudText(name)
			if (showKeybind) {
				HudText(
					" [${(bind ?: Bind.EMPTY).name}]",
					color =
						if (bind != null) Color.Green
						else Color.Red
				)
			}
		}
	}
}
