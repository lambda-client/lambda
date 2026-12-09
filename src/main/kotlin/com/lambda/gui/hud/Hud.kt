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

package com.lambda.gui.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import com.lambda.Lambda.mc
import com.lambda.config.Config
import com.lambda.config.categories.HudCategory
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.core.Loadable
import com.lambda.gui.GuiScreen
import com.lambda.gui.component.Text
import com.lambda.gui.component.shadowed
import com.lambda.gui.core.observe
import com.lambda.gui.theme.LambdaTheme
import com.lambda.gui.theme.Type
import com.lambda.module.HudModule
import com.lambda.module.ModuleRegistry
import com.lambda.util.math.toCompose
import net.minecraft.client.gui.screen.ChatScreen
import net.minecraft.client.gui.screen.Screen
import kotlin.math.roundToInt

private val HUD_TEXT_SHADOW = Color.Black.copy(alpha = 0.75f)
private val ELEMENT_PADDING = 1.dp
private val CHAT_BAR_OFFSET = 9.dp
private const val CHAT_SHIFT_MIN_Y = 0.75f
private const val CHAT_SHIFT_CORNER_X = 0.25f
private const val VANILLA_PACKAGE = "net.minecraft."

object HudConfig : Loadable, Config("HUD", HudCategory) {
	val enabled by boolSetting("Enabled", true, "Draw HUD elements. Turned off, they are only shown in the HUD editor")
	val showInScreens by boolSetting("Show In Screens", true, "Keep HUD elements drawn while one of Minecraft's own screens (inventory, chat, pause menu, ...) is open. Screens added by other mods always hide them, and the HUD editor always shows them.")
	val showInClickGui by boolSetting("Show In Click GUI", false, "Keep HUD elements drawn behind the click GUI while it is open")
	val shiftForChat by boolSetting("Shift For Chat", true, "Shifts bottom HUD elements above the chat input bar while chat is open")
	val textColor by colorSetting("Text Color", java.awt.Color.WHITE, "Colour of HUD text")
	val scale by floatSetting("Scale", 1f, 0.5f..3f, 0.05f, "Size of HUD text")
}

internal object Hud {
	val modules: List<HudModule> by lazy { ModuleRegistry.modules.filterIsInstance<HudModule>() }

	val enabled: List<HudModule>
		get() = modules.filter { it.isEnabled }

	private val Screen.isVanilla get() = javaClass.name.startsWith(VANILLA_PACKAGE)

	val shown: List<HudModule>
		get() {
			val screen = mc.currentScreen
			val covered = screen != null && screen !is GuiScreen && !(HudConfig.showInScreens && screen.isVanilla)
			val hidden = mc.options.hudHidden || mc.debugHudEntryList.isF3Enabled
			return if (!HudConfig.enabled || mc.world == null || hidden || covered) emptyList()
			else enabled
		}

	fun raise(hud: HudModule) {
		(modules.sortedBy { it.order } - hud + hud).forEachIndexed { index, module ->
			if (module.order != index) module.order = index
		}
	}
}

@Composable
internal fun HudLayer(editor: HudEditorState? = null) {
	val shown by observe {
		if (editor != null) Hud.enabled
		else Hud.shown
	}
	Box(Modifier.fillMaxSize()) {
		shown.forEach { hud ->
			key(hud) { HudElement(hud, editor) }
		}
	}
}

@Composable
private fun HudElement(hud: HudModule, editor: HudEditorState?) {
	val pinned by observe { Offset(hud.anchorX, hud.anchorY) }
	val anchor by observe { hud.anchor }
	val background by observe { hud.backgroundColor.value.toCompose() }
	val scale by observe { hud.scale }
	val clips by observe { hud.clipsContent }
	val order by observe { hud.order }
	val chatOpen by observe { mc.currentScreen is ChatScreen }
	val shiftForChat by observe { HudConfig.shiftForChat }
	var empty by remember { mutableStateOf(false) }
	if (editor != null) DisposableEffect(hud) {
		onDispose { editor.bounds -= hud }
	}

	val density = LocalDensity.current
	val scaled = remember(density, scale) { Density(density.density * scale, density.fontScale) }
	Box(
		Modifier
			.zIndex(order.toFloat())
			.layout { measurable, constraints ->
				val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
				val size = IntSize(placeable.width, placeable.height)
				val screen = IntSize(constraints.maxWidth, constraints.maxHeight)
				hud.shownSize = size
				hud.shownScreen = screen
				val point = IntOffset((screen.width * pinned.x).roundToInt(), (screen.height * pinned.y).roundToInt())
				val rawTopLeft = editor?.shownPosition(hud)?.round() ?: (point - anchor.offset(size))
				val topLeft = if (editor != null) {
					rawTopLeft
				} else {
					val inBottomCorner = pinned.y >= CHAT_SHIFT_MIN_Y && (pinned.x <= CHAT_SHIFT_CORNER_X || pinned.x >= 1f - CHAT_SHIFT_CORNER_X)
					val chatShift = if (chatOpen && shiftForChat && inBottomCorner) CHAT_BAR_OFFSET.roundToPx() else 0
					val maxX = (screen.width - size.width).coerceAtLeast(0)
					val maxY = (screen.height - size.height).coerceAtLeast(0)
					IntOffset(
						rawTopLeft.x.coerceIn(0, maxX),
						(rawTopLeft.y - chatShift).coerceIn(0, maxY)
					)
				}
				layout(screen.width, screen.height) { placeable.place(topLeft) }
			}
			.then(if (editor != null) Modifier.hudEditable(hud, editor) else Modifier)
			.graphicsLayer(clip = clips)
			.background(background)
	) {
		CompositionLocalProvider(LocalDensity provides scaled) {
			Box(Modifier.padding(ELEMENT_PADDING)) {
				Box(Modifier.onSizeChanged { empty = it.width == 0 || it.height == 0 }) { hud.Content() }
				if (editor != null && empty) HudPlaceholder(hud.name)
			}
		}
	}
}

@Composable
fun HudPlaceholder(text: String, modifier: Modifier = Modifier) = HudText(text, modifier, LambdaTheme.colors.onSurfaceVariant)

@Composable
fun HudText(text: String, modifier: Modifier = Modifier, color: Color? = null) {
	val hudColor by observe { HudConfig.textColor.toCompose() }
	val scale by observe { HudConfig.scale }
	val size = Type.body.fontSize * scale
	Text(
		text,
		modifier,
		color ?: hudColor,
		Type.body.copy(
			fontSize = size,
			lineHeight = size * 1.25f
		).shadowed(HUD_TEXT_SHADOW)
	)
}
