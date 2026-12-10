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

import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.context.SafeContext
import com.lambda.event.events.ChatEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.util.NamedEnum
import com.lambda.util.text.buildText
import com.lambda.util.text.literal
import com.lambda.util.text.text
import com.mojang.authlib.GameProfile
import net.minecraft.component.type.ProfileComponent
import net.minecraft.text.Text
import net.minecraft.text.`object`.PlayerTextObjectContents

@Suppress("unused")
object PlayerHeads : Module(
	name = "PlayerHeads",
	description = "Displays player heads next to chat messages",
	tag = ModuleTag.CHAT
) {
	private val position by enumSetting("Position", Position.Before, "Where to place the player head relative to the message")
	private val timestampOrder by enumSetting("Timestamp Order", TimestampOrder.AfterTimestamp, "Whether the head appears before or after ChatTimestamp") {
		position == Position.Before && ChatTimestamp.isEnabled && ChatTimestamp.position == ChatTimestamp.Position.Before
	}
	private val hatLayer by boolSetting("Hat Layer", true, "Shows the outer hat/overlay layer on player heads")

	private val angleBracketRegex = Regex("""^<([A-Za-z0-9_]{3,16})>""")
	private val whisperRegex = Regex("""^(?:From|To)\s+([A-Za-z0-9_]{3,16})(?:\s*:|\s+whispers)""", RegexOption.IGNORE_CASE)
	private val prefixNameRegex = Regex("""^(?:\[[^\]]*\]\s*)*([A-Za-z0-9_]{3,16})(?:\s*[:»>]|\s+whispers)""")

	private var pendingEvent: ChatEvent.Receive? = null
	private var pendingProfile: GameProfile? = null

	init {
		// Runs before ChatTimestamp (priority 0) to detect the sender from the raw message
		listen<ChatEvent.Receive>({ 10 }) { event ->
			val profile = findSenderProfile(event.message.string) ?: return@listen
			val applyAfterTimestamp =
				position == Position.Before &&
					timestampOrder == TimestampOrder.BeforeTimestamp &&
					ChatTimestamp.isEnabled &&
					ChatTimestamp.position == ChatTimestamp.Position.Before

			if (applyAfterTimestamp) {
				pendingEvent = event
				pendingProfile = profile
			} else {
				event.message = applyHead(event.message, profile)
			}
		}

		// Runs after ChatTimestamp (priority 0) when the head should appear before the timestamp
		listen<ChatEvent.Receive>({ -10 }) { event ->
			val profile = if (pendingEvent === event) pendingProfile else null
			pendingEvent = null
			pendingProfile = null
			if (profile != null) {
				event.message = applyHead(event.message, profile)
			}
		}
	}

	private fun applyHead(message: Text, profile: GameProfile): Text {
		val head = Text.`object`(PlayerTextObjectContents(ProfileComponent.ofStatic(profile), hatLayer))
		return buildText {
			when (position) {
				Position.Before -> {
					text(head)
					literal(" ")
					text(message)
				}
				Position.After -> {
					text(message)
					literal(" ")
					text(head)
				}
			}
		}
	}

	private fun SafeContext.findSenderProfile(raw: String): GameProfile? {
		val text = raw.trimStart()
		if (text.isEmpty()) return null

		val entries = connection.playerList
		if (entries.isEmpty()) return null

		val candidates = listOfNotNull(
			angleBracketRegex.find(text)?.groupValues?.getOrNull(1),
			whisperRegex.find(text)?.groupValues?.getOrNull(1),
			prefixNameRegex.find(text)?.groupValues?.getOrNull(1)
		)

		for (candidate in candidates) {
			entries.firstOrNull { it.profile.name.equals(candidate, ignoreCase = true) }?.let { return it.profile }
		}

		// Fallback: check if the message starts with an online player's name followed by a delimiter
		val prefix = text.take(40)
		return entries
			.sortedByDescending { it.profile.name.length }
			.firstOrNull { entry ->
				val name = entry.profile.name
				val idx = prefix.indexOf(name, ignoreCase = true)
				if (idx < 0) return@firstOrNull false
				val beforeOk = idx == 0 || !prefix[idx - 1].isLetterOrDigit() && prefix[idx - 1] != '_'
				val afterIdx = idx + name.length
				val afterOk = afterIdx >= prefix.length || !prefix[afterIdx].isLetterOrDigit() && prefix[afterIdx] != '_'
				beforeOk && afterOk
			}
			?.profile
	}

	private enum class Position(override val displayName: String) : NamedEnum {
		Before("Before Message"),
		After("After Message")
	}

	private enum class TimestampOrder(override val displayName: String) : NamedEnum {
		BeforeTimestamp("Before Timestamp"),
		AfterTimestamp("After Timestamp")
	}
}
