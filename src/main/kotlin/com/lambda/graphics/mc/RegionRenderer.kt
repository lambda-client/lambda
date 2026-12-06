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
import com.lambda.graphics.mc.renderer.RendererUtils
import com.lambda.graphics.mc.renderer.upload
import com.lambda.graphics.outline.OutlineStyle
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.systems.RenderPass
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.render.item.ItemRenderer
import org.lwjgl.system.MemoryUtil
import java.util.*

class RegionRenderer {
	private var faceVertexBuffer: GpuBuffer? = null
	private var edgeVertexBuffer: GpuBuffer? = null
	private var styledEdgeVertexBuffer: GpuBuffer? = null
	private var textVertexBuffer: GpuBuffer? = null

	private var worldImageBatches: List<TextureBatchResult> = emptyList()
	private var modelBatches: List<TextureBatchResult> = emptyList()

	private var faceIndexCount = 0
	private var edgeIndexCount = 0
	private var styledEdgeIndexCount = 0
	private var textIndexCount = 0

	private var outlinedBatches: Map<Int, OutlinedBatchResult> = emptyMap()
	private var customOutlineStyles: Map<Int, OutlineStyle> = emptyMap()

	private var hasWorldData = false

	fun upload(collector: RegionVertexCollector) {
		val result = collector.buildWorld()

		fun uploadBatch(batch: BuiltBatch?, label: String, oldBuffer: GpuBuffer?): BufferResult {
			oldBuffer?.close()
			if (batch == null) return BufferResult(null, 0)
			
			val buffer = RenderSystem.getDevice().createBuffer({ label }, GpuBuffer.USAGE_VERTEX or GpuBuffer.USAGE_COPY_DST, batch.buffer.remaining().toLong())
			buffer.upload(batch.buffer)
			MemoryUtil.memFree(batch.buffer)
			return BufferResult(buffer, batch.indexCount)
		}

		fun uploadTextureBatches(batches: List<BuiltTextureBatch>, label: String, oldBatches: List<TextureBatchResult>): List<TextureBatchResult> {
			oldBatches.forEach { it.buffer.close() }
			
			return batches.map { batch ->
				val buffer = RenderSystem.getDevice().createBuffer({ label }, GpuBuffer.USAGE_VERTEX or GpuBuffer.USAGE_COPY_DST, batch.buffer.remaining().toLong())
				buffer.upload(batch.buffer)
				MemoryUtil.memFree(batch.buffer)
				TextureBatchResult(batch.textureView, buffer, batch.indexCount, batch.useNearestFilter)
			}
		}

		val faceRes = uploadBatch(result.faces, "Lambda World Face Buffer", faceVertexBuffer)
		faceVertexBuffer = faceRes.buffer
		faceIndexCount = faceRes.indexCount

		val edgeRes = uploadBatch(result.edges, "Lambda World Edge Buffer", edgeVertexBuffer)
		edgeVertexBuffer = edgeRes.buffer
		edgeIndexCount = edgeRes.indexCount

		val styledEdgeRes = uploadBatch(result.styledEdges, "Lambda World Styled Edge Buffer", styledEdgeVertexBuffer)
		styledEdgeVertexBuffer = styledEdgeRes.buffer
		styledEdgeIndexCount = styledEdgeRes.indexCount

		val textRes = uploadBatch(result.text, "Lambda World Text Buffer", textVertexBuffer)
		textVertexBuffer = textRes.buffer
		textIndexCount = textRes.indexCount

		worldImageBatches = uploadTextureBatches(result.images, "Lambda World Image Buffer", worldImageBatches)
		modelBatches = uploadTextureBatches(result.models, "Lambda World Model Buffer", modelBatches)

		val oldOutlined = outlinedBatches
		outlinedBatches = result.outlined.mapValues { (id, out) ->
			val old = oldOutlined[id]
			OutlinedBatchResult(
				faces = uploadBatch(out.faces, "Lambda Outlined Face Buffer ($id)", old?.faces?.buffer),
				edges = uploadBatch(out.edges, "Lambda Outlined Edge Buffer ($id)", old?.edges?.buffer),
				text = uploadBatch(out.text, "Lambda Outlined Text Buffer ($id)", old?.text?.buffer),
				models = uploadTextureBatches(out.models, "Lambda Outlined Model Buffer ($id)", old?.models ?: emptyList()),
				images = uploadTextureBatches(out.images, "Lambda Outlined Image Buffer ($id)", old?.images ?: emptyList())
			)
		}

		oldOutlined.forEach { (id, old) ->
			if (!outlinedBatches.containsKey(id)) {
				old.faces.buffer?.close()
				old.edges.buffer?.close()
				old.text.buffer?.close()
				old.models.forEach { it.buffer.close() }
				old.images.forEach { it.buffer.close() }
			}
		}

		customOutlineStyles = result.customOutlineStyles

		hasWorldData = faceVertexBuffer != null || edgeVertexBuffer != null || styledEdgeVertexBuffer != null || textVertexBuffer != null || worldImageBatches.isNotEmpty() || modelBatches.isNotEmpty() || outlinedBatches.isNotEmpty()
	}

