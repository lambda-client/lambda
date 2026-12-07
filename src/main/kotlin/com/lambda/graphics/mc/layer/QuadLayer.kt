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

data class QuadVertex(
	val x: Float, val y: Float, val z: Float,
	val r: Int, val g: Int, val b: Int, val a: Int
)

object QuadLayer : RenderLayer<QuadVertex, Unit>("Quads", 100) {
	override val pipeline: RenderPipeline get() = LambdaRenderPipelines.QUADS
	override val outlinePipeline: RenderPipeline get() = LambdaRenderPipelines.OUTLINE_QUADS

	override fun write(builder: BufferBuilder, vertices: List<QuadVertex>) =
		vertices.forEachIndexed { index, v ->
			val first = index - (index % 4)
			builder.vertex(v.x, v.y, v.z).color(v.r, v.g, v.b, v.a)
			LambdaVertexFormats.QUAD_CORNER_ELEMENTS.forEachIndexed { step, element ->
				val corner = vertices.getOrElse(first + ((index % 4 + step + 1) % 4)) { v }
				val p = builder.beginElement(element)
				if (p != -1L) {
					MemoryUtil.memPutFloat(p, corner.x)
					MemoryUtil.memPutFloat(p + 4, corner.y)
					MemoryUtil.memPutFloat(p + 8, corner.z)
				}
			}
		}
}
