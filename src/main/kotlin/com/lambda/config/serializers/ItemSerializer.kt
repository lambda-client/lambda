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

import com.lambda.config.Deserializer
import com.lambda.config.Serializer
import com.lambda.config.Stringifiable
import net.minecraft.item.Item
import net.minecraft.registry.Registries
import net.minecraft.util.Identifier
import tools.jackson.core.JsonGenerator
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import tools.jackson.databind.SerializationContext

object ItemSerializer : Serializer<Item>(Item::class.java), Stringifiable<Item> {
	override fun serialize(item: Item, gen: JsonGenerator, ctxt: SerializationContext) {
		gen.writeString(item.toString())
	}

	override fun stringify(value: Item) = value.name.string.replaceFirstChar { it.uppercase() }
}

object ItemDeserializer : Deserializer<Item>(Item::class.java) {
	override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Item {
		val id = Identifier.of(p.valueAsString)
		if (!Registries.ITEM.containsId(id)) throw IllegalArgumentException("Unknown item $id")
		return Registries.ITEM.get(id)
	}
}