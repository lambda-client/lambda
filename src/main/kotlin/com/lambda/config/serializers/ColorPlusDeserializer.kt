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

package com.lambda.config.serializers

import com.lambda.config.Deserializer
import com.lambda.config.settings.complex.ColorPlus
import tools.jackson.core.JsonParser
import tools.jackson.databind.DeserializationContext
import java.awt.Color

@Suppress("unused")
object ColorPlusDeserializer : Deserializer<ColorPlus>(ColorPlus::class.java) {
	private val DEFAULTS = ColorPlus(Color.WHITE)

	override fun deserialize(p: JsonParser, ctxt: DeserializationContext): ColorPlus {
		val node = ctxt.readTree(p)
		if (node.isString) return ColorPlus(ctxt.readTreeAsValue(node, Color::class.java))
		return ColorPlus(
			ctxt.readTreeAsValue(node["color"], Color::class.java),
			node["rainbow"]?.asBoolean() ?: DEFAULTS.rainbow,
			node["speed"]?.asDouble()?.toFloat() ?: DEFAULTS.speed,
			node["angle"]?.asDouble()?.toFloat() ?: DEFAULTS.angle,
			node["size"]?.asDouble()?.toFloat() ?: DEFAULTS.size,
			node["offset"]?.asDouble()?.toFloat() ?: DEFAULTS.offset,
			node["saturation"]?.asDouble()?.toFloat() ?: DEFAULTS.saturation,
			node["brightness"]?.asDouble()?.toFloat() ?: DEFAULTS.brightness
		)
	}
}
