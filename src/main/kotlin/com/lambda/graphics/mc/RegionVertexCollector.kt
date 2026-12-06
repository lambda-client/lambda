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

import com.lambda.graphics.outline.OutlineStyle
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.textures.GpuTextureView
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.render.BufferBuilder
import net.minecraft.client.util.BufferAllocator
import org.lwjgl.system.MemoryUtil
import java.awt.Color
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger

class RegionVertexCollector {
	val faceVertices = ConcurrentLinkedDeque<FaceVertex>()
	val edgeVertices = ConcurrentLinkedDeque<EdgeVertex>()
	val textVertices = ConcurrentLinkedDeque<TextVertex>()

	val faceVerticesOutlined = ConcurrentHashMap<Int, ConcurrentLinkedDeque<FaceVertex>>()
	val edgeVerticesOutlined = ConcurrentHashMap<Int, ConcurrentLinkedDeque<EdgeVertex>>()
	val textVerticesOutlined = ConcurrentHashMap<Int, ConcurrentLinkedDeque<TextVertex>>()
	val modelVerticesOutlined = ConcurrentHashMap<Int, ConcurrentHashMap<ImageBatchKey, ConcurrentLinkedDeque<ModelVertex>>>()
	val imageVerticesOutlined = ConcurrentHashMap<Int, ConcurrentHashMap<ImageBatchKey, ConcurrentLinkedDeque<ImageVertex>>>()

	val depthTestedCustomOutlines = mutableMapOf<Int, OutlineStyle>()
	val xrayCustomOutlines = mutableMapOf<Int, OutlineStyle>()

	companion object {
		private val nextCustomId = AtomicInteger(1_000_000)
	}

	data class FaceVertex(
		val x: Float, val y: Float, val z: Float,
		val r: Int, val g: Int, val b: Int, val a: Int
	)

	data class TextVertex(
		val localX: Float, val localY: Float, val layerType: Int,
		val u: Float, val v: Float,
		val r: Int, val g: Int, val b: Int, val a: Int,
		val anchorX: Float, val anchorY: Float, val anchorZ: Float,
		val scale: Float,
		val billboardFlag: Float,
		val outlineWidth: Float = 0f,
		val glowRadius: Float = 0f,
		val shadowSoftness: Float = 0f,
		val threshold: Float = 0.5f
	)

	data class EdgeVertex(
		val x: Float,
		val y: Float,
		val z: Float,
		val r: Int,
		val g: Int,
		val b: Int,
		val a: Int,
		val nx: Float,
		val ny: Float,
		val nz: Float,
		val lineWidth: Float
	)

	data class ImageVertex(
		val localX: Float, val localY: Float,
		val u: Float, val v: Float,
		val r: Int, val g: Int, val b: Int, val a: Int,
		val anchorX: Float, val anchorY: Float, val anchorZ: Float,
		val scale: Float,
		val billboardFlag: Float
	)

	data class ModelVertex(
		val x: Float, val y: Float, val z: Float,
		val u: Float, val v: Float,
		val r: Int, val g: Int, val b: Int, val a: Int,
		val nx: Float, val ny: Float, val nz: Float
	)

	data class ImageBatchKey(
		val textureView: GpuTextureView,
		val useNearestFilter: Boolean
	)

	private val imageBatches = ConcurrentHashMap<ImageBatchKey, ConcurrentLinkedDeque<ImageVertex>>()
	private val modelBatches = ConcurrentHashMap<ImageBatchKey, ConcurrentLinkedDeque<ModelVertex>>()

	fun addImageVertices(
		texture: GpuTextureView, 
		vertices: List<ImageVertex>, 
		useNearestFilter: Boolean = false,
		outlineId: Int? = null
	) {
		val key = ImageBatchKey(texture, useNearestFilter)
		if (outlineId == null) imageBatches.getOrPut(key) { ConcurrentLinkedDeque() }.addAll(vertices)
		else {
			val idMap = imageVerticesOutlined.getOrPut(outlineId) { ConcurrentHashMap() }
			idMap.getOrPut(key) { ConcurrentLinkedDeque() }.addAll(vertices)
		}
	}

	fun addModelVertices(
		texture: GpuTextureView, 
		vertices: List<ModelVertex>, 
		useNearestFilter: Boolean = false,
		outlineId: Int? = null
	) {
		val key = ImageBatchKey(texture, useNearestFilter)
		if (outlineId == null) modelBatches.getOrPut(key) { ConcurrentLinkedDeque() }.addAll(vertices)
		else {
			val idMap = modelVerticesOutlined.getOrPut(outlineId) { ConcurrentHashMap() }
			idMap.getOrPut(key) { ConcurrentLinkedDeque() }.addAll(vertices)
		}
	}

	fun addFaceVertex(x: Float, y: Float, z: Float, color: Color, outlineId: Int? = null) {
		val v = FaceVertex(x, y, z, color.red, color.green, color.blue, color.alpha)
		if (outlineId == null) faceVertices.add(v)
		else faceVerticesOutlined.getOrPut(outlineId) { ConcurrentLinkedDeque() }.add(v)
	}

	fun addEdgeVertex(
		x: Float,
		y: Float,
		z: Float,
		color: Color,
		nx: Float,
		ny: Float,
		nz: Float,
		lineWidth: Float,
		outlineId: Int? = null
	) {
		val v = EdgeVertex(x, y, z, color.red, color.green, color.blue, color.alpha, nx, ny, nz, lineWidth)
		if (outlineId == null) edgeVertices.add(v)
		else edgeVerticesOutlined.getOrPut(outlineId) { ConcurrentLinkedDeque() }.add(v)
	}

	fun addTextVertex(
		localX: Float, localY: Float, u: Float, v: Float,
		r: Int, g: Int, b: Int, a: Int,
		anchorX: Float, anchorY: Float, anchorZ: Float,
		scale: Float, billboard: Boolean,
		outlineWidth: Float = 0f,
		glowRadius: Float = 0f,
		shadowSoftness: Float = 0f,
		threshold: Float = 0.5f,
		outlineId: Int? = null,
		layerType: Int = 3
	) {
		val vertex = TextVertex(
			localX, localY, layerType, u, v, r, g, b, a,
			anchorX, anchorY, anchorZ, scale, if (billboard) 0f else 1f,
			outlineWidth, glowRadius, shadowSoftness, threshold
		)
		if (outlineId == null) textVertices.add(vertex)
		else textVerticesOutlined.getOrPut(outlineId) { ConcurrentLinkedDeque() }.add(vertex)
	}

	fun build(): BuiltResult {
		val faces = buildFaces()
		val edges = buildEdges()
		val text = buildText()
		val models = buildModelBatches()
		val images = buildImageBatches()
		
		val outlineIds = faceVerticesOutlined.keys + edgeVerticesOutlined.keys + textVerticesOutlined.keys + modelVerticesOutlined.keys + imageVerticesOutlined.keys
		val outlinedResults = outlineIds.associateWith { id ->
			BuiltOutlineResult(
				faces = buildOutlinedFaces(id),
				edges = buildOutlinedEdges(id),
				text = buildOutlinedText(id),
				models = buildOutlinedModelBatches(id),
				images = buildOutlinedImageBatches(id)
			)
		}

		val allCustomStyles = depthTestedCustomOutlines + xrayCustomOutlines
		return BuiltResult(faces, edges, text, models, images, outlinedResults, allCustomStyles)
	}

	private fun buildFaces(): BuiltBatch? {
		if (faceVertices.isEmpty()) return null
		val vertices = faceVertices.toList()
		faceVertices.clear()
		return buildFaceBatch(vertices)
	}

