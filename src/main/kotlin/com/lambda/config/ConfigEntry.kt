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

package com.lambda.config

import kotlin.reflect.KProperty

interface ConfigEntry<T> {
	val name: String
	val originalCore: EntryCore<T>
	val core: EntryCore<T>
	val layer: EntryLayer.Single<*>
	val config: Config

	val isModified get() = isModified(core)
	val isOriginalModified get() = isModified(originalCore)

	fun isModified(core: EntryCore<T>): Boolean

	fun adopt(value: T): T = value

	operator fun getValue(thisRef: Any?, property: Any?) = core.value
	operator fun setValue(thisRef: Any?, property: KProperty<*>, newValue: T) { core.value = newValue }
}

class EntryCore<T>(
	var defaultValue: T,
	var value: T = defaultValue,
)