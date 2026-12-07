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

import com.lambda.config.Group
import com.lambda.config.Tab
import com.lambda.config.blocks.EntityColorSettings
import com.lambda.config.blocks.EntitySelectionSettings
import com.lambda.config.blocks.OutlineSettings
import com.lambda.config.blocks.WorldLineSettings
import com.lambda.config.entries.onValueChange
import com.lambda.config.forEachSetting
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.withEdits
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.builder.outline
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.graphics.util.DynamicAABB.Companion.interpolatedBox
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.NamedEnum
import com.lambda.util.math.setAlpha
import net.minecraft.block.entity.BlockEntity
import net.minecraft.entity.Entity
import net.minecraft.util.math.Box
import java.awt.Color

@Suppress("unused")
object Esp : Module(
	name = "ESP",
	description = "Highlight entities with smooth interpolated rendering",
	tag = ModuleTag.RENDER
) {
	private enum class EspMode {
		Shader,
		Box,
		//ToDo: Implement
//		Frame
	}

	private const val GENERAL_TAB = "General"
	private const val ENTITIES_TAB = "Entities"
	private const val COLORS_TAB = "Colors"

	private const val BOX_OUTLINE_GROUP = "Outline"

	private enum class BoxGroup(override val displayName: String) : NamedEnum {
		Fill("Fill"),
		Outline("Outline")
	}

	@Tab(GENERAL_TAB) private val mode by enumSetting("Mode", EspMode.Shader)
	@Tab(GENERAL_TAB) private val depthTest by boolSetting("Depth Test", false, "Blend ESP renders into the world")

	//Shader Outline
	@Tab(GENERAL_TAB) private val outlineStyle by configBlock(OutlineSettings(this))
		.withEdits { forEachSetting { visibility { old -> { old() && mode == EspMode.Shader } } } }

	//Box
	@Tab(GENERAL_TAB) private var drawFilled: Boolean by boolSetting("Box Fill", true, "Fill entity boxes") { mode == EspMode.Box }
		.onValueChange { _, to -> if (!to && !drawOutline) drawOutline = true }
	@Tab(GENERAL_TAB) private val fillAlpha by doubleSetting("Filled Alpha", 0.2, 0.0..1.0, 0.05) { mode == EspMode.Box && drawFilled }
	@Tab(GENERAL_TAB) @Group(BOX_OUTLINE_GROUP) private var drawOutline: Boolean by boolSetting("Box Outline", true, "Draw box outlines") { mode == EspMode.Box }
		.onValueChange { _, to -> if (!to && !drawFilled) drawFilled = true }
	@Tab(GENERAL_TAB) @Group(BOX_OUTLINE_GROUP) private val outlineAlpha by doubleSetting("Outline Alpha", 0.8, 0.0..1.0, 0.05) { mode == EspMode.Box && drawOutline }
	@Tab(GENERAL_TAB) @Group(BOX_OUTLINE_GROUP) private val boxOutlineSettings by configBlock(WorldLineSettings(this))
		.withEdits {
			forEachSetting { visibility { old -> { old() && mode == EspMode.Box && drawOutline } } }
			hide(::color)
		}

	@Tab(ENTITIES_TAB) private val entitySettings by configBlock(EntitySelectionSettings(this))
	@Tab(COLORS_TAB) private val entityColors by configBlock(EntityColorSettings(this))

	init {
		immediateRenderer("EntityESP Immediate Renderer", depthTest = { depthTest }) {
			runSafe {
				world.entities.forEach { entity ->
					if (!entitySettings.isSelected(entity)) return@forEach
					if (entity === player && !mc.gameRenderer.camera.isThirdPerson) return@forEach
					val color = entityColors.getColor(entity)
					drawEsp<Entity>(
						entity,
						color,
						{ outline(it, outlineStyle.toStyle(color)) },
						{ listOf(it.interpolatedBox) }
					)
				}
				val chunks = world.chunkManager.chunks.chunks
				(0 until chunks.length()).forEach { chunk ->
					chunks.get(chunk)?.blockEntities?.values?.forEach { blockEntity ->
						if (!entitySettings.isSelected(blockEntity)) return@forEach
						val color = entityColors.getColor(blockEntity)
						drawEsp<BlockEntity>(
							blockEntity,
							color,
							{ outline(it.pos, outlineStyle.toStyle(color)) },
							{ entity ->
								entity.cachedState.getOutlineShape(world, entity.pos).boundingBoxes.map { box ->
									box.offset(entity.pos)
								}
							}
						)
					}
				}
			}
		}
	}

	private fun <T> RenderBuilder.drawEsp(
		entity: T,
		color: Color,
		outline: RenderBuilder.(T) -> Unit,
		boxes: (T) -> Collection<Box>
	) {
		when (mode) {
			EspMode.Shader -> outline(entity)
			EspMode.Box -> {
				boxes(entity).forEach { box ->
					box(box, boxOutlineSettings) {
						if (!drawFilled) hideFill()
						else if (!drawOutline) hideOutline()
						colors(color.setAlpha(fillAlpha), color.setAlpha(outlineAlpha))
					}
				}
			}
		}
	}
}
