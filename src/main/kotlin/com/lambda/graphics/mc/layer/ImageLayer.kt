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
import com.lambda.graphics.texture.LambdaImageAtlas
import com.mojang.blaze3d.pipeline.RenderPipeline
import net.minecraft.client.render.BufferBuilder
import org.lwjgl.system.MemoryUtil

data class ImageVertex(
	val localX: Float, val localY: Float,
	val u: Float, val v: Float,
	val r: Int, val g: Int, val b: Int, val a: Int,
	val anchorX: Float, val anchorY: Float, val anchorZ: Float,
	val scale: Float,
	val billboardFlag: Float
)

object ImageLayer : TexturedLayer<ImageVertex>("Images", 400) {
	override val pipeline: RenderPipeline get() = LambdaRenderPipelines.IMAGES
	override val outlinePipeline: RenderPipeline get() = LambdaRenderPipelines.OUTLINE_IMAGES

	override fun prepare() = LambdaImageAtlas.processPendingLoads()

	override fun write(builder: BufferBuilder, vertices: List<ImageVertex>) =
		vertices.forEach { v ->
			builder.vertex(v.localX, v.localY, 0f).texture(v.u, v.v).color(v.r, v.g, v.b, v.a)
			builder.beginElement(LambdaVertexFormats.ANCHOR_ELEMENT).let { p ->
				if (p != -1L) {
					MemoryUtil.memPutFloat(p, v.anchorX)
					MemoryUtil.memPutFloat(p + 4, v.anchorY)
					MemoryUtil.memPutFloat(p + 8, v.anchorZ)
				}
			}
			builder.beginElement(LambdaVertexFormats.BILLBOARD_DATA_ELEMENT).let { p ->
				if (p != -1L) {
					MemoryUtil.memPutFloat(p, v.scale)
					MemoryUtil.memPutFloat(p + 4, v.billboardFlag)
				}
			}
		}
}
