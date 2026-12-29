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

package com.lambda.graphics.mc.builder

import com.lambda.config.blocks.LineConfig
import com.lambda.context.SafeContext
import com.lambda.graphics.mc.BoxBuilder
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import com.lambda.graphics.util.DirectionMask
import com.lambda.graphics.util.DirectionMask.hasDirection
import com.lambda.util.BlockUtils.blockState
import net.minecraft.block.BlockState
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box

@RenderDsl
fun RenderBuilder.box(
	box: Box,
	lineConfig: LineConfig? = null,
	builder: (BoxBuilder.() -> Unit)? = null
) {
	val boxBuilder = BoxBuilder(lineConfig).apply { builder?.invoke(this) }
	if (boxBuilder.fillSides != DirectionMask.NONE) boxQuads(boxBuilder, box)
	if (boxBuilder.outlineSides != DirectionMask.NONE) boxOutline(boxBuilder, box)
}

@RenderDsl
context(safeContext: SafeContext)
fun RenderBuilder.boxes(
	pos: BlockPos,
	state: BlockState,
	lineConfig: LineConfig? = null,
	builder: (BoxBuilder.() -> Unit)? = null
) = with(safeContext) {
	val boxes = state.getOutlineShape(world, pos).boundingBoxes.map { it.offset(pos) }
	val boxBuilder = BoxBuilder(lineConfig).apply { builder?.invoke(this) }
	boxes.forEach { box ->
		if (boxBuilder.fillSides != DirectionMask.NONE) boxQuads(boxBuilder, box)
		if (boxBuilder.outlineSides != DirectionMask.NONE) boxOutline(boxBuilder, box)
	}
}

@RenderDsl
fun RenderBuilder.box(
	pos: BlockPos,
	lineConfig: LineConfig? = null,
	builder: (BoxBuilder.() -> Unit)? = null
) = box(Box(pos), lineConfig, builder)

@RenderDsl
context(safeContext: SafeContext)
fun RenderBuilder.boxes(
	pos: BlockPos,
	lineConfig: LineConfig? = null,
	builder: (BoxBuilder.() -> Unit)? = null
) = boxes(pos, safeContext.blockState(pos), lineConfig, builder)

private fun RenderBuilder.boxQuads(boxBuilder: BoxBuilder, box: Box) = with(boxBuilder) {
	if (fillSides.hasDirection(DirectionMask.EAST)) {
		filledQuadGradient(
			box.maxX, box.minY, box.minZ, fillBottomNorthEast,
			box.maxX, box.maxY, box.minZ, fillTopNorthEast,
			box.maxX, box.maxY, box.maxZ, fillTopSouthEast,
			box.maxX, box.minY, box.maxZ, fillBottomSouthEast
		)
	}
	if (fillSides.hasDirection(DirectionMask.WEST)) {
		filledQuadGradient(
			box.minX, box.minY, box.minZ, fillBottomNorthWest,
			box.minX, box.minY, box.maxZ, fillBottomSouthWest,
			box.minX, box.maxY, box.maxZ, fillTopSouthWest,
			box.minX, box.maxY, box.minZ, fillTopNorthWest
		)
	}
	if (fillSides.hasDirection(DirectionMask.UP)) {
		filledQuadGradient(
			box.minX, box.maxY, box.minZ, fillTopNorthWest,
			box.minX, box.maxY, box.maxZ, fillTopSouthWest,
			box.maxX, box.maxY, box.maxZ, fillTopSouthEast,
			box.maxX, box.maxY, box.minZ, fillTopNorthEast
		)
	}
	if (fillSides.hasDirection(DirectionMask.DOWN)) {
		filledQuadGradient(
			box.minX, box.minY, box.minZ, fillBottomNorthWest,
			box.maxX, box.minY, box.minZ, fillBottomNorthEast,
			box.maxX, box.minY, box.maxZ, fillBottomSouthEast,
			box.minX, box.minY, box.maxZ, fillBottomSouthWest
		)
	}
	if (fillSides.hasDirection(DirectionMask.SOUTH)) {
		filledQuadGradient(
			box.minX, box.minY, box.maxZ, fillBottomSouthWest,
			box.maxX, box.minY, box.maxZ, fillBottomSouthEast,
			box.maxX, box.maxY, box.maxZ, fillTopSouthEast,
			box.minX, box.maxY, box.maxZ, fillTopSouthWest
		)
	}
	if (fillSides.hasDirection(DirectionMask.NORTH)) {
		filledQuadGradient(
			box.minX, box.minY, box.minZ, fillBottomNorthWest,
			box.minX, box.maxY, box.minZ, fillTopNorthWest,
			box.maxX, box.maxY, box.minZ, fillTopNorthEast,
			box.maxX, box.minY, box.minZ, fillBottomNorthEast
		)
	}
}

private fun RenderBuilder.boxOutline(boxBuilder: BoxBuilder, box: Box) = with(boxBuilder) {
	val hasEast = outlineSides.hasDirection(DirectionMask.EAST)
	val hasWest = outlineSides.hasDirection(DirectionMask.WEST)
	val hasUp = outlineSides.hasDirection(DirectionMask.UP)
	val hasDown = outlineSides.hasDirection(DirectionMask.DOWN)
	val hasSouth = outlineSides.hasDirection(DirectionMask.SOUTH)
	val hasNorth = outlineSides.hasDirection(DirectionMask.NORTH)

	if (outlineMode.check(hasUp, hasNorth)) {
		line(
			box.minX, box.maxY, box.minZ,
			box.maxX, box.maxY, box.minZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasUp, hasSouth)) {
		line(
			box.minX, box.maxY, box.maxZ,
			box.maxX, box.maxY, box.maxZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasUp, hasWest)) {
		line(
			box.minX, box.maxY, box.minZ,
			box.minX, box.maxY, box.maxZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasUp, hasEast)) {
		line(
			box.maxX, box.maxY, box.maxZ,
			box.maxX, box.maxY, box.minZ,
			lineColor, lineWidth
		)
	}

	if (outlineMode.check(hasDown, hasNorth)) {
		line(
			box.minX, box.minY, box.minZ,
			box.maxX, box.minY, box.minZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasDown, hasSouth)) {
		line(
			box.minX, box.minY, box.maxZ,
			box.maxX, box.minY, box.maxZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasDown, hasWest)) {
		line(
			box.minX, box.minY, box.minZ,
			box.minX, box.minY, box.maxZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasDown, hasEast)) {
		line(
			box.maxX, box.minY, box.minZ,
			box.maxX, box.minY, box.maxZ,
			lineColor, lineWidth
		)
	}

	if (outlineMode.check(hasWest, hasNorth)) {
		line(
			box.minX, box.maxY, box.minZ,
			box.minX, box.minY, box.minZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasNorth, hasEast)) {
		line(
			box.maxX, box.maxY, box.minZ,
			box.maxX, box.minY, box.minZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasEast, hasSouth)) {
		line(
			box.maxX, box.maxY, box.maxZ,
			box.maxX, box.minY, box.maxZ,
			lineColor, lineWidth
		)
	}
	if (outlineMode.check(hasSouth, hasWest)) {
		line(
			box.minX, box.maxY, box.maxZ,
			box.minX, box.minY, box.maxZ,
			lineColor, lineWidth
		)
	}
}
