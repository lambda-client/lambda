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

import tools.jackson.databind.JsonNode

interface SettingCollection<out C> {
	val collection: C
	val missing: List<JsonNode>
}

class SettingSet<R>(
	items: Collection<R>,
	override val missing: List<JsonNode> = emptyList()
) : LinkedHashSet<R>(items), SettingCollection<MutableSet<R>> {
	override val collection get() = this
}

class SettingList<R>(
	items: Collection<R>,
	override val missing: List<JsonNode> = emptyList()
) : ArrayList<R>(items), SettingCollection<MutableList<R>> {
	override val collection get() = this
}

internal val Collection<*>.missing: List<JsonNode>
	get() = (this as? SettingCollection<*>)?.missing.orEmpty()