	fun getOutlineIds(): Set<Int> = outlinedBatches.keys

	fun getOutlineStyle(id: Int): OutlineStyle? = customOutlineStyles[id]

	fun hasOutlinedData(id: Int): Boolean = outlinedBatches.containsKey(id)

	fun renderOutlinedFaces(renderPass: RenderPass, id: Int) {
		val batch = outlinedBatches[id] ?: return
		val vb = batch.faces.buffer ?: return
		if (batch.faces.indexCount == 0) return
		renderQuadBuffer(renderPass, vb, batch.faces.indexCount)
	}

	fun renderOutlinedEdges(renderPass: RenderPass, id: Int) {
		val batch = outlinedBatches[id] ?: return
		val vb = batch.edges.buffer ?: return
		if (batch.edges.indexCount == 0) return
		renderQuadBuffer(renderPass, vb, batch.edges.indexCount)
	}

	fun renderOutlinedText(renderPass: RenderPass, id: Int) {
		val batch = outlinedBatches[id] ?: return
		val vb = batch.text.buffer ?: return
		if (batch.text.indexCount == 0) return
		renderQuadBuffer(renderPass, vb, batch.text.indexCount)
	}

	fun renderOutlinedModels(renderPass: RenderPass, id: Int) {
		val batch = outlinedBatches[id] ?: return
		if (batch.models.isEmpty()) return
		renderModelBatches(renderPass, batch.models)
	}

	fun renderOutlinedImages(renderPass: RenderPass, id: Int) {
		val batch = outlinedBatches[id] ?: return
		if (batch.images.isEmpty()) return
		renderImageBatches(renderPass, batch.images)
	}

