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

package com.lambda.gui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.lambda.config.settings.complex.ColorPlus
import com.lambda.config.settings.complex.ColorPlusSetting
import com.lambda.config.settings.complex.ColorSetting
import com.lambda.gui.component.Centered
import com.lambda.gui.component.Checkmark
import com.lambda.gui.component.Expandable
import com.lambda.gui.component.MenuState
import com.lambda.gui.component.NumberInput
import com.lambda.gui.component.Popout
import com.lambda.gui.component.Text
import com.lambda.gui.component.TextInput
import com.lambda.gui.component.mouseClickable
import com.lambda.gui.component.scrubbable
import com.lambda.gui.core.observe
import com.lambda.gui.theme.LambdaTheme
import com.lambda.gui.theme.Look
import com.lambda.gui.theme.Type
import com.lambda.util.math.toCompose
import java.math.BigDecimal
import kotlin.math.roundToInt
import java.awt.Color as AwtColor

private val PICKER_WIDTH = 130.dp
private val SPEEDS = NumberGrid(0f..3f, 0.05f, "", NumberGrid.formatter(), BigDecimal::toFloat)
private val ANGLES = NumberGrid(0f..360f, 5f, "\u00B0", NumberGrid.formatter(), BigDecimal::toFloat)
private val SIZES = NumberGrid(5f..200f, 5f, "%", NumberGrid.formatter(), BigDecimal::toFloat)
private val SHARES = NumberGrid(0f..1f, 0.01f, "", NumberGrid.formatter(), BigDecimal::toFloat)
private val HUES = (0..6).map { Color.hsv(it * 60f % 360f, 1f, 1f) }

@Composable
internal fun ColorPicker(setting: ColorSetting) {
	val color by observe { setting.value }
	val picker = remember { MenuState() }

	Labeled(setting.name, Modifier.mouseClickable(onClick = picker::toggle)) {
		Box(Modifier.padding(end = 2.dp)) {
			Swatch { drawRect(color.toCompose()) }
			Popout(picker.isOpen, onDismiss = picker::dismiss) {
				Column(Modifier.width(PICKER_WIDTH)) {
					Picker(color) { setting.value = it }
				}
			}
		}
	}
}

@Composable
internal fun ColorPlusPicker(setting: ColorPlusSetting) {
	val shown by observe { setting.value }
	val picker = remember { MenuState() }

	Labeled(setting.name, Modifier.mouseClickable(onClick = picker::toggle)) {
		Box(Modifier.padding(end = 2.dp)) {
			Swatch {
				if (shown.rainbow) drawRect(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, shown.saturation, shown.brightness) }), alpha = shown.color.alpha / 255f)
				else drawRect(shown.color.toCompose())
			}
			Popout(picker.isOpen, onDismiss = picker::dismiss) {
				Column(Modifier.width(PICKER_WIDTH), verticalArrangement = Arrangement.spacedBy(3.dp)) {
					Picker(shown.color) { setting.value = setting.value.copy(color = it) }
					Row(
						verticalAlignment = Centered.VERTICALLY,
						horizontalArrangement = Arrangement.spacedBy(3.dp),
						modifier = Modifier
							.fillMaxWidth()
							.mouseClickable { setting.value = setting.value.run { copy(rainbow = !rainbow) } }
					) {
						Checkmark(shown.rainbow)
						Text("Rainbow", maxLines = 1)
					}
					Expandable(shown.rainbow) {
						Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
							Option(setting, "Speed", SPEEDS, { it.speed }) { copy(speed = it) }
							Option(setting, "Direction", ANGLES, { it.angle }) { copy(angle = it) }
							Option(setting, "Size", SIZES, { it.size }) { copy(size = it) }
							Option(setting, "Offset", SHARES, { it.offset }) { copy(offset = it) }
							Option(setting, "Saturation", SHARES, { it.saturation }) { copy(saturation = it) }
							Option(setting, "Brightness", SHARES, { it.brightness }) { copy(brightness = it) }
						}
					}
				}
			}
		}
	}
}

@Composable
private fun Swatch(fill: DrawScope.() -> Unit) {
	Spacer(
		Modifier
			.size(20.dp, 9.dp)
			.clip(RoundedCornerShape(Look.boxRounding))
			.drawBehind {
				drawCheckerboard()
				fill()
			}
	)
}

@Composable
private fun Option(
	setting: ColorPlusSetting,
	name: String,
	grid: NumberGrid<Float>,
	read: (ColorPlus) -> Float,
	write: ColorPlus.(Float) -> ColorPlus
) {
	val value by observe { read(setting.value) }
	val default = read(setting.core.defaultValue)
	Resettable(value != default, onReset = { setting.value = setting.value.write(default) }) {
		NumberSlider(name, value, grid) { setting.value = setting.value.write(it) }
	}
}

@Composable
private fun Picker(color: AwtColor, onColorChange: (AwtColor) -> Unit) {
	val colors = LambdaTheme.colors

	var hsb by
		remember {
			mutableStateOf(AwtColor.RGBtoHSB(color.red, color.green, color.blue, null))
		}
	var adopted by remember { mutableStateOf(color) }
	if (color != adopted) {
		adopted = color
		val shown = AwtColor.HSBtoRGB(hsb[0], hsb[1], hsb[2]) and 0xFFFFFF
		if (shown != color.rgb and 0xFFFFFF) {
			hsb = AwtColor.RGBtoHSB(color.red, color.green, color.blue, null)
		}
	}

	fun pick(
		hue: Float = hsb[0],
		saturation: Float = hsb[1],
		brightness: Float = hsb[2],
		alpha: Int = color.alpha
	) {
		hsb = floatArrayOf(hue, saturation, brightness)
		val rgb = AwtColor.HSBtoRGB(hue, saturation, brightness)
		onColorChange(AwtColor(rgb and 0xFFFFFF or (alpha shl 24), true))
	}

	Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
		Spacer(
			Modifier
				.fillMaxWidth()
				.aspectRatio(1.4f)
				.clip(RoundedCornerShape(Look.boxRounding))
				.drawBehind {
					drawRect(Color.hsv(hsb[0] * 360f, 1f, 1f))
					drawRect(Brush.horizontalGradient(listOf(Color.White, Color.Transparent)))
					drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
					val center = Offset(hsb[1] * size.width, (1f - hsb[2]) * size.height)
					drawCircle(
						Color.Black,
						3.5.dp.toPx(),
						center,
						style = Stroke(1.dp.toPx())
					)
					drawCircle(
						Color.White,
						3.dp.toPx(),
						center,
						style = Stroke(1.dp.toPx())
					)
				}
				.scrubbable { position, size ->
					pick(
						saturation = (position.x / size.width).coerceIn(0f, 1f),
						brightness = 1f - (position.y / size.height).coerceIn(0f, 1f)
					)
				}
		)
		Bar(hsb[0], onChange = { pick(hue = it) }) {
			drawRect(Brush.horizontalGradient(HUES))
		}
		Bar(color.alpha / 255f, onChange = { pick(alpha = (it * 255).roundToInt()) }) {
			drawCheckerboard()
			drawRect(
				Brush.horizontalGradient(
					listOf(Color.Transparent, color.toCompose().copy(alpha = 1f))
				)
			)
		}

		Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
			Channel("R", color.red) {
				onColorChange(AwtColor(it, color.green, color.blue, color.alpha))
			}
			Channel("G", color.green) {
				onColorChange(AwtColor(color.red, it, color.blue, color.alpha))
			}
			Channel("B", color.blue) {
				onColorChange(AwtColor(color.red, color.green, it, color.alpha))
			}
			Channel("A", color.alpha) {
				onColorChange(AwtColor(color.red, color.green, color.blue, it))
			}
		}
		Row(
			verticalAlignment = Centered.VERTICALLY,
			horizontalArrangement = Arrangement.spacedBy(4.dp)
		) {
			Text("Hex", color = colors.onSurfaceVariant, style = Type.label)
			var typed by remember { mutableStateOf("") }
			TextInput(
				typed.takeIf { parseHex(it) == color } ?: color.toHex(),
				{ text ->
					typed = text
					parseHex(text)?.let(onColorChange)
				},
				Modifier.weight(1f),
				style = Type.label
			)
		}
	}
}

@Composable
private fun Bar(
	fraction: Float,
	onChange: (Float) -> Unit,
	background: DrawScope.() -> Unit
) {
	Spacer(
		Modifier
			.fillMaxWidth()
			.height(10.dp)
			.clip(RoundedCornerShape(Look.boxRounding))
			.drawBehind {
				background()
				val thumb = Size(4.dp.toPx(), size.height)
				val left = Offset(fraction * (size.width - thumb.width), 0f)
				val corner = CornerRadius(1.dp.toPx())
				drawRoundRect(Color.White, left, thumb, corner)
				drawRoundRect(
					Color.Black,
					left,
					thumb,
					corner,
					style = Stroke(0.5.dp.toPx())
				)
			}
			.scrubbable { position, size ->
				onChange((position.x / size.width).coerceIn(0f, 1f))
			}
	)
}

@Composable
private fun RowScope.Channel(label: String, value: Int, onChange: (Int) -> Unit) {
	Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
		Text(label, color = LambdaTheme.colors.onSurfaceVariant, style = Type.label)
		NumberInput(
			value,
			{ it.toIntOrNull()?.coerceIn(0, 255) },
			onChange,
			Modifier.fillMaxWidth()
		)
	}
}

private fun DrawScope.drawCheckerboard() {
	val cell = 4.dp.toPx()
	drawRect(Color(0xFFCCCCCC))
	var row = 0
	while (row * cell < size.height) {
		var column = row % 2
		while (column * cell < size.width) {
			drawRect(
				Color(0xFF999999),
				Offset(column * cell, row * cell),
				Size(cell, cell)
			)
			column += 2
		}
		row++
	}
}

private fun AwtColor.toHex() =
	if (alpha == 255) "#%02X%02X%02X".format(red, green, blue)
	else "#%02X%02X%02X%02X".format(red, green, blue, alpha)

private fun parseHex(text: String): AwtColor? {
	val digits = text.removePrefix("#")
	if (
		(digits.length != 6 && digits.length != 8) ||
		digits.any { it.digitToIntOrNull(16) == null }
	) {
		return null
	}
	val channels = digits.chunked(2).map { it.toInt(16) }
	return AwtColor(channels[0], channels[1], channels[2], channels.getOrElse(3) { 255 })
}
