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

package com.lambda.gui.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import com.lambda.config.settings.complex.ColorPlus
import com.lambda.gui.core.observe
import kotlin.math.cos
import kotlin.math.sin

private const val NANOS_PER_SECOND = 1e9
private const val HUE_STOPS = 6
private val NO_SHADOW = Shadow(Color.Transparent)

fun Modifier.rainbowText(
	color: ColorPlus,
	style: TextStyle,
	layout: () -> TextLayoutResult?
): Modifier =
	composed {
		val screen = LocalWindowInfo.current.containerSize
		val phase by observe { color.phase() }
		var origin by remember { mutableStateOf(Offset.Zero) }
		val hues =
			remember(color.saturation, color.brightness) {
				(0..HUE_STOPS).map { Color.hsv(it * 360f / HUE_STOPS, color.saturation, color.brightness) }
			}

		onGloballyPositioned { origin = it.positionInRoot() }
			.drawWithContent {
				val measured = layout()
				if (!color.rainbow || measured == null) {
					drawContent()
					return@drawWithContent
				}
				val length = (screen.width * color.size / 100f).coerceAtLeast(1f)
				val radians = Math.toRadians(color.angle.toDouble())
				val cycle = Offset(cos(radians).toFloat(), sin(radians).toFloat()) * length
				val start = (cycle * phase) - origin

				drawText(
					measured,
					Brush.linearGradient(hues, start, start + cycle, TileMode.Repeated),
					alpha = style.color.alpha,
					shadow = style.shadow ?: NO_SHADOW
				)
			}
	}

private fun ColorPlus.phase() =
	if (rainbow) ((System.nanoTime() / NANOS_PER_SECOND * speed) + offset).mod(1.0).toFloat()
	else 0f
