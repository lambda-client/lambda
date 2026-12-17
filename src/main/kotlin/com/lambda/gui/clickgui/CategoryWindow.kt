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

package com.lambda.gui.clickgui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.lambda.gui.GuiConfig
import com.lambda.gui.LambdaGui
import com.lambda.gui.Reveal
import com.lambda.gui.Snap
import com.lambda.gui.component.Centered
import com.lambda.gui.component.LocalKeyboardReachable
import com.lambda.gui.component.ScrollColumn
import com.lambda.gui.component.SlidingText
import com.lambda.gui.component.Star
import com.lambda.gui.component.Text
import com.lambda.gui.component.Tooltip
import com.lambda.gui.component.hoverHighlight
import com.lambda.gui.component.mouseClickable
import com.lambda.gui.component.mouseDraggable
import com.lambda.gui.component.shadowed
import com.lambda.gui.component.window
import com.lambda.gui.core.LocalShown
import com.lambda.gui.core.observe
import com.lambda.gui.menu.MENU_BAR_HEIGHT
import com.lambda.gui.theme.LambdaTheme
import com.lambda.gui.theme.Look
import com.lambda.gui.theme.Motion
import com.lambda.gui.theme.Type
import com.lambda.module.Module
import com.lambda.module.ModuleRegistry
import com.lambda.module.ModuleTag
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

private val REACH = 40.dp
private const val IN_ROW = 1.5f
private val FAVORITE_GAP = 3.dp
private val EMBOSS =
	Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.05f), Color.Transparent))

@Composable
internal fun CategoryWindow(
	tag: ModuleTag,
	defaultPosition: DpOffset,
	bounds: MutableMap<ModuleTag, Rect>,
	snapping: Boolean,
	onDrop: (Snap.Result?) -> Unit,
	settings: OpenSettings,
	inline: Boolean,
	onFocus: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val modules by
		observe {
			ModuleRegistry.modules.filter { it.tag == tag && it.showInClickGui.value }
		}
	if (modules.isEmpty()) return

	val colors = LambdaTheme.colors
	val density = LocalDensity.current
	val screen = LocalWindowInfo.current.containerSize.toSize()
	val screenHeight = with(density) { screen.height.toDp() }
	val area =
		Rect(
			0f,
			with(density) { MENU_BAR_HEIGHT.toPx() },
			screen.width,
			screen.height
		)

	val placement by observe { GuiConfig.windows[tag.name] }
	val position = placement?.takeUnless { it.inRow }?.let { DpOffset(it.x.dp, it.y.dp) }
	val collapsed = placement?.collapsed ?: false

	var dragged by remember { mutableStateOf<Offset?>(null) }
	val drop =
		dragged?.let { corner ->
			val window = Rect(corner, bounds[tag]?.size ?: Size.Zero)
			if (snapping) {
				Snap.snap(
					window,
					bounds.filterKeys { it != tag }.values,
					area,
					density,
					with(density) { Look.windowGap.toPx() }
				)
			} else Snap.free(window, area)
		}
	if (drop != null) SideEffect { onDrop(drop) }
	val shownPosition =
		drop?.let {
			with(density) { DpOffset(it.position.x.toDp(), it.position.y.toDp()) }
		} ?: (position ?: defaultPosition).let { at ->
			val screenWidth = with(density) { screen.width.toDp() }
			DpOffset(
				at.x.coerceIn(
					0.dp,
					(screenWidth - Look.windowWidth).coerceAtLeast(0.dp)
				),
				at.y.coerceIn(
					MENU_BAR_HEIGHT,
					(screenHeight - REACH).coerceAtLeast(MENU_BAR_HEIGHT)
				),
			)
		}
	DisposableEffect(tag) {
		onDispose { bounds -= tag }
	}

	fun place(at: DpOffset, collapsed: Boolean) {
		val inRow = (at.x - defaultPosition.x).value.absoluteValue < IN_ROW &&
				(at.y - defaultPosition.y).value.absoluteValue < IN_ROW
		GuiConfig.windows += tag.name to
			if (inRow) GuiConfig.WindowPlacement.inRow(collapsed)
			else GuiConfig.WindowPlacement(at.x.value, at.y.value, collapsed)
	}
	LaunchedEffect(placement) {
		position?.let { place(it, collapsed) }
	}

	Column(
		modifier = modifier
			.offset(shownPosition.x, shownPosition.y)
			.width(Look.windowWidth)
			.onGloballyPositioned { bounds[tag] = Rect(it.positionInRoot(), it.size.toSize()) }
			.pointerInput(Unit) {
				awaitPointerEventScope {
					while (true) {
						val event = awaitPointerEvent(PointerEventPass.Initial)
						if (event.type == PointerEventType.Press) onFocus()
					}
				}
			}
			.window(colors.surface, colors.border, RoundedCornerShape(Look.windowRounding))
	) {
		Box(
			contentAlignment = textAlignment(),
			modifier = Modifier
				.fillMaxWidth()
				.background(colors.header)
				.mouseDraggable(
					onDragStart = { dragged = bounds[tag]?.topLeft },
					onDragEnd = {
						if (dragged != null) place(shownPosition,collapsed)
						dragged = null
						onDrop(null)
					},
				) { delta -> dragged = dragged?.plus(delta) }
				.mouseClickable(onRightClick = {
					if (!collapsed) settings.close(modules)
					place(shownPosition,!collapsed)
				})
				.padding(horizontal = Look.modulePadding, vertical = 2.dp)
		) {
			Text(
				text = tag.name,
				color = colors.onHeader,
				style = Type.title.shadowed(),
				maxLines = 1
			)
		}

		val shown = LocalShown.current
		val folding = LambdaGui.foldsClosed
		val unfolded =
			remember(shown, LambdaGui.restarts) {
				MutableTransitionState((folding || !LambdaGui.unfoldsOpen) && shown && !collapsed)
			}
		unfolded.targetState = shown && !folding && !collapsed
		val settled = unfolded.isIdle && unfolded.currentState
		val hanging = modules.mapNotNull(settings::panelOf)
		val unfolding = unfolded.targetState
		SideEffect {
			hanging.forEach {
				it.unfolding = unfolding
				it.settled = settled
			}
		}
		val unfold by
			rememberTransition(unfolded).animateFloat({
				if (folding) Motion.gui(1f)
				else Motion.windows
			}) {
				if (it) 1f
				else 0f
			}
		CompositionLocalProvider(LocalKeyboardReachable provides !collapsed) {
			ScrollColumn(
				Modifier
					.clipToBounds()
					.layout { measurable, constraints ->
						val placeable = measurable.measure(constraints)
						val height = (placeable.height * unfold).roundToInt()
						layout(placeable.width, height) { placeable.place(0, height - placeable.height) }
					}
					.heightIn(max = (screenHeight - shownPosition.y - 24.dp).coerceAtLeast(48.dp))
			) {
				modules.forEach { module ->
					key(module) {
						ModuleRow(
							module = module,
							isEdited = settings.isOpen(module),
							isLast = module === modules.last(),
							panel = settings.panelOf(module).takeUnless { inline },
							onEdit = { settings.toggle(module) },
						)
						if (inline) {
							InlineSettings(
								settings.stateOf(module),
								open = settings.isOpen(module)
							)
						}
					}
				}
			}
		}
	}
}

private fun textAlignment() =
	if (Look.centerCategoryText) Centered.BOTH
	else Centered.START

@Composable
private fun ModuleRow(
	module: Module,
	isEdited: Boolean,
	isLast: Boolean,
	panel: SettingsPanelState?,
	onEdit: () -> Unit
) {
	val colors = LambdaTheme.colors
	val end =
		if (isLast && Look.outlines) Look.outlineWidth
		else 0.dp
	val enabled by observe { module.isEnabled }
	val favorite by observe { module.isFavorite }
	val fill =
		if (enabled) colors.moduleEnabled
		else Color.Transparent
	val pressed =
		if (isEdited && panel != null) colors.inset.copy(alpha = colors.inset.alpha / 2)
		else Color.Transparent

	val revealed = Reveal.module === module && Reveal.setting == null
	val lit by
		animateColorAsState(
			if (revealed) colors.onSurface.copy(alpha = 0.4f) else Color.Transparent,
			tween(250)
		)
	val intoView = remember { BringIntoViewRequester() }
	LaunchedEffect(revealed) {
		if (revealed) intoView.bringIntoView()
	}
	DisposableEffect(panel) {
		onDispose { panel?.placed = false }
	}

	Tooltip(module.description, Modifier.fillMaxWidth()) {
		val content =
			when {
				enabled -> colors.onModuleEnabled
				isEdited -> colors.onSurface
				else -> colors.onSurfaceVariant
			}
		val centered = Look.centerCategoryText
		Layout(
			content = {
				SlidingText(
					text = module.name,
					color = content,
					style = Type.body.shadowed(),
				)
				if (favorite) Star()
			},
			modifier = Modifier
				.fillMaxWidth()
				.then(
					if (panel == null) Modifier
					else Modifier.onGloballyPositioned {
						panel.row = Rect(it.positionInRoot(), it.size.toSize())
						panel.placed = true
					}
				)
				.bringIntoViewRequester(intoView)
				.mouseClickable(onRightClick = onEdit, onMiddleClick = { module.isFavorite = !favorite }) {
					if (module.alwaysEnabled) onEdit() else module.toggle()
				}
				.background(fill)
				.background(pressed)
				.background(lit)
				.hoverHighlight(colors.raised)
				.then(if (Look.emboss) Modifier.background(EMBOSS) else Modifier)
				.heightIn(min = Look.rowHeight + end)
				.padding(start = Look.modulePadding, end = Look.modulePadding, bottom = end)
		) { measurables, constraints ->
			val width = constraints.maxWidth
			val star = measurables.getOrNull(1)?.measure(Constraints())
			val reserved = star?.let { it.width + FAVORITE_GAP.roundToPx() } ?: 0
			val room = (width - reserved).coerceAtLeast(0)
			val natural = measurables.first().maxIntrinsicWidth(constraints.maxHeight)
			val left =
				if (centered) ((width - natural) / 2).coerceIn(0, room)
				else 0
			val name = measurables.first().measure(Constraints(maxWidth = room - left))
			val height = maxOf(name.height, star?.height ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
			layout(width, height) {
				name.place(left, Centered.VERTICALLY.align(name.height, height))
				star?.place(width - star.width, Centered.VERTICALLY.align(star.height, height))
			}
		}
	}
}
