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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.gui.component.ItemIcon
import com.lambda.gui.core.observe
import com.lambda.gui.core.observeStack
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import net.minecraft.item.ItemStack

@Suppress("unused")
object Inventory : HudModule(
	name = "Inventory",
	description = "Shows your inventory and hotbar, spaced as they are when your inventory is open",
	tag = ModuleTag.HUD,
) {
	private const val COLUMNS = 9
	private const val MAIN_ROWS = 3
	private val ICON_SIZE = 16.dp
	private val SLOT_GAP = 2.dp

	private val hotbar by boolSetting("Hotbar", true, "Show the hotbar row under the inventory")
	private val pixelPerfect by boolSetting("Pixel Perfect", false, "Draw items at the nearest whole multiple of their 16 pixels, as Minecraft draws them. Sharper, but the size then changes in steps")

	@Composable
	override fun Content() {
		val snapped by observe { pixelPerfect }
		val showsHotbar by observe { hotbar }

		Column(verticalArrangement = Arrangement.spacedBy(SLOT_GAP)) {
			repeat(MAIN_ROWS) { row -> SlotRow((row + 1) * COLUMNS, snapped) }
			if (showsHotbar) {
				Spacer(Modifier.height(SLOT_GAP))
				SlotRow(0, snapped)
			}
		}
	}

	@Composable
	private fun SlotRow(first: Int, snapped: Boolean) {
		Row(horizontalArrangement = Arrangement.spacedBy(SLOT_GAP)) {
			repeat(COLUMNS) { column -> Slot(first + column, snapped) }
		}
	}

	@Composable
	private fun Slot(index: Int, snapped: Boolean) {
		val stack by observeStack { runSafe { player.inventory.getStack(index) } ?: ItemStack.EMPTY }
		ItemIcon(stack, ICON_SIZE, snapped = snapped)
	}
}
