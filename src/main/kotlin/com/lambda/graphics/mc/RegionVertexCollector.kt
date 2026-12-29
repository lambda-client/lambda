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

import com.lambda.graphics.mc.layer.RenderLayer
import com.lambda.graphics.outline.OutlineStyle
import com.mojang.blaze3d.buffers.GpuBuffer
import net.minecraft.client.render.BufferBuilder
import net.minecraft.client.util.BufferAllocator
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger

private typealias LayerBatches = ConcurrentHashMap<RenderLayer<*, *>, ConcurrentHashMap<Any, ConcurrentLinkedDeque<Any>>>

class RegionVertexCollector {
	private val batches = LayerBatches()
	private val outlinedBatches = ConcurrentHashMap<Int, LayerBatches>()

	private val customOutlines = mutableMapOf<Int, OutlineStyle>()

	companion object {
		private val nextCustomId = AtomicInteger(1_000_000)
	}

	fun <V : Any, K : Any> add(layer: RenderLayer<V, K>, vertex: V, key: K, outlineId: Int? = null) {
		queue(layer, key, outlineId).add(vertex)
	}

	fun <V : Any, K : Any> addAll(layer: RenderLayer<V, K>, vertices: Collection<V>, key: K, outlineId: Int? = null) {
		queue(layer, key, outlineId).addAll(vertices)
	}

	private fun queue(layer: RenderLayer<*, *>, key: Any, outlineId: Int?): ConcurrentLinkedDeque<Any> {
		val layers =
			if (outlineId == null) batches
			else outlinedBatches.computeIfAbsent(outlineId) { LayerBatches() }
		return layers
			.computeIfAbsent(layer) { ConcurrentHashMap() }
			.computeIfAbsent(key) { ConcurrentLinkedDeque() }
	}

	fun build(): BuiltResult {
		val built = drain(batches)
		val outlined = outlinedBatches
			.mapValues { (_, layers) -> drain(layers) }
			.filterValues { it.isNotEmpty() }
		outlinedBatches.clear()
		return BuiltResult(built, outlined, customOutlines.toMap())
	}

	private fun drain(layers: LayerBatches): List<BuiltBatch> {
		val results = mutableListOf<BuiltBatch>()
		layers.forEach { (layer, keyed) ->
			keyed.forEach { (key, queue) ->
				val vertices = queue.toList()
				queue.clear()
				buildBatch(layer, key, vertices)?.let { results.add(it) }
			}
		}
		layers.clear()
		return results
	}

	private fun buildBatch(layer: RenderLayer<*, *>, key: Any, vertices: List<Any>): BuiltBatch? {
		if (vertices.isEmpty()) return null
		val pipeline = layer.pipeline
		var result: BuiltBatch? = null
		BufferAllocator(vertices.size * pipeline.vertexFormat.vertexSize).use { allocator ->
			val builder = BufferBuilder(allocator, pipeline.vertexFormatMode, pipeline.vertexFormat)
			layer.writeAll(builder, vertices)
			builder.endNullable()?.let { built ->
				val copy = MemoryUtil.memAlloc(built.buffer.remaining())
				copy.put(built.buffer)
				copy.flip()
				result = BuiltBatch(layer, key, copy, built.drawParameters.indexCount())
				built.close()
			}
		}
		return result
	}

	fun registerCustomOutline(style: OutlineStyle): Int {
		val id = nextCustomId.getAndIncrement()
		customOutlines[id] = style
		return id
	}
}

class BuiltBatch(val layer: RenderLayer<*, *>, val key: Any, val buffer: ByteBuffer, val indexCount: Int)

class BuiltResult(
	val batches: List<BuiltBatch>,
	val outlined: Map<Int, List<BuiltBatch>>,
	val customOutlineStyles: Map<Int, OutlineStyle> = emptyMap()
)

class UploadedBatch(val layer: RenderLayer<*, *>, val key: Any, val buffer: GpuBuffer, val indexCount: Int)
