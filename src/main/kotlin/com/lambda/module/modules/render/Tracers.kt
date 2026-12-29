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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import com.lambda.config.Group
import com.lambda.config.Tab
import com.lambda.config.blocks.EntityColorSettings
import com.lambda.config.blocks.EntitySelectionSettings
import com.lambda.config.blocks.ScreenLineSettings
import com.lambda.config.editSetting
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.ComposeEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.renderer.RendererUtils.isInFrontOfCamera
import com.lambda.graphics.mc.renderer.RendererUtils.screenCenter
import com.lambda.graphics.mc.renderer.RendererUtils.worldToScreen
import com.lambda.gui.component.ScreenLine
import com.lambda.gui.component.ScreenLines
import com.lambda.gui.core.observeSafe
import com.lambda.gui.render.ComposeLayer
import com.lambda.interaction.handler.handlers.FriendHandler.isFriend
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.util.extension.prevPos
import com.lambda.util.extension.tickDelta
import com.lambda.util.math.lerp
import com.lambda.util.math.toCompose
import net.minecraft.client.network.OtherClientPlayerEntity

@Suppress("unused")
object Tracers : Module(
	name = "Tracers",
	description = "Draws lines to entities within the world",
	tag = ModuleTag.RENDER
) {
	private const val GENERAL_TAB = "General"
	private const val ENTITY_TAB = "Entities"
	private const val COLORS_TAB = "Colors"

	@Tab(GENERAL_TAB) private val target by enumSetting("Target", TracerMode.Feet)
	@Tab(GENERAL_TAB) private val stem by boolSetting("Stem", true)

	private const val FRIENDS_LINE_GROUP = "Friends"
	private const val OTHERS_LINE_GROUP = "Others"

	@Tab(GENERAL_TAB) @Group(FRIENDS_LINE_GROUP) private val friendLineConfig by configBlock(ScreenLineSettings(this))
		.withEdits { hide(::color) }
	@Tab(GENERAL_TAB) @Group(OTHERS_LINE_GROUP) private val otherLineConfig by configBlock(ScreenLineSettings(this))
		.withEdits { hide(::color) }

	@Tab(ENTITY_TAB) private val entitySettings by configBlock(EntitySelectionSettings(this))
		.withEdits {
			hide(::enableBlockEntities, ::blockEntities)
			::enableMiscEntities.editSetting { defaultValue(false) }
			::miscEntities.editSetting { defaultValue(mutableSetOf()) }
		}
	@Tab(COLORS_TAB) private val entityColors by configBlock(EntityColorSettings(this))

	private val layer: @Composable () -> Unit = { Layer() }

	init {
		listenUnsafe<ComposeEvent> {
			if (it.layer == ComposeLayer.WORLD) it.content(layer)
		}
	}

	@Composable
	private fun Layer() {
		val lines by observeSafe { lines() }
		ScreenLines { lines.orEmpty() }
	}

	private fun SafeContext.lines() =
		buildList {
			val friendWidth = friendLineConfig.widthSetting.dp
			val otherWidth = otherLineConfig.widthSetting.dp
			val center = screenCenter
			world.entities.forEach { entity ->
				if (entity === player && !mc.gameRenderer.camera.isThirdPerson) return@forEach
				if (!entitySettings.isSelected(entity)) return@forEach
				val color = entityColors.getColor(entity).toCompose()
				val width =
					if (entity is OtherClientPlayerEntity && entity.isFriend) friendWidth
					else otherWidth
				val lerpedPos = lerp(mc.tickDelta, entity.prevPos, entity.pos)
				val lerpedEyePos = lerpedPos.add(0.0, entity.standingEyeHeight.toDouble(), 0.0)
				val targetPos =
					when (target) {
						TracerMode.Feet -> lerpedPos
						TracerMode.Middle -> lerpedPos.add(0.0, entity.standingEyeHeight / 2.0, 0.0)
						TracerMode.Eyes -> lerpedEyePos
					}
				val to = worldToScreen(targetPos) ?: return@forEach
				add(ScreenLine(center, to, color, color, width))
				if (!stem || (!isInFrontOfCamera(lerpedPos) && !isInFrontOfCamera(lerpedEyePos))) return@forEach
				val lower =
					if (target == TracerMode.Feet) to
					else worldToScreen(lerpedPos) ?: return@forEach
				val upper =
					if (target == TracerMode.Eyes) to
					else worldToScreen(lerpedEyePos) ?: return@forEach
				add(ScreenLine(lower, upper, color, color, width))
			}
		}

	private enum class TracerMode {
		Feet,
		Middle,
		Eyes
	}
}