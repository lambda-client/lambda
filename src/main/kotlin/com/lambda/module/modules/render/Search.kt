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
import com.lambda.config.Group
import com.lambda.config.blocks.ScreenLineSettings
import com.lambda.config.blocks.WorldLineSettings
import com.lambda.config.editTypedSettings
import com.lambda.config.entries.onValueChange
import com.lambda.config.forEachSetting
import com.lambda.config.hide
import com.lambda.config.settings.collections.blockCollectionSetting
import com.lambda.config.settings.collections.collectionSetting
import com.lambda.config.settings.collections.onDeselect
import com.lambda.config.settings.collections.onSelect
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.ComposeEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.renderer.ChunkedRenderer.Companion.chunkedRenderer
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.graphics.mc.renderer.RendererUtils.screenCenter
import com.lambda.graphics.mc.renderer.RendererUtils.worldToScreen
import com.lambda.graphics.util.DirectionMask
import com.lambda.graphics.util.DirectionMask.buildSideMesh
import com.lambda.graphics.util.DynamicAABB.Companion.interpolatedBox
import com.lambda.gui.component.ScreenLine
import com.lambda.gui.component.ScreenLines
import com.lambda.gui.core.observeSafe
import com.lambda.gui.render.ComposeLayer
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.EntityUtils.decorationEntityMap
import com.lambda.util.EntityUtils.entityGroup
import com.lambda.util.extension.blockColor
import com.lambda.util.extension.entityColor
import com.lambda.util.extension.getBlockState
import com.lambda.util.math.setAlpha
import com.lambda.util.math.toCompose
import com.lambda.util.world.toBlockPos
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.entity.Entity
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import java.awt.Color
import java.util.concurrent.ConcurrentHashMap

@Suppress("unused")
object Search : Module(
    name = "Search",
    description = "Highlight blocks within the rendered world",
    tag = ModuleTag.RENDER,
) {
    private const val FILL_GROUP = "Fill"
    private const val OUTLINE_GROUP = "Outline"
    private const val TRACERS_GROUP = "Tracers"

    private val blocks by blockCollectionSetting("Blocks", setOf(Blocks.CHEST, Blocks.ENDER_CHEST, Blocks.NETHER_PORTAL, Blocks.END_PORTAL, Blocks.END_PORTAL_FRAME, Blocks.END_GATEWAY), description = "Render blocks")
        .onSelect { rebuildMesh(this) }.onDeselect { rebuildMesh(this) }
    private val entities by collectionSetting("Entities", decorationEntityMap.values)
        .onSelect { rebuildMesh(this) }.onDeselect { rebuildMesh(this) }

    private val mesh by boolSetting("Mesh", true, "Connect similar adjacent blocks").onValueChange(::rebuildMesh)

    private val useNaturalColor by boolSetting("Use Natural Color", true, "Use the color of the block instead").onValueChange(::rebuildMesh)
    private val naturalColorAlpha by doubleSetting("Natural Color Alpha", 0.3, 0.1..1.0, 0.05) { useNaturalColor }.onValueChange(::rebuildMesh)
    private val naturalTracerAlpha by doubleSetting("Natural Tracer Alpha", 1.0, 0.1..1.0, 0.05) { useNaturalColor }.onValueChange(::rebuildMesh)
    private val minimumNaturalBrightness by intSetting("Min Brightness", 150, 0..255, 1) { useNaturalColor }.onValueChange(::rebuildMesh)

    @Group(FILL_GROUP) private var fill: Boolean by boolSetting("Fill", true, "Fill the faces of blocks").onValueChange(::rebuildMesh)
        .onValueChange { _, to -> if (!to) outline = true }
    @Group(FILL_GROUP) private val blockFillColor by colorSetting("Block Fill Color", Color(100, 150, 255, 51), "Color of the surfaces") { fill && !useNaturalColor }.onValueChange(::rebuildMesh)
    @Group(FILL_GROUP) private val entityFillColor by colorSetting("Entity Fill Color", Color(100, 150, 255, 51)) { fill && !useNaturalColor }.onValueChange(::rebuildMesh)

    @Group(OUTLINE_GROUP) private var outline: Boolean by boolSetting("Outline", true, "Draw the outlines of blocks").onValueChange(::rebuildMesh)
        .onValueChange { _, to -> if (!to) fill = true }
    @Group(OUTLINE_GROUP) private val blockLineColor by colorSetting("Block Line Color", Color(100, 150, 255, 128)) { outline && !useNaturalColor }.onValueChange(::rebuildMesh)
    @Group(OUTLINE_GROUP) private val entityOutlineColor by colorSetting("Entity Outline Color", Color(100, 150, 255, 128)) { outline && !useNaturalColor }.onValueChange(::rebuildMesh)

    @Group(OUTLINE_GROUP) private val blockOutlineMode by enumSetting("Block Outline Mode", DirectionMask.OutlineMode.And, "Outline mode") { outline }.onValueChange(::rebuildMesh)
    @Group(OUTLINE_GROUP) private val outlineConfig by configBlock(WorldLineSettings(this))
        .withEdits {
            hide(::startColor, ::endColor)
            forEachSetting {
                visibility { old -> { old() && outline } }
                onValueChange(::rebuildMesh)
            }
        }
    @Group(TRACERS_GROUP) private val tracers by boolSetting("Tracers", true, "Draw a line from your cursor to the highlighted position")
    @Group(TRACERS_GROUP) private val tracerConfig by configBlock(ScreenLineSettings(this))
        .withEdits {
            forEachSetting { visibility { old -> { old() && tracers } } }
            editTypedSettings(::startColor, ::endColor) {
                visibility { { !useNaturalColor } }
            }
        }

    private val tracerBlockPositions = ConcurrentHashMap<BlockPos, Pair<Vec3d, Pair<Color, Color>>>()
	private val tracerLayer: @Composable () -> Unit = { TracerLayer() }

    val chunkedRenderer = chunkedRenderer(
	    "Search Chunked Renderer",
	    { chunkPos -> if (tracers) tracerBlockPositions.keys.removeIf { it in chunkPos } },
	    { chunkPos -> if (tracers) tracerBlockPositions.keys.removeIf { it in chunkPos } }
	) { position ->
	    runSafe {
		    val pos = position.toBlockPos()
		    val state = blockState(pos)
		    if (state.block !in blocks) return@chunkedRenderer
		    val sides = if (mesh) {
			    buildSideMesh(position) {
				    world.getBlockState(it).block in blocks
			    }
		    } else DirectionMask.ALL

		    val lineColor = getBlockColor(state, position.toBlockPos())
		    val fillColor = Color(lineColor.red, lineColor.green, lineColor.blue, (naturalColorAlpha * 255).toInt())
		    val shape = state.getOutlineShape(world, pos)
		    val boxes =
			    if (shape.isEmpty) listOf(Box(pos))
			    else shape.boundingBoxes.map { it.offset(pos) }
		    if (tracers) {
			    val center = shape
				    .boundingBoxes
				    .reduce(Box::union)
				    .offset(pos)
				    .center
			    tracerBlockPositions[pos] = Pair(center, getTracerColors(lineColor))
		    }
		    box(
			    boxes,
			    sides.inv(),
			    if (useNaturalColor) fillColor else blockFillColor,
			    if (useNaturalColor) lineColor else blockLineColor
		    )
	    }
	}

    init {
        immediateRenderer("Search Immediate Renderer") {
			runSafe {
				world.entities.forEach { entity ->
					if (entity.entityGroup.nameToDisplayNameMap[entity::class.simpleName] in entities) {
						val entityColor = getEntityColor(entity)
						box(
							listOf(entity.interpolatedBox),
							DirectionMask.NONE,
							if (useNaturalColor) entityColor.setAlpha(naturalColorAlpha) else entityFillColor,
							if (useNaturalColor) entityColor else entityOutlineColor
						)
					}
				}
			}
        }

		listenUnsafe<ComposeEvent> {
			if (tracers && it.layer == ComposeLayer.WORLD) it.content(tracerLayer)
		}
    }

	@Composable
	private fun TracerLayer() {
		val lines by observeSafe { tracerLines() }
		ScreenLines { lines.orEmpty() }
	}

	private fun SafeContext.tracerLines() =
		buildList {
			val width = tracerConfig.width
			val center = screenCenter
			fun tracer(position: Vec3d, colors: Pair<Color, Color>) {
				val end = worldToScreen(position) ?: return
				val startColor =
					if (useNaturalColor) colors.first
					else tracerConfig.startColor
				val endColor =
					if (useNaturalColor) colors.second
					else tracerConfig.endColor
				add(ScreenLine(center, end, startColor.toCompose(), endColor.toCompose(), width))
			}
			world.entities.forEach { entity ->
				if (entity.entityGroup.nameToDisplayNameMap[entity::class.simpleName] !in entities) return@forEach
				tracer(entity.interpolatedBox.center, getTracerColors(getEntityColor(entity)))
			}
			tracerBlockPositions.values.forEach { tracer(it.first, it.second) }
		}

	private fun RenderBuilder.box(boxes: List<Box>, ignoreSides: Int, fillColor: Color, lineColor: Color) {
		boxes.forEach { box ->
			box(box, outlineConfig) {
				hideSides(ignoreSides)
				if (fill) fillColor(fillColor) else hideFill()
				if (!outline) hideOutline()
				else {
					outlineColor(lineColor)
					outlineConfig.getDashStyle()?.let { lineDashStyle(it) }
					outlineMode(blockOutlineMode)
				}
			}
		}
	}

	private fun getTracerColors(naturalColor: Color): Pair<Color, Color> =
		if (useNaturalColor) {
			val adjustedNaturalColor = naturalColor.setAlpha(naturalTracerAlpha)
			Pair(adjustedNaturalColor, adjustedNaturalColor)
		} else Pair(tracerConfig.startColor, tracerConfig.endColor)

	private fun getEntityColor(entity: Entity) =
		entityColor(entity).ensureMinBrightness(minimumNaturalBrightness)

	private fun SafeContext.getBlockColor(state: BlockState, pos: BlockPos) =
		blockColor(state, pos).ensureMinBrightness(minimumNaturalBrightness)

	/**
	 * Ensures a color meets the minimum brightness threshold.
	 * If the color is too dark, scales up the RGB values proportionally.
	 */
	private fun Color.ensureMinBrightness(minBrightness: Int): Color {
		if (minBrightness <= 0) return this

		val brightness = maxOf(red, green, blue)
		if (brightness >= minBrightness) return this
		if (brightness == 0) return Color(minBrightness, minBrightness, minBrightness, alpha)

		val scale = minBrightness.toFloat() / brightness
		return Color(
			(red * scale).toInt().coerceIn(0, 255),
			(green * scale).toInt().coerceIn(0, 255),
			(blue * scale).toInt().coerceIn(0, 255),
			alpha
		)
	}

	private fun rebuildMesh(ctx: SafeContext, from: Any? = null, to: Any? = null): Unit = chunkedRenderer.rebuild()
}