	private fun renderImageBatches(renderPass: RenderPass, batches: List<TextureBatchResult>) {
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
		val linearSampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR)
		val nearestSampler = RenderSystem.getSamplerCache().get(FilterMode.NEAREST)
		for (batch in batches) {
			val sampler = if (batch.useNearestFilter) nearestSampler else linearSampler
			renderPass.bindTexture("Sampler0", batch.textureView, sampler)
			renderPass.setVertexBuffer(0, batch.buffer)
			val indexBuffer = shapeIndexBuffer.getIndexBuffer(batch.indexCount)
			renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
			renderPass.drawIndexed(0, 0, batch.indexCount, 1)
		}
	}

	private fun renderModelBatches(renderPass: RenderPass, batches: List<TextureBatchResult>) {
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
		val linearSampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR)
		val nearestSampler = RenderSystem.getSamplerCache().get(FilterMode.NEAREST)
		val glintTexture = mc.textureManager.getTexture(ItemRenderer.ITEM_ENCHANTMENT_GLINT)?.glTextureView
		for (batch in batches) {
			val sampler = if (batch.useNearestFilter) nearestSampler else linearSampler
			renderPass.bindTexture("Sampler0", batch.textureView, sampler)
			if (glintTexture != null) renderPass.bindTexture("Sampler3", glintTexture, linearSampler)
			renderPass.setVertexBuffer(0, batch.buffer)
			val indexBuffer = shapeIndexBuffer.getIndexBuffer(batch.indexCount)
			renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
			renderPass.drawIndexed(0, 0, batch.indexCount, 1)
		}
	}

	fun renderFaces(renderPass: RenderPass) {
		val vb = faceVertexBuffer ?: return
		if (faceIndexCount == 0) return

		renderPass.setVertexBuffer(0, vb)
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
		val indexBuffer = shapeIndexBuffer.getIndexBuffer(faceIndexCount)

		renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
		renderPass.drawIndexed(0, 0, faceIndexCount, 1)
	}

	fun renderEdges(renderPass: RenderPass) {
		val vb = edgeVertexBuffer ?: return
		if (edgeIndexCount == 0) return

		renderPass.setVertexBuffer(0, vb)
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
		val indexBuffer = shapeIndexBuffer.getIndexBuffer(edgeIndexCount)

		renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
		renderPass.drawIndexed(0, 0, edgeIndexCount, 1)
	}

	fun renderStyledEdges(renderPass: RenderPass) {
		val vb = styledEdgeVertexBuffer ?: return
		if (styledEdgeIndexCount == 0) return

		renderPass.setVertexBuffer(0, vb)
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
		val indexBuffer = shapeIndexBuffer.getIndexBuffer(styledEdgeIndexCount)

		renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
		renderPass.drawIndexed(0, 0, styledEdgeIndexCount, 1)
	}

	fun hasStyledEdgeData(): Boolean = styledEdgeVertexBuffer != null && styledEdgeIndexCount > 0

	fun renderText(renderPass: RenderPass) {
		val vb = textVertexBuffer ?: return
		if (textIndexCount == 0) return

		renderPass.setVertexBuffer(0, vb)
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
		val indexBuffer = shapeIndexBuffer.getIndexBuffer(textIndexCount)

		renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
		renderPass.drawIndexed(0, 0, textIndexCount, 1)
	}

	fun hasTextData(): Boolean = textVertexBuffer != null && textIndexCount > 0

	fun renderWorldImages(renderPass: RenderPass) {
		if (worldImageBatches.isEmpty()) return
		
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
		val linearSampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR)
		val nearestSampler = RenderSystem.getSamplerCache().get(FilterMode.NEAREST)
		
		for (batch in worldImageBatches) {
			val sampler = if (batch.useNearestFilter) nearestSampler else linearSampler
			renderPass.bindTexture("Sampler0", batch.textureView, sampler)
			renderPass.setVertexBuffer(0, batch.buffer)
			val indexBuffer = shapeIndexBuffer.getIndexBuffer(batch.indexCount)
			renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
			renderPass.drawIndexed(0, 0, batch.indexCount, 1)
		}
	}

	fun hasWorldImageData(): Boolean = worldImageBatches.isNotEmpty()

	fun renderModels(renderPass: RenderPass) {
		if (modelBatches.isEmpty()) return
		
		val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
		val linearSampler = RenderSystem.getSamplerCache().get(FilterMode.LINEAR)
		val nearestSampler = RenderSystem.getSamplerCache().get(FilterMode.NEAREST)

		val glintTexture = mc.textureManager.getTexture(ItemRenderer.ITEM_ENCHANTMENT_GLINT)?.glTextureView
		
		for (batch in modelBatches) {
			val sampler = if (batch.useNearestFilter) nearestSampler else linearSampler
			renderPass.bindTexture("Sampler0", batch.textureView, sampler)

			if (glintTexture != null) {
				renderPass.bindTexture("Sampler3", glintTexture, linearSampler)
			}
			
			renderPass.setVertexBuffer(0, batch.buffer)
			val indexBuffer = shapeIndexBuffer.getIndexBuffer(batch.indexCount)
			renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
			renderPass.drawIndexed(0, 0, batch.indexCount, 1)
		}
	}

	fun hasModelData(): Boolean = modelBatches.isNotEmpty()

	fun clearData() {
		faceVertexBuffer?.close(); faceVertexBuffer = null
		edgeVertexBuffer?.close(); edgeVertexBuffer = null
		styledEdgeVertexBuffer?.close(); styledEdgeVertexBuffer = null
		textVertexBuffer?.close(); textVertexBuffer = null
		faceIndexCount = 0
		edgeIndexCount = 0
		styledEdgeIndexCount = 0
		textIndexCount = 0
		hasWorldData = false

		outlinedBatches = emptyMap()
		customOutlineStyles = emptyMap()
		worldImageBatches = emptyList()
		modelBatches = emptyList()
	}

	fun hasData(): Boolean = hasWorldData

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

		fun renderQuadBuffer(renderPass: RenderPass, buffer: GpuBuffer, indexCount: Int) {
			if (indexCount == 0) return

			renderPass.setVertexBuffer(0, buffer)
			val shapeIndexBuffer = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS)
			val indexBuffer = shapeIndexBuffer.getIndexBuffer(indexCount)

			renderPass.setIndexBuffer(indexBuffer, shapeIndexBuffer.indexType)
			renderPass.drawIndexed(0, 0, indexCount, 1)
		}
	}
}
