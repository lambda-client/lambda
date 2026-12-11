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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import com.lambda.config.Group
import com.lambda.config.blocks.FormatterSettings
import com.lambda.config.editSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.ColorPlus
import com.lambda.config.settings.complex.colorPlusSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.gui.core.observe
import com.lambda.gui.hud.HudText
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.FormattingUtils.format
import com.lambda.util.NamedEnum
import com.lambda.util.extension.isNether
import com.lambda.util.extension.isOverworld
import com.lambda.util.math.Vec2d
import com.lambda.util.math.netherCoord
import com.lambda.util.math.overworldCoord
import net.minecraft.util.math.Vec3d
import java.awt.Color
import kotlin.math.floor
import kotlin.math.pow

@Suppress("unused")
object Coordinates : HudModule(
	name = "Coordinates",
	description = "Shows your position, and the matching position in the other dimension",
	tag = ModuleTag.HUD,
) {
	private const val FORMAT_GROUP = "Number Format"
	private val SECONDARY = Color(255, 255, 255, 160)
	private val LABEL_GAP = 4.dp
	private val ENTRY_GAP = 8.dp

	private enum class Layout(override val displayName: String) : NamedEnum {
		Stacked("Stacked"),
		Line("Line"),
	}

	private data class Entry(val label: String, val value: String, val muted: Boolean = false)

	private val showCurrentDimensionOnly by boolSetting("Show Current Dimension Only", false, "Turned off, the matching position on the other side of a nether portal is shown as well. The End has none")
	private val layout by enumSetting("Layout", Layout.Stacked, "Stacked puts each position on its own row. Line puts them on one row") { !showCurrentDimensionOnly }
	private val rowSpacing by floatSetting("Row Spacing", 2f, 0f..10f, 0.5f, "Space between the rows. At 2 they sit as far apart as two HUD elements snapped on top of each other") { !showCurrentDimensionOnly && layout == Layout.Stacked }
	private val labels by boolSetting("Labels", true, "Name each position in front of it")
	private val secondaryColor by colorPlusSetting("Secondary Color", ColorPlus(SECONDARY), "Colour of the labels and of the position in the other dimension. Your own position takes the text colour in the Font group")

	@Group(FORMAT_GROUP) private val formatter by configBlock(FormatterSettings(this))
		.withEdits {
			::timeFormat.editSetting { hide() }
			::floatingPrecision.editSetting { defaultValue(1) }
		}

	@Composable
	override fun Content() {
		val shown by observe { runSafe { entries() } ?: placeholders() }
		val layout by observe { layout }
		val labelled by observe { labels }
		val rows by observe { Arrangement.spacedBy(rowSpacing.dp) }

		when (layout) {
			Layout.Stacked ->
				Row(horizontalArrangement = Arrangement.spacedBy(LABEL_GAP)) {
					if (labelled) Column(verticalArrangement = rows) { shown.forEach { Label(it) } }
					Column(verticalArrangement = rows) { shown.forEach { Value(it) } }
				}
			Layout.Line ->
				Row(horizontalArrangement = Arrangement.spacedBy(ENTRY_GAP)) {
					shown.forEach { entry ->
						Row(horizontalArrangement = Arrangement.spacedBy(LABEL_GAP)) {
							if (labelled) Label(entry)
							Value(entry)
						}
					}
				}
		}
	}

	@Composable
	private fun Label(entry: Entry) {
		val secondary by observe { secondaryColor }
		HudText(entry.label, color = secondary)
	}

	@Composable
	private fun Value(entry: Entry) {
		val secondary by observe { secondaryColor }
		HudText(entry.value, color = secondary.takeIf { entry.muted })
	}

	private fun SafeContext.entries() =
		buildList {
			add(Entry("XYZ", Vec3d(floored(player.x), floored(player.y), floored(player.z)).format(formatter)))
			if (!showCurrentDimensionOnly) otherDimension()?.let(::add)
		}

	private fun placeholders() =
		buildList {
			add(Entry("XYZ", Vec3d.ZERO.format(formatter), muted = true))
			if (!showCurrentDimensionOnly) add(Entry("Nether", Vec3d.ZERO.flatText, muted = true))
		}

	private fun SafeContext.otherDimension() =
		when {
			world.isNether -> Entry("Overworld", player.overworldCoord.flatText, muted = true)
			world.isOverworld -> Entry("Nether", player.netherCoord.flatText, muted = true)
			else -> null
		}

	private val Vec3d.flatText get() = Vec2d(floored(x), floored(z)).format(formatter)

	private fun floored(value: Double): Double {
		val scale = 10.0.pow(formatter.precision)
		return floor(value * scale) / scale
	}
}
