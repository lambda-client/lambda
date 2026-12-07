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

package com.lambda.graphics.mc

import com.lambda.Lambda.mc
import com.lambda.graphics.mc.layer.RenderLayer
import com.lambda.graphics.mc.renderer.RendererUtils
import com.lambda.graphics.mc.renderer.upload
import com.lambda.graphics.outline.OutlineStyle
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.systems.RenderPass
import com.mojang.blaze3d.systems.RenderSystem
import org.lwjgl.system.MemoryUtil
import java.util.*

class RegionRenderer {
	private var batches: Map<RenderLayer<*, *>, List<UploadedBatch>> = emptyMap()
	private var outlinedBatches: Map<Int, Map<RenderLayer<*, *>, List<UploadedBatch>>> = emptyMap()
	private var customOutlineStyles: Map<Int, OutlineStyle> = emptyMap()

	val layers: Set<RenderLayer<*, *>> get() = batches.keys

	fun upload(collector: RegionVertexCollector) {
		val result = collector.build()

		closeBuffers()
		batches = uploadBatches(result.batches, "")
		outlinedBatches = result.outlined.mapValues { (id, built) -> uploadBatches(built, " Outlined ($id)") }
		customOutlineStyles = result.customOutlineStyles
	}

	private fun uploadBatches(built: List<BuiltBatch>, suffix: String) = built
		.map { batch ->
			val label = "Lambda ${batch.layer.name}$suffix Buffer"
			val buffer =
				RenderSystem.getDevice().createBuffer(
					{ label },
					GpuBuffer.USAGE_VERTEX or GpuBuffer.USAGE_COPY_DST,
					batch.buffer.remaining().toLong()
				)
			buffer.upload(batch.buffer)
			MemoryUtil.memFree(batch.buffer)
			UploadedBatch(batch.layer, batch.key, buffer, batch.indexCount)
		}
		.groupBy { it.layer }

	private fun closeBuffers() {
		batches.values.forEach { layerBatches -> layerBatches.forEach { it.buffer.close() } }
		outlinedBatches.values.forEach { outlined ->
			outlined.values.forEach { layerBatches -> layerBatches.forEach { it.buffer.close() } }
		}
	}

	fun getOutlineIds(): Set<Int> = outlinedBatches.keys

	fun getOutlineStyle(id: Int): OutlineStyle? = customOutlineStyles[id]

	fun outlinedLayers(id: Int): Set<RenderLayer<*, *>> = outlinedBatches[id]?.keys ?: emptySet()

	fun render(renderPass: RenderPass, layer: RenderLayer<*, *>) {
		batches[layer]?.forEach { draw(renderPass, it) }
	}

	fun renderOutlined(renderPass: RenderPass, layer: RenderLayer<*, *>, id: Int) {
		outlinedBatches[id]?.get(layer)?.forEach { draw(renderPass, it) }
	}

	private fun draw(renderPass: RenderPass, batch: UploadedBatch) {
		if (batch.indexCount == 0) return
		if (!batch.layer.bindAny(renderPass, batch.key)) return

		renderPass.setVertexBuffer(0, batch.buffer)
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(batch.layer.pipeline.vertexFormatMode)
		val indexBuffer = shapeIndexBuffer.getIndexBuffer(batch.indexCount)

		renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
		renderPass.drawIndexed(0, 0, batch.indexCount, 1)
	}

	fun clearData() {
		closeBuffers()
		batches = emptyMap()
		outlinedBatches = emptyMap()
		customOutlineStyles = emptyMap()
	}

	fun hasData(): Boolean = batches.isNotEmpty() || outlinedBatches.isNotEmpty()

	companion object {
		fun createRenderPass(label: String, useMcDepth: Boolean): RenderPass? {
			val framebuffer = mc.framebuffer ?: return null

			val depthView = if (useMcDepth) {
				framebuffer.depthAttachmentView
			} else {
				RendererUtils.getXrayDepthView()
			}

			return RenderSystem.getDevice()
				.createCommandEncoder()
				.createRenderPass(
					{ label },
					framebuffer.colorAttachmentView,
					OptionalInt.empty(),
					depthView,
					OptionalDouble.empty()
				)
		}
	}
}
