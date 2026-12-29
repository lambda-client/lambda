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
import com.lambda.config.blocks.FormatterSettings
import com.lambda.config.editSetting
import com.lambda.config.withEdits
import com.lambda.gui.core.observe
import com.lambda.gui.core.observeSafe
import com.lambda.gui.hud.HudPlaceholder
import com.lambda.gui.hud.HudText
import com.lambda.interaction.manager.managers.rotating.Rotation.Companion.rotation
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import com.lambda.util.FormattingUtils.format
import com.lambda.util.math.Vec2d
import net.minecraft.util.math.MathHelper
import net.minecraft.util.math.Vec2f

@Suppress("unused")
object Rotation : HudModule(
	name = "Rotation",
	description = "Show your rotation",
	tag = ModuleTag.HUD,
) {
	private val formatter by configBlock(FormatterSettings(this))
		.withEdits {
			::timeFormat.editSetting { hide() }
		}

	@Composable
	override fun Content() {
		val rotation by
			observeSafe {
				val playerRot = player.rotation
				Vec2d(MathHelper.wrapDegrees(playerRot.yaw), playerRot.pitch).format(formatter)
			}
		val placeholder by observe { Vec2f.ZERO.format(formatter) }
		rotation?.let { HudText(it) }
			?: HudPlaceholder(placeholder)
	}
}
