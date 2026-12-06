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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lambda.config.ClientConfig
import com.lambda.gui.core.observe
import com.lambda.gui.hud.HudConfig
import com.lambda.gui.hud.HudText
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import com.lambda.task.RootTask

@Suppress("unused")
object TaskFlow : HudModule(
    name = "TaskFlow",
    tag = ModuleTag.HUD,
) {
	private const val SPACES_PER_LEVEL = 4
	private val INDENT = 10.dp

	@Composable
	override fun Content() {
		val lines by
			observe {
				RootTask.taskTree(ClientConfig.showInvisibleTasks).lines().filter { it.isNotBlank() }
			}
		val scale by observe { HudConfig.scale }
		Column(horizontalAlignment = Alignment.Start) {
			lines.forEach { line ->
				val text = line.trimStart()
				val level = (line.length - text.length) / SPACES_PER_LEVEL
				HudText(text, Modifier.padding(start = INDENT * scale * level))
			}
		}
	}
}