	private fun buildFaceBatch(vertices: List<FaceVertex>): BuiltBatch? {
		var result: BuiltBatch? = null
		BufferAllocator(vertices.size * 52).use { allocator ->
			val builder = BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, LambdaVertexFormats.POSITION_COLOR_QUAD)
			vertices.forEachIndexed { index, v ->
				val first = index - index % 4
				builder.vertex(v.x, v.y, v.z).color(v.r, v.g, v.b, v.a)
				LambdaVertexFormats.QUAD_CORNER_ELEMENTS.forEachIndexed { step, element ->
					val corner = vertices.getOrElse(first + (index % 4 + step + 1) % 4) { v }
					val p = builder.beginElement(element)
					if (p != -1L) {
						MemoryUtil.memPutFloat(p, corner.x); MemoryUtil.memPutFloat(p + 4, corner.y); MemoryUtil.memPutFloat(p + 8, corner.z)
					}
				}
			}
			builder.endNullable()?.let { built ->
				val copy = MemoryUtil.memAlloc(built.buffer.remaining())
				copy.put(built.buffer)
				copy.flip()
				result = BuiltBatch(copy, built.drawParameters.indexCount())
				built.close()
			}
		}
		return result
	}

	private fun buildEdges(): BuiltBatch? {
		if (edgeVertices.isEmpty()) return null
		val vertices = edgeVertices.toList()
		edgeVertices.clear()
		return buildEdgeBatch(vertices)
	}

	private fun buildEdgeBatch(vertices: List<EdgeVertex>): BuiltBatch? {
		var result: BuiltBatch? = null
		BufferAllocator(vertices.size * 32).use { allocator ->
			val builder = BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, LambdaVertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH)
			vertices.forEach { v ->
				builder.vertex(v.x, v.y, v.z).color(v.r, v.g, v.b, v.a)
				builder.beginElement(LambdaVertexFormats.NORMAL_FLOAT).let { p ->
					if (p != -1L) {
						MemoryUtil.memPutFloat(p, v.nx); MemoryUtil.memPutFloat(p + 4, v.ny); MemoryUtil.memPutFloat(p + 8, v.nz)
					}
				}
				builder.beginElement(LambdaVertexFormats.LINE_WIDTH_FLOAT).let { p ->
					if (p != -1L) MemoryUtil.memPutFloat(p, v.lineWidth)
				}
			}
			builder.endNullable()?.let { built ->
				val copy = MemoryUtil.memAlloc(built.buffer.remaining())
				copy.put(built.buffer)
				copy.flip()
				result = BuiltBatch(copy, built.drawParameters.indexCount())
				built.close()
			}
		}
		return result
	}

	private fun buildText(): BuiltBatch? {
		if (textVertices.isEmpty()) return null
		val vertices = textVertices.toList()
		textVertices.clear()

		var result: BuiltBatch? = null
		BufferAllocator(vertices.size * 64).use { allocator ->
			val builder = BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, LambdaVertexFormats.POSITION_TEXTURE_COLOR_ANCHOR_SDF)
			vertices.forEach { v ->
				builder.vertex(v.localX, v.localY, v.layerType.toFloat()).texture(v.u, v.v).color(v.r, v.g, v.b, v.a)
				builder.beginElement(LambdaVertexFormats.ANCHOR_ELEMENT).let { p ->
					if (p != -1L) {
						MemoryUtil.memPutFloat(p, v.anchorX); MemoryUtil.memPutFloat(p + 4, v.anchorY); MemoryUtil.memPutFloat(p + 8, v.anchorZ)
					}
				}
				builder.beginElement(LambdaVertexFormats.BILLBOARD_DATA_ELEMENT).let { p ->
					if (p != -1L) {
						MemoryUtil.memPutFloat(p, v.scale); MemoryUtil.memPutFloat(p + 4, v.billboardFlag)
					}
				}
				builder.beginElement(LambdaVertexFormats.SDF_STYLE_ELEMENT).let { p ->
					if (p != -1L) {
						MemoryUtil.memPutFloat(p, v.outlineWidth); MemoryUtil.memPutFloat(p + 4, v.glowRadius); MemoryUtil.memPutFloat(p + 8, v.shadowSoftness); MemoryUtil.memPutFloat(p + 12, v.threshold)
					}
				}
			}
			builder.endNullable()?.let { built ->
				val copy = MemoryUtil.memAlloc(built.buffer.remaining())
				copy.put(built.buffer)
				copy.flip()
				result = BuiltBatch(copy, built.drawParameters.indexCount())
				built.close()
			}
		}
		return result
	}

	fun buildImageBatches(): List<BuiltTextureBatch> {
		if (imageBatches.isEmpty()) return emptyList()
		val results = mutableListOf<BuiltTextureBatch>()
		imageBatches.forEach { (batchKey, vertexDeque) ->
			val vertices = vertexDeque.toList()
			vertexDeque.clear()
			if (vertices.isEmpty()) return@forEach
			
			BufferAllocator(vertices.size * 64).use { allocator ->
				val builder = BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, LambdaVertexFormats.IMAGE_FORMAT)
				vertices.forEach { v ->
					builder.vertex(v.localX, v.localY, 0f).texture(v.u, v.v).color(v.r, v.g, v.b, v.a)
					builder.beginElement(LambdaVertexFormats.ANCHOR_ELEMENT).let { p ->
						if (p != -1L) { MemoryUtil.memPutFloat(p, v.anchorX); MemoryUtil.memPutFloat(p + 4, v.anchorY); MemoryUtil.memPutFloat(p + 8, v.anchorZ) }
					}
					builder.beginElement(LambdaVertexFormats.BILLBOARD_DATA_ELEMENT).let { p ->
						if (p != -1L) { MemoryUtil.memPutFloat(p, v.scale); MemoryUtil.memPutFloat(p + 4, v.billboardFlag) }
					}
				}
				builder.endNullable()?.let { built ->
					val copy = MemoryUtil.memAlloc(built.buffer.remaining())
					copy.put(built.buffer)
					copy.flip()
					results.add(BuiltTextureBatch(batchKey.textureView, copy, built.drawParameters.indexCount(), batchKey.useNearestFilter))
					built.close()
				}
			}
		}
		imageBatches.clear()
		return results
	}

	fun buildModelBatches(): List<BuiltTextureBatch> {
		val results = buildModelBatches(modelBatches)
		modelBatches.clear()
		return results
	}

	private fun buildModelBatches(batches: Map<ImageBatchKey, ConcurrentLinkedDeque<ModelVertex>>): List<BuiltTextureBatch> {
		val results = mutableListOf<BuiltTextureBatch>()
		batches.forEach { (batchKey, vertexDeque) ->
			val vertices = vertexDeque.toList()
			vertexDeque.clear()
			if (vertices.isEmpty()) return@forEach
			BufferAllocator(vertices.size * 36).use { allocator ->
				val builder = BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, LambdaVertexFormats.MODEL_FORMAT)
				vertices.forEach { v ->
					builder.vertex(v.x, v.y, v.z).color(v.r, v.g, v.b, v.a).texture(v.u, v.v)
					builder.beginElement(LambdaVertexFormats.NORMAL_FLOAT).let { p ->
						if (p != -1L) { MemoryUtil.memPutFloat(p, v.nx); MemoryUtil.memPutFloat(p + 4, v.ny); MemoryUtil.memPutFloat(p + 8, v.nz) }
					}
				}
				builder.endNullable()?.let { built ->
					val copy = MemoryUtil.memAlloc(built.buffer.remaining())
					copy.put(built.buffer)
					copy.flip()
					results.add(BuiltTextureBatch(batchKey.textureView, copy, built.drawParameters.indexCount(), batchKey.useNearestFilter))
					built.close()
				}
			}
		}
		return results
	}

	private fun buildOutlinedFaces(id: Int): BuiltBatch? {
		val vertices = faceVerticesOutlined[id] ?: return null
		if (vertices.isEmpty()) return null
		faceVerticesOutlined.remove(id)
		return buildFaceBatch(vertices.toList())
	}

	private fun buildOutlinedEdges(id: Int): BuiltBatch? {
		val vertices = edgeVerticesOutlined[id] ?: return null
		if (vertices.isEmpty()) return null
		edgeVerticesOutlined.remove(id)
		return buildEdgeBatch(vertices.toList())
	}

	private fun buildOutlinedText(id: Int): BuiltBatch? {
		val vertices = textVerticesOutlined[id] ?: return null
		if (vertices.isEmpty()) return null
		textVerticesOutlined.remove(id)

		var result: BuiltBatch? = null
		BufferAllocator(vertices.size * 64).use { allocator ->
			val builder = BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, LambdaVertexFormats.POSITION_TEXTURE_COLOR_ANCHOR_SDF)
			vertices.forEach { v ->
				builder.vertex(v.localX, v.localY, v.layerType.toFloat()).texture(v.u, v.v).color(v.r, v.g, v.b, v.a)
				builder.beginElement(LambdaVertexFormats.ANCHOR_ELEMENT).let { p ->
					if (p != -1L) { MemoryUtil.memPutFloat(p, v.anchorX); MemoryUtil.memPutFloat(p + 4, v.anchorY); MemoryUtil.memPutFloat(p + 8, v.anchorZ) }
				}
				builder.beginElement(LambdaVertexFormats.BILLBOARD_DATA_ELEMENT).let { p ->
					if (p != -1L) { MemoryUtil.memPutFloat(p, v.scale); MemoryUtil.memPutFloat(p + 4, v.billboardFlag) }
				}
				builder.beginElement(LambdaVertexFormats.SDF_STYLE_ELEMENT).let { p ->
					if (p != -1L) { MemoryUtil.memPutFloat(p, v.outlineWidth); MemoryUtil.memPutFloat(p + 4, v.glowRadius); MemoryUtil.memPutFloat(p + 8, v.shadowSoftness); MemoryUtil.memPutFloat(p + 12, v.threshold) }
				}
			}
			builder.endNullable()?.let { built ->
				val copy = MemoryUtil.memAlloc(built.buffer.remaining())
				copy.put(built.buffer)
				copy.flip()
				result = BuiltBatch(copy, built.drawParameters.indexCount())
				built.close()
			}
		}
		return result
	}

	private fun buildOutlinedModelBatches(id: Int): List<BuiltTextureBatch> {
		val results = buildModelBatches(modelVerticesOutlined[id] ?: return emptyList())
		modelVerticesOutlined.remove(id)
		return results
	}

	private fun buildOutlinedImageBatches(id: Int): List<BuiltTextureBatch> {
		val batches = imageVerticesOutlined[id] ?: return emptyList()
		if (batches.isEmpty()) return emptyList()

		val results = mutableListOf<BuiltTextureBatch>()
		batches.forEach { (batchKey, vertexDeque) ->
			val vertices = vertexDeque.toList()
			vertexDeque.clear()
			if (vertices.isEmpty()) return@forEach

			BufferAllocator(vertices.size * 60).use { allocator ->
				val builder = BufferBuilder(allocator, VertexFormat.DrawMode.QUADS, LambdaVertexFormats.IMAGE_FORMAT)
				vertices.forEach { v ->
					builder.vertex(v.localX, v.localY, 0f).texture(v.u, v.v).color(v.r, v.g, v.b, v.a)
					builder.beginElement(LambdaVertexFormats.ANCHOR_ELEMENT).let { p ->
						if (p != -1L) { MemoryUtil.memPutFloat(p, v.anchorX); MemoryUtil.memPutFloat(p + 4, v.anchorY); MemoryUtil.memPutFloat(p + 8, v.anchorZ) }
					}
					builder.beginElement(LambdaVertexFormats.BILLBOARD_DATA_ELEMENT).let { p ->
						if (p != -1L) { MemoryUtil.memPutFloat(p, v.scale); MemoryUtil.memPutFloat(p + 4, v.billboardFlag) }
					}
				}
				builder.endNullable()?.let { built ->
					val copy = MemoryUtil.memAlloc(built.buffer.remaining())
					copy.put(built.buffer)
					copy.flip()
					results.add(BuiltTextureBatch(batchKey.textureView, copy, built.drawParameters.indexCount(), batchKey.useNearestFilter))
					built.close()
				}
			}
		}
		imageVerticesOutlined.remove(id)
		return results
	}

	fun registerCustomOutline(style: OutlineStyle, depthTest: Boolean = true): Int {
		val id = nextCustomId.getAndIncrement()
		if (depthTest) {
			depthTestedCustomOutlines[id] = style
		} else {
			xrayCustomOutlines[id] = style
		}
		return id
	}
}

data class BuiltBatch(val buffer: ByteBuffer, val indexCount: Int)
data class BuiltTextureBatch(val textureView: GpuTextureView, val buffer: ByteBuffer, val indexCount: Int, val useNearestFilter: Boolean = false)
data class BuiltResult(val faces: BuiltBatch?, val edges: BuiltBatch?, val text: BuiltBatch?, val models: List<BuiltTextureBatch>, val images: List<BuiltTextureBatch>, val outlined: Map<Int, BuiltOutlineResult>, val customOutlineStyles: Map<Int, OutlineStyle> = emptyMap())
data class BuiltOutlineResult(val faces: BuiltBatch?, val edges: BuiltBatch?, val text: BuiltBatch?, val models: List<BuiltTextureBatch>, val images: List<BuiltTextureBatch>)

data class TextureBatchResult(
	val textureView: GpuTextureView,
	val buffer: GpuBuffer,
	val indexCount: Int,
	val useNearestFilter: Boolean = false
)

data class OutlinedBatchResult(
	val faces: BufferResult,
	val edges: BufferResult,
	val text: BufferResult,
	val models: List<TextureBatchResult>,
	val images: List<TextureBatchResult>
)

data class BufferResult(val buffer: GpuBuffer?, val indexCount: Int)
