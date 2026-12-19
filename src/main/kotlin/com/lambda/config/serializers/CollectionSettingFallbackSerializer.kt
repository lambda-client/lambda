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

@file:Suppress("unused")

package com.lambda.config.serializers

import com.lambda.config.FallbackDeserializer
import com.lambda.config.FallbackSerializer
import com.lambda.config.settings.collections.CollectionSetting
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.SerializationContext

object CollectionSettingFallbackSerializer : FallbackSerializer<CollectionSetting<*, *>>(CollectionSetting::class.java) {
	override fun serialize(setting: CollectionSetting<*, *>, gen: JsonGenerator, ctxt: SerializationContext) {
		gen.writeStartArray()
		setting.saved.forEach { gen.writeTree(it) }
		gen.writeEndArray()
	}
}

object CollectionSettingFallbackDeserializer : FallbackDeserializer<CollectionSetting<*, *>>(CollectionSetting::class.java) {
	override fun deserialize(p: JsonParser, ctxt: DeserializationContext): CollectionSetting<*, *> {
		throw initFromJsonException("CollectionSetting")
	}

	override fun deserialize(p: JsonParser, ctxt: DeserializationContext, settingCore: CollectionSetting<*, *>): CollectionSetting<*, *> =
		settingCore.apply {
			val node = mapper.readTree(p)
			if (!node.isArray) throw IllegalStateException("CollectionSetting's serialized value is not an array.")
			load(node.toList())
		}
}
