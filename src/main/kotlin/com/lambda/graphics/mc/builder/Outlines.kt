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

import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import com.lambda.graphics.outline.OutlineHandler
import com.lambda.graphics.outline.OutlineStyle
import net.minecraft.entity.Entity
import net.minecraft.util.math.BlockPos

@JvmName("outline1")
@RenderDsl
fun RenderBuilder.outline(
	entity: Entity,
	style: OutlineStyle
) = OutlineHandler.setEntityOutline(entity.id, style, depthTest = depthTest)

@JvmName("outlines1")
@RenderDsl
fun RenderBuilder.outlines(
	entities: Iterable<Entity>,
	style: OutlineStyle
) = entities.forEach {
	OutlineHandler.setEntityOutline(it.id, style, depthTest = depthTest)
}

@JvmName("outline2")
@RenderDsl
fun RenderBuilder.outline(
	pos: BlockPos,
	style: OutlineStyle
) = OutlineHandler.setBlockOutline(pos, style, depthTest = depthTest)

@JvmName("outlines2")
@RenderDsl
fun RenderBuilder.outlines(
	positions: Iterable<BlockPos>,
	style: OutlineStyle
) = positions.forEach {
	OutlineHandler.setBlockOutline(it, style, depthTest = depthTest)
}
