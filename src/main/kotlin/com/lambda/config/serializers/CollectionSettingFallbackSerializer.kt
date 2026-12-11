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

import com.lambda.Lambda.LOG
import com.lambda.config.FallbackDeserializer
import com.lambda.config.FallbackSerializer
import com.lambda.config.settings.collections.CollectionSetting
import com.lambda.config.settings.collections.missing
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.JsonNode
import tools.jackson.databind.SerializationContext

object CollectionSettingFallbackSerializer : FallbackSerializer<CollectionSetting<*, *>>(CollectionSetting::class.java) {
	override fun serialize(setting: CollectionSetting<*, *>, gen: JsonGenerator, ctxt: SerializationContext) = write(setting, gen)

	private fun <R : Any> write(setting: CollectionSetting<R, *>, gen: JsonGenerator) {
		gen.writeStartArray()
		setting.originalCore.value.forEach { element ->
			if (setting.serialize) gen.writePOJO(element)
			else gen.writeString(setting.key(element))
		}
		setting.originalCore.value.missing.forEach { gen.writeTree(it) }
		gen.writeEndArray()
	}
}

object CollectionSettingFallbackDeserializer : FallbackDeserializer<CollectionSetting<*, *>>(CollectionSetting::class.java) {
	override fun deserialize(p: JsonParser, ctxt: DeserializationContext): CollectionSetting<*, *> {
		throw initFromJsonException("CollectionSetting")
	}

	override fun deserialize(p: JsonParser, ctxt: DeserializationContext, settingCore: CollectionSetting<*, *>): CollectionSetting<*, *> =
		settingCore.apply { read(this, mapper.readTree(p)) }

	private fun <R : Any> read(setting: CollectionSetting<R, *>, node: JsonNode) {
		if (!node.isArray) throw IllegalStateException("CollectionSetting's serialized value is not an array.")
		val keyed by lazy { buildMap { setting.options().forEach { putIfAbsent(setting.key(it), it) } } }
		val loaded = mutableListOf<R>()
		val missing = mutableListOf<JsonNode>()
		node.forEach { element ->
			val item =
				if (setting.serialize) runCatching { mapper.treeToValue<R>(element, setting.type.contentType) }
					.onFailure { LOG.debug("Kept $element in ${setting.name} as it could not be loaded: ${it.message}") }
					.getOrNull()
				else keyed[element.takeIf { it.isString }?.stringValue()]
			if (item != null) loaded.add(item)
			else missing.add(element)
		}
		setting.load(loaded, missing)
	}
}
