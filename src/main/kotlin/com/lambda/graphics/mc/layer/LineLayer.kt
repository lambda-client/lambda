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

package com.lambda.graphics.mc.layer

import com.lambda.graphics.mc.LambdaRenderPipelines
import com.lambda.graphics.mc.LambdaVertexFormats
import com.mojang.blaze3d.pipeline.RenderPipeline
import net.minecraft.client.render.BufferBuilder
import org.lwjgl.system.MemoryUtil

data class LineVertex(
	val x: Float, val y: Float, val z: Float,
	val r: Int, val g: Int, val b: Int, val a: Int,
	val nx: Float, val ny: Float, val nz: Float,
	val lineWidth: Float
)

object LineLayer : RenderLayer<LineVertex, Unit>("Lines", 200) {
	override val pipeline: RenderPipeline get() = LambdaRenderPipelines.LINES
	override val outlinePipeline: RenderPipeline get() = LambdaRenderPipelines.OUTLINE_LINES

	override fun write(builder: BufferBuilder, vertices: List<LineVertex>) =
		vertices.forEach { v ->
			builder.vertex(v.x, v.y, v.z).color(v.r, v.g, v.b, v.a)
			builder.beginElement(LambdaVertexFormats.NORMAL_FLOAT).let { p ->
				if (p != -1L) {
					MemoryUtil.memPutFloat(p, v.nx)
					MemoryUtil.memPutFloat(p + 4, v.ny)
					MemoryUtil.memPutFloat(p + 8, v.nz)
				}
			}
			builder.beginElement(LambdaVertexFormats.LINE_WIDTH_FLOAT).let { p ->
				if (p != -1L) MemoryUtil.memPutFloat(p, v.lineWidth)
			}
		}
}
