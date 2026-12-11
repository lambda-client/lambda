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

package com.lambda.config.settings

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.lambda.config.Config
import com.lambda.config.ConfigEditorD5l
import com.lambda.config.EntryCore
import com.lambda.config.SettingEditBuilder
import com.lambda.config.entries.Setting
import com.lambda.config.entries.SettingEntryLayer
import com.lambda.gui.core.observe
import com.lambda.gui.settings.NumberGrid
import com.lambda.gui.settings.NumberSlider
import com.lambda.gui.settings.ROW_INSET
import java.math.BigDecimal
import kotlin.math.abs

private const val SAME = 1e-4

/**
 * @see [com.lambda.config.Config]
 */
abstract class NumericSetting<T>(
	name: String,
	description: String,
	config: Config,
	layer: SettingEntryLayer<NumericSetting<T>, T>,
	defaultValue: T,
	visibility: () -> Boolean,
	open var range: ClosedRange<T>,
	open var step: T,
	var unit: String
) : Setting<T>(name, description, defaultValue, layer, config, visibility) where T : Number, T : Comparable<T> {
	override var value: T
		get() = super.value
		set(newVal) {
			super.value = newVal.coerceIn(range)
		}

	private val formatter = NumberGrid.formatter()
	private val grid get() = NumberGrid(range, step, unit, formatter, ::convert)

	var appliedOnRelease = false

	override fun isModified(core: EntryCore<T>) =
		abs(core.value.toDouble() - core.defaultValue.toDouble()) > step.toDouble() * SAME

	protected abstract fun convert(number: BigDecimal): T

	override fun toString() = grid.format(value)

	@Composable
	override fun Gui() {
		val current by observe { value }
		NumberSlider(name, current, grid, Modifier.padding(start = ROW_INSET), appliedOnRelease) { value = it }
	}
}

fun <S : NumericSetting<*>> S.appliedOnRelease() = apply { appliedOnRelease = true }

@Suppress("unchecked_cast")
@ConfigEditorD5l
fun <T> SettingEditBuilder<T>.range(range: ClosedRange<T>) where T : Number, T : Comparable<T> {
	(entries as Collection<NumericSetting<T>>).forEach { it.range = range }
}

@Suppress("unchecked_cast")
@ConfigEditorD5l
fun <T> SettingEditBuilder<T>.step(step: T) where T : Number, T : Comparable<T> {
	(entries as Collection<NumericSetting<T>>).forEach { it.step = step }
}

@Suppress("unchecked_cast")
@ConfigEditorD5l
fun <T> SettingEditBuilder<T>.unit(unit: String) where T : Number, T : Comparable<T> {
	(entries as Collection<NumericSetting<T>>).forEach { it.unit = unit }
}
