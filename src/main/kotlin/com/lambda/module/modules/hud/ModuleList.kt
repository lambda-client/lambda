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
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.lambda.config.Group
import com.lambda.config.entries.Setting
import com.lambda.config.serializers.BlockSerializer
import com.lambda.config.settings.FunctionSetting
import com.lambda.config.settings.NumericSetting
import com.lambda.config.settings.collections.listSetting
import com.lambda.config.settings.collections.setSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.ColorPlus
import com.lambda.config.settings.complex.colorPlusSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.gui.core.observe
import com.lambda.gui.hud.HudText
import com.lambda.gui.hud.LocalHudTextStyle
import com.lambda.module.HudModule
import com.lambda.module.Module
import com.lambda.module.ModuleRegistry
import com.lambda.module.ModuleTag
import com.lambda.util.NamedEnum
import net.minecraft.block.Block
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import java.awt.Color

@Suppress("unused")
object ModuleList : HudModule(
	name = "ModuleList",
	description = "Lists your modules, with their keybinds and any of their settings you pick. Module names take the colour in the Font group",
	tag = ModuleTag.HUD,
) {
	private const val BIND_GROUP = "Keybinds"
	private const val VALUE_GROUP = "Settings"
	private const val COLOR_GROUP = "Colors"
	private const val PATH_SEPARATOR = " > "
	private val GAP = Part(" ", Kind.Name)
	private val VALUE_GREY = Color(170, 170, 170)

	private val onlyEnabled by boolSetting("Only Enabled", true, "List only the modules that are turned on. Turned off, every module is listed")
	private val boundMode by enumSetting("Bound Mode", BoundMode.Any, "List only the modules that have a keybind, or only the ones that have none")
	private val hidden by setSetting("Hidden Modules", emptySet(), { MODULE_NAMES }, "Modules that are never listed", serialize = true)
	private val shownHud by setSetting("Shown HUD Modules", emptySet(), { HUD_NAMES }, "HUD elements that are listed. The rest are left out", serialize = true)
	private val sorting by enumSetting("Sorting", Sorting.Width, "Width puts the widest row first. Alphabetical goes by module name")
	private val reversed by boolSetting("Reverse Order", false, "Flip the order, so the narrowest row or the end of the alphabet comes first")
	private val case by enumSetting("Case", NameCase.Original, "The case the rows are written in")
	private val alignment by enumSetting("Alignment", TextAlignment.Anchor, "The side the rows line up on. Follow Anchor lines them up on the side this element is anchored to")
	private val rowSpacing by floatSetting("Row Spacing", 0f, 0f..10f, 0.5f, "Space between the rows")
	private val animations by boolSetting("Row Animations", true, "Slide rows in and out as modules are turned on and off")
	private val randomColors by boolSetting("Random Colors", false, "Give every module a colour of its own")

	@Group(BIND_GROUP) private val binds by enumSetting("Show Keybinds", BindDisplay.Bound, "Bound Only writes the keybind next to modules that have one. All also marks the ones that have none")
	@Group(BIND_GROUP) private val bindSide by enumSetting("Keybind Side", Side.Auto, "The side of the module name the keybind is written on. Auto puts it on the side away from the edge the rows line up on") { binds != BindDisplay.Off }
	@Group(BIND_GROUP) private val bindBrackets by enumSetting("Keybind Brackets", Brackets.Square, "The brackets around the keybind") { binds != BindDisplay.Off }

	@Group(VALUE_GROUP) private val shownSettings by listSetting("Shown Settings", emptyList(), { CATALOGUE.keys }, "Settings whose value is written next to their module", serialize = true)
	@Group(VALUE_GROUP) private val settingLayout by enumSetting("Setting Layout", SettingLayout.Below, "Inline writes the settings next to the module name. Below writes each one on its own indented row under the module")
	@Group(VALUE_GROUP) private val settingIndent by intSetting("Setting Indent", 2, 0..8, 1, "How many spaces the setting rows are indented by. Centered rows are not indented") { settingLayout == SettingLayout.Below }
	@Group(VALUE_GROUP) private val settingSide by enumSetting("Setting Side", Side.Auto, "The side of the module name the settings are written on. Auto puts them on the side away from the edge the rows line up on") { settingLayout == SettingLayout.Inline }
	@Group(VALUE_GROUP) private val settingNames by boolSetting("Setting Names", true, "Write the name of each setting in front of its value")
	@Group(VALUE_GROUP) private val settingGroups by boolSetting("Setting Groups", true, "Write the tab and group a setting sits in before its name") { settingNames }
	@Group(VALUE_GROUP) private val settingBrackets by enumSetting("Setting Brackets", Brackets.Square, "The brackets around each setting") { settingLayout == SettingLayout.Inline }

	@Group(COLOR_GROUP) private val bindColor by colorPlusSetting("Keybind Color", ColorPlus(Color.GREEN), "Colour of the keybinds") { binds != BindDisplay.Off }
	@Group(COLOR_GROUP) private val unboundColor by colorPlusSetting("Unbound Color", ColorPlus(Color.RED), "Colour of the mark on modules that have no keybind") { binds == BindDisplay.All }
	@Group(COLOR_GROUP) private val settingNameColor by colorPlusSetting("Setting Name Color", ColorPlus(VALUE_GREY), "Colour of the setting names") { settingNames }
	@Group(COLOR_GROUP) private val valueColor by colorPlusSetting("Setting Color", ColorPlus(Color.WHITE), "Colour of the shown settings")
	@Group(COLOR_GROUP) private val bracketColor by colorPlusSetting("Setting Bracket Color", ColorPlus(Color.WHITE), "Colour of the brackets around the shown settings") { settingLayout == SettingLayout.Inline }

	private val MODULE_NAMES by lazy { ModuleRegistry.modules.filter { it !is HudModule }.map { it.name } }
	private val HUD_NAMES by lazy { ModuleRegistry.modules.filterIsInstance<HudModule>().map { it.name } }
	private val CATALOGUE by
		lazy {
			ModuleRegistry.modules
				.flatMap { module ->
					module
						.listedSettings()
						.map { (path, setting) ->
							"${module.name}: ${(path + setting.name).joinToString(PATH_SEPARATOR)}" to Listed(module, path, setting)
						}
				}
				.toMap()
		}

	private enum class Sorting(override val displayName: String) : NamedEnum {
		Width("Width"),
		Alphabetical("Alphabetical"),
	}

	private enum class NameCase(override val displayName: String, val apply: (String) -> String) : NamedEnum {
		Original("Original", { it }),
		Lower("lowercase", String::lowercase),
		Upper("UPPERCASE", String::uppercase),
	}

	private enum class TextAlignment(override val displayName: String, val horizontal: Alignment.Horizontal?) : NamedEnum {
		Anchor("Follow Anchor", null),
		Left("Left", Alignment.Start),
		Center("Center", Alignment.CenterHorizontally),
		Right("Right", Alignment.End),
	}

	private enum class BoundMode(override val displayName: String, val accepts: (Bind) -> Boolean) : NamedEnum {
		Any("Any", { true }),
		Bound("Only Bound", { it.isBound }),
		Unbound("Only Unbound", { !it.isBound }),
	}

	private enum class BindDisplay(override val displayName: String) : NamedEnum {
		Off("Off"),
		Bound("Bound Only"),
		All("All"),
	}

	private enum class SettingLayout(override val displayName: String) : NamedEnum {
		Inline("Inline"),
		Below("Below"),
	}

	private enum class Side(override val displayName: String, val before: Boolean?) : NamedEnum {
		Auto("Auto", null),
		Before("Before Name", true),
		After("After Name", false),
	}

	private enum class Brackets(override val displayName: String, val open: String, val close: String) : NamedEnum {
		Square("[ ]", "[", "]"),
		Round("( )", "(", ")"),
		Curly("{ }", "{", "}"),
		Angle("< >", "<", ">"),
		None("None", "", ""),
	}

	private enum class Kind {
		Name,
		Bind,
		Unbound,
		SettingName,
		Value,
		Bracket
	}

	private data class Part(val text: String, val kind: Kind)

	private data class Listed(val module: Module, val path: List<String>, val setting: Setting<*>)

	private data class Line(val name: String, val parts: List<Part>, val below: List<List<Part>>) {
		val text = parts.joinToString("") { it.text }
	}

	private data class Paints(
		val bind: ColorPlus,
		val unbound: ColorPlus,
		val settingName: ColorPlus,
		val value: ColorPlus,
		val bracket: ColorPlus
	) {
		fun of(kind: Kind) =
			when (kind) {
				Kind.Name -> null
				Kind.Bind -> bind
				Kind.Unbound -> unbound
				Kind.SettingName -> settingName
				Kind.Value -> value
				Kind.Bracket -> bracket
			}
	}

	private val Bind.isBound get() = isKeyBind || isMouseBind

	@Composable
	override fun Content() {
		val lines by observe { lines() }
		val sorting by observe { sorting }
		val reversed by observe { reversed }
		val alignment by observe { rowAlignment() }
		val rows by observe { Arrangement.spacedBy(rowSpacing.dp) }
		val paints by observe { Paints(bindColor, unboundColor, settingNameColor, valueColor, bracketColor) }

		val style = LocalHudTextStyle.current
		val measurer = rememberTextMeasurer()
		val ordered =
			remember(lines, sorting, reversed, style) {
				val sorted =
					when (sorting) {
						Sorting.Width -> {
							lines.sortedByDescending {
								measurer.measure(
									it.text,
									style,
									softWrap = false,
									maxLines = 1
								).size.width
							}
						}
						Sorting.Alphabetical -> lines.sortedBy { it.name.lowercase() }
					}
				if (reversed) sorted.asReversed()
				else sorted
			}

		val animated by observe { animations }
		val random by observe { randomColors }

		ModuleListRows(ordered, { it.name }, animated, rows, alignment) { line ->
			val nameColor =
				if (random) remember(line.name) { ColorPlus(colorOf(line.name)) }
				else null
			(listOf(line.parts) + line.below).forEach { parts ->
				Row {
					parts.forEach { part ->
						HudText(part.text, color = paints.of(part.kind) ?: nameColor)
					}
				}
			}
		}
	}

	private fun colorOf(name: String) =
		Color.getHSBColor(name.hashCode().mod(360) / 360f, 0.55f, 1f)

	private fun rowAlignment() =
		alignment.horizontal ?: when (anchor.x) {
			0f -> Alignment.Start
			1f -> Alignment.End
			else -> Alignment.CenterHorizontally
		}

	private fun Side.isBefore() = before ?: (rowAlignment() == Alignment.End)

	private fun Module.isListed() =
		if (this is HudModule) name in shownHud
		else name !in hidden

	private fun lines(): List<Line> {
		val shown = shownSettings.mapNotNull { CATALOGUE[it] }.groupBy { it.module }
		return ModuleRegistry.modules
			.filter { (it.isEnabled || !onlyEnabled) && it.isListed() && !it.alwaysEnabled && boundMode.accepts(it.keybind) }
			.map { line(it, shown[it].orEmpty()) }
	}

	private fun line(module: Module, settings: List<Listed>): Line {
		val inline = settingLayout == SettingLayout.Inline
		val values =
			if (inline) settings.map(::valueParts)
			else emptyList()
		val below =
			if (inline) emptyList()
			else settings.map(::belowParts)
		val bind = listOfNotNull(bindPart(module.keybind)?.let(::listOf))
		val groups =
			buildList {
				if (bindSide.isBefore()) addAll(bind)
				if (settingSide.isBefore()) addAll(values)
				add(listOf(Part(module.name, Kind.Name)))
				if (!settingSide.isBefore()) addAll(values)
				if (!bindSide.isBefore()) addAll(bind)
			}
		val parts = groups.flatMapIndexed { index, group -> if (index == 0) group else listOf(GAP) + group }
		return Line(module.name, parts.map(::cased), below.map { it.map(::cased) })
	}

	private fun cased(part: Part) = part.copy(text = case.apply(part.text))

	private fun belowParts(listed: Listed): List<Part> {
		val row = namedValue(listed)
		val indent = Part(" ".repeat(settingIndent), Kind.Name)
		return when (rowAlignment()) {
			Alignment.Start -> listOf(indent) + row
			Alignment.End -> row + indent
			else -> row
		}
	}

	private fun bindPart(bind: Bind) =
		when {
			binds == BindDisplay.Off -> null
			bind.isBound -> Part("${bindBrackets.open}${bind.name}${bindBrackets.close}", Kind.Bind)
			binds == BindDisplay.All -> Part("${bindBrackets.open}${bind.name}${bindBrackets.close}", Kind.Unbound)
			else -> null
		}

	private fun valueParts(listed: Listed): List<Part> {
		val parts = listOf(Part(settingBrackets.open, Kind.Bracket)) +
				namedValue(listed) +
				Part(settingBrackets.close, Kind.Bracket)
		return parts.filter { it.text.isNotEmpty() }
	}

	private fun namedValue(listed: Listed): List<Part> {
		val value = Part(listed.setting.valueText(), Kind.Value)
		val name =
			if (settingGroups) (listed.path + listed.setting.name).joinToString(PATH_SEPARATOR)
			else listed.setting.name
		return if (settingNames) listOf(Part("$name: ", Kind.SettingName), value)
		else listOf(value)
	}

	private fun Setting<*>.valueText() =
		if (this is NumericSetting<*>) toString()
		else {
			when (val value = value) {
				is Boolean ->
					if (value) "On"
					else "Off"
				is NamedEnum -> value.displayName
				is Bind -> value.name
				is Color -> value.hex()
				is ColorPlus ->
					if (value.rainbow) "Rainbow"
					else value.color.hex()
				is Block -> BlockSerializer.stringify(value)
				is BlockPos -> value.toShortString()
				is Vec3d -> "%.1f, %.1f, %.1f".format(value.x, value.y, value.z)
				is Collection<*> -> value.size.toString()
				is Map<*, *> -> value.size.toString()
				else -> value.toString()
			}
		}

	private fun Color.hex() = "#%02X%02X%02X".format(red, green, blue)

	private fun Module.listedSettings() =
		buildList {
			settingLayers.forEachEntry(onSingle = { path, single -> add(path.map { it.name } to single.entry) })
		}.dropWhile { (_, setting) -> setting !== showInClickGui }
			.drop(1)
			.filter { (_, setting) -> setting !is FunctionSetting<*, *> }
}
