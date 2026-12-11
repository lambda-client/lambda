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

package com.lambda.config.settings.collections

import com.lambda.Lambda.typeFactory
import com.lambda.config.Config
import com.lambda.config.entries.SettingEntryLayer
import com.lambda.util.ReflectionUtils.className
import tools.jackson.databind.JsonNode

/**
 * @see [CollectionSetting]
 * @see [com.lambda.config.Config]
 */
class ClassCollectionSetting<T : Any, C : MutableCollection<T>>(
	name: String,
	description: String,
	config: Config,
	layer: SettingEntryLayer<CollectionSetting<T, C>, C>,
	visibility: () -> Boolean,
	options: () -> Collection<T>,
	defaultValue: C,
	wrap: (Collection<T>, List<JsonNode>) -> SettingCollection<C>
) : CollectionSetting<T, C>(
	name,
	description,
	config,
	layer,
	visibility,
	defaultValue,
	options,
	typeFactory.constructCollectionType(Collection::class.java, Any::class.java),
	serialize = false,
	wrap
) {
	override fun label(item: T) = item.className
	override fun key(item: T) = item.className
}
