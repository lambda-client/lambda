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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.gui.component.EntityModel
import com.lambda.gui.core.observe
import com.lambda.gui.core.observeSafe
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import com.lambda.module.modules.render.Nametags

@Suppress("unused")
object PlayerModel : HudModule(
	name = "PlayerModel",
	description = "Shows your player as it looks in your inventory",
	tag = ModuleTag.HUD,
) {
	private val WIDTH = 49.dp
	private val HEIGHT = 70.dp

	private val clip by boolSetting("Clip", false, "Cut the model off at the edges of its box")

	private val headRotation by boolSetting("Head Rotation", true, "Turn the model's head the way you are looking")

	override val clipsContent get() = clip

	@Composable
	override fun Content() {
		val shown by observeSafe({ a, b -> a === b }) { player }
		val clipped by observe { clip }
		val turnsHead by observe { headRotation }
		val nametag by observe { Nametags.showsOnHudModel }
		val entity = shown
			?: run {
				Spacer(Modifier.size(WIDTH, HEIGHT))
				return
			}
		Box {
			EntityModel(entity, WIDTH, HEIGHT, clipped = clipped, headRotation = turnsHead)
			if (nametag) {
				Box(Modifier.matchParentSize()) { Nametags.ModelNametag(entity, WIDTH, HEIGHT) }
			}
		}
	}
}
