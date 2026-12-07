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
import com.lambda.config.blocks.WorldLineSettings
import com.lambda.config.entries.onValueChange
import com.lambda.config.forEachSetting
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.renderer.ChunkedRenderer.Companion.chunkedRenderer
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.math.setAlpha
import com.lambda.util.world.toBlockPos
import net.minecraft.block.Blocks
import net.minecraft.block.entity.BeaconBlockEntity
import net.minecraft.block.entity.BlockEntity
import net.minecraft.util.math.Box
import java.awt.Color

@Suppress("unused")
object RadiusESP : Module(
	name = "RadiusESP",
	description = "Shows the radius for blocks with abnormal functionality",
	tag = ModuleTag.RENDER
) {
	private const val RENDER_GROUP = "Render"
	private const val OUTLINE_GROUP = "Outline"

	private val beacons by boolSetting("Beacons", true).onValueChange(::rebuildMesh)
	private val showMaxBeaconRange by boolSetting("Show Max Beacon Range", true) { beacons }.onValueChange(::rebuildMesh)
	private val spawners by boolSetting("Spawners", true).onValueChange(::rebuildMesh)

	@Group(RENDER_GROUP) private val beaconColor by colorSetting("Beacon Color", Color(0, 255, 255, 255)) { beacons }.onValueChange(::rebuildMesh)
	@Group(RENDER_GROUP) private val spawnerColor by colorSetting("Spawner Color", Color(255, 0, 0, 255)) { spawners }.onValueChange(::rebuildMesh)
	@Group(RENDER_GROUP) private var fill: Boolean by boolSetting("Box Fill", true).onValueChange(::rebuildMesh)
		.onValueChange { _, to -> if (!to) outline = true }
	@Group(RENDER_GROUP) private var outline: Boolean by boolSetting("Box Outline", true).onValueChange(::rebuildMesh)
		.onValueChange { _, to -> if (!to) fill = true }
	@Group(RENDER_GROUP) private val fillAlpha by doubleSetting("Fill Alpha", 0.1, 0.0..1.0, 0.01).onValueChange(::rebuildMesh)
	@Group(RENDER_GROUP, OUTLINE_GROUP) private val worldLineConfig by configBlock(WorldLineSettings(this))
		.withEdits {
			hide(::color)
			forEachSetting {
				visibility { old -> { old() && outline } }
				onValueChange(::rebuildMesh)
			}
		}

	private val chunkedRenderer = chunkedRenderer("RadiusESP Chunked Renderer") { pos ->
		runSafe {
			val blockPos = pos.toBlockPos()
			val blockState = blockState(blockPos)
			if (blockState.block === Blocks.SPAWNER && spawners) {
				val center = blockPos.toCenterPos()
				val box = Box(center, center).expand(16.0)
				renderBox(box, spawnerColor)
			}
		}
	}

	init {
		immediateRenderer("RadiusESP Immediate Renderer") {
			if (!beacons) return@immediateRenderer
			runSafe {
				val chunks = world.chunkManager.chunks.chunks
				(0 until chunks.length()).forEach { chunk ->
					chunks.get(chunk)?.blockEntities?.values?.forEach { blockEntity ->
						val beacon = blockEntity as? BeaconBlockEntity ?: return@forEach
						val level = beacon.level
						if (!showMaxBeaconRange) {
							withBeaconBox(blockEntity, level) { box ->
								renderBox(box, beaconColor)
							}
							return@runSafe
						}

						withBeaconBox(blockEntity, 4) { box ->
							renderBox(box, beaconColor)
						}
					}
				}
			}
		}
	}

	private fun SafeContext.withBeaconBox(blockEntity: BlockEntity, level: Int, block: (Box) -> Unit) {
		val radius = (level * 10) + 10.0
		val box =
			Box(blockEntity.pos).expand(radius)
				.stretch(0.0, world.height.toDouble(), 0.0)
		block(box)
	}

	private fun RenderBuilder.renderBox(
		box: Box,
		color: Color
	) = box(box, worldLineConfig) {
		colors(color.setAlpha(fillAlpha), color)
		if (!fill) hideFill()
		if (!outline) hideOutline()
	}

	private fun rebuildMesh(ctx: SafeContext, from: Any? = null, to: Any? = null): Unit = chunkedRenderer.rebuild()
}