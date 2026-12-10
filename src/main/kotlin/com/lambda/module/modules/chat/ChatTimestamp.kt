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

package com.lambda.module.modules.chat

import com.lambda.config.blocks.FormatterConfig
import com.lambda.config.blocks.FormatterSettings
import com.lambda.config.editTypedSettings
import com.lambda.config.entries.onValueChange
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.withEdits
import com.lambda.event.events.ChatEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.util.FormattingUtils.format
import com.lambda.util.NamedEnum
import com.lambda.util.text.buildText
import com.lambda.util.text.literal
import com.lambda.util.text.styled
import com.lambda.util.text.text
import net.minecraft.util.Formatting
import java.awt.Color
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

@Suppress("unused")
object ChatTimestamp : Module(
	name = "ChatTimestamp",
	description = "Displays the time a message was sent next to it",
	tag = ModuleTag.CHAT,
) {
	private var color: Formatting by enumSetting("Color", Formatting.GRAY)
		.onValueChange { from, to -> if (to.colorIndex !in 0..15) color = from }
	val position by enumSetting("Position", Position.Before, "Where to place the timestamp relative to the message")
	private val brackets by enumSetting("Brackets", Brackets.Square, "Brackets around the timestamp")
	private val italic by boolSetting("Italic", false, "Renders the timestamp in italic font instead of normal font")
	private val javaColor: Color
		get() {
			val rgb = color.colorValue ?: return Color.GRAY
			return Color(rgb and 16777215)
		}

	val formatter by configBlock(FormatterSettings(this))
		.withEdits {
			hide(::localeEnum, ::sep, ::customSep, ::floatingPrecision)
			editTypedSettings(::timeFormat) { defaultValue(FormatterConfig.Time.IsoLocalTime) }
		}

	private val currentTime get() =
		ZonedDateTime.of(LocalDateTime.now(), ZoneId.systemDefault())
			.truncatedTo(ChronoUnit.SECONDS)

	init {
		listen<ChatEvent.Receive> {
			val formattedTime = "${brackets.open}${currentTime.format(formatter)}${brackets.close}"
			it.message = buildText {
				when (position) {
					Position.Before -> {
						styled(javaColor, italic = italic) { literal(formattedTime) }
						literal(" ")
						text(it.message)
					}
					Position.After -> {
						text(it.message)
						literal(" ")
						styled(javaColor, italic = italic) { literal(formattedTime) }
					}
				}
			}
		}
	}

	enum class Position(override val displayName: String) : NamedEnum {
		Before("Before Message"),
		After("After Message")
	}

	private enum class Brackets(
		override val displayName: String,
		val open: String,
		val close: String
	) : NamedEnum {
		None("None", "", ""),
		Square("Square []", "[", "]"),
		Round("Round ()", "(", ")"),
		Angle("Angle <>", "<", ">")
	}
}