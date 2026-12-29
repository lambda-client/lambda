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

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.unit.dp
import com.lambda.gui.component.Centered
import com.lambda.gui.component.KeyboardFocus
import com.lambda.gui.component.NumberInput
import com.lambda.gui.component.Text
import com.lambda.gui.component.isActivation
import com.lambda.gui.component.keyboardFocusable
import com.lambda.gui.component.mouseClickable
import com.lambda.gui.component.scrubbable
import com.lambda.gui.theme.LambdaTheme
import com.lambda.gui.theme.Look
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.*

private const val MOST_DECIMALS = 64

class NumberGrid<T>(
	private val range: ClosedRange<T>,
	private val step: T,
	val unit: String,
	private val formatter: NumberFormat,
	private val convert: (BigDecimal) -> T
) where T : Number, T : Comparable<T> {
	private val lowest get() = range.start.decimal
	private val highest get() = range.endInclusive.decimal
	private val Number.decimal get() = BigDecimal(toString())

	fun format(value: T) = "${formatter.format(value)}$unit"

	fun parse(text: String): T? =
		text.replace(',', '.').toBigDecimalOrNull()
			?.takeIf { it.scale() <= MOST_DECIMALS }
			?.let { convert(it.coerceIn(lowest, highest)) }

	fun fractionOf(value: T): Float {
		val span = range.endInclusive.toDouble() - range.start.toDouble()
		val fraction = ((value.toDouble() - range.start.toDouble()) / span).toFloat()
		return if (span > 0 && !fraction.isNaN()) fraction.coerceIn(0f, 1f)
		else 0f
	}

	fun at(fraction: Float): T =
		when {
			fraction <= 0f -> range.start
			fraction >= 1f -> range.endInclusive
			else -> onGrid(lowest + ((highest - lowest) * fraction.toBigDecimal()), RoundingMode.HALF_UP)
		}

	fun stepped(value: T, by: Int): T =
		onGrid(value.decimal, if (by < 0) RoundingMode.CEILING else RoundingMode.FLOOR, by)

	private fun onGrid(target: BigDecimal, rounding: RoundingMode, offset: Int = 0): T {
		val step = step.decimal
		if (step.signum() <= 0) return convert(target.coerceIn(lowest, highest))
		val steps = (target - lowest).divide(step, 0, rounding) + offset.toBigDecimal()
		return convert((lowest + (step * steps)).coerceIn(lowest, highest))
	}

	companion object {
		fun formatter(): NumberFormat = NumberFormat.getNumberInstance(Locale.getDefault())
	}
}

@Composable
fun <T> NumberSlider(
	name: String,
	value: T,
	grid: NumberGrid<T>,
	modifier: Modifier = Modifier,
	appliedOnRelease: Boolean = false,
	onChange: (T) -> Unit
) where T : Number, T : Comparable<T> {
	val colors = LambdaTheme.colors
	var typing by remember { mutableStateOf(false) }
	val bar = remember { FocusRequester() }
	var refocus by remember { mutableStateOf(false) }

	if (typing) {
		NumberInput(
			value,
			grid::parse,
			onChange,
			modifier.fillMaxWidth(),
			focused = true
		) {
			typing = false
			refocus = KeyboardFocus.visible
		}
		return
	}
	if (refocus) LaunchedEffect(Unit) {
		bar.requestFocus()
		refocus = false
	}

	var held by remember { mutableStateOf<T?>(null) }
	val shown = held ?: value
	val label = remember(shown, grid.unit) { grid.format(shown) }
	val fraction by animateFloatAsState(grid.fractionOf(shown))
	Row(
		verticalAlignment = Centered.VERTICALLY,
		horizontalArrangement = Arrangement.spacedBy(8.dp),
		modifier = modifier
			.fillMaxWidth()
			.heightIn(min = Look.rowHeight)
			.clip(RoundedCornerShape(Look.controlRounding))
			.background(colors.track)
			.drawBehind {
				drawRect(
					colors.trackFilled,
					size = Size(size.width * fraction, size.height)
				)
			}
			.scrubbable(onEnd = {
				held?.let(onChange)
				held = null
			}) { position, size ->
				val dragged = grid.at(position.x / size.width)
				if (appliedOnRelease) held = dragged else onChange(dragged)
			}
			.focusRequester(bar)
			.keyboardFocusable { event ->
				when {
					event.key == Key.DirectionLeft -> onChange(grid.stepped(value, -1))
					event.key == Key.DirectionRight -> onChange(grid.stepped(value, 1))
					event.isActivation -> typing = true
					else -> return@keyboardFocusable false
				}
				true
			}
			.padding(horizontal = ROW_INSET)
	) {
		Row(
			Modifier.weight(1f),
			Arrangement.spacedBy(ALTERED_GAP),
			Centered.VERTICALLY
		) {
			AlteredDot(shadowed = true)
			Text(name, color = colors.onControl, maxLines = 1)
		}
		Text(
			text = label,
			modifier = Modifier.mouseClickable(keyboard = false) { typing = true },
			color = colors.onControl,
			maxLines = 1,
		)
	}
}
