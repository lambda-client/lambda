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

package com.lambda.module.modules.render

import com.lambda.config.settings.collections.collectionSetting
import com.lambda.event.events.ClientEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import net.minecraft.registry.Registries
import net.minecraft.util.Identifier

@Suppress("unused")
object SoundBlocker : Module(
	name = "SoundBlocker",
	description = "Blocks specific Minecraft sounds from playing",
	tag = ModuleTag.RENDER
) {
	private val allSounds: Set<String> =
		Registries.SOUND_EVENT.ids
			.map(::formatSoundId)
			.sorted()
			.toSet()

	private val sounds by collectionSetting("Sounds", emptySet(), allSounds, "Sounds to block from playing")

	init {
		listen<ClientEvent.Sound> { event ->
			if (formatSoundId(event.sound.id) in sounds) {
				event.cancel()
			}
		}
	}

	private fun formatSoundId(id: Identifier): String =
		if (id.namespace == Identifier.DEFAULT_NAMESPACE) id.path else id.toString()
}
