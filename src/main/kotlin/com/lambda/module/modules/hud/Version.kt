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
import com.lambda.Lambda
import com.lambda.gui.hud.HudText
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag

@Suppress("unused")
object Version : HudModule(
	name = "Version",
	description = "Shows the version of Lambda you are running",
	tag = ModuleTag.HUD,
	enabledByDefault = true,
	defaultAnchorX = 0.005f,
	defaultAnchorY = 0.0525f,
) {
	@Composable
	override fun Content() {
		HudText("${Lambda.MOD_ID}-${Lambda.VERSION}")
	}
}
