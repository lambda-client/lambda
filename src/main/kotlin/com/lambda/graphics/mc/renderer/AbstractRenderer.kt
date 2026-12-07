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

package com.lambda.graphics.mc.renderer

import com.lambda.graphics.mc.RegionRenderer
import com.lambda.graphics.mc.layer.RenderLayer
import com.lambda.graphics.outline.OutlineRenderer
import com.lambda.graphics.outline.OutlineStyle
import com.mojang.blaze3d.buffers.GpuBufferSlice
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderPass
import com.mojang.blaze3d.systems.RenderSystem
import java.util.*

abstract class AbstractRenderer(val name: String, var depthTest: () -> Boolean) {
	protected abstract fun getRendererTransforms(): List<Pair<RegionRenderer, GpuBufferSlice>>

	fun render() {
		val depth = depthTest()
		val chunks = getRendererTransforms()
		if (chunks.isEmpty()) return

		val layers = chunks
			.flatMapTo(HashSet()) { it.first.layers }
			.sortedBy { it.order }
		val outlinedLayers = chunks
			.flatMapTo(HashSet()) { it.first.getOutlineIds() }
			.associateWith { id ->
				chunks
					.flatMapTo(HashSet()) { it.first.outlinedLayers(id) }
					.sortedBy { it.order }
			}

		outlinedLayers.values
			.flatMapTo(HashSet(layers)) { it }
			.forEach { it.prepare() }

		layers.forEach { layer ->
			RegionRenderer.createRenderPass("$name ${layer.name}", depth)?.use { pass ->
				pass.setPipeline(layer.pipeline)
				RenderSystem.bindDefaultUniforms(pass)
				chunks.forEach { (renderer, transform) ->
					if (layer !in renderer.layers) return@forEach
					pass.setUniform("DynamicTransforms", transform)
					renderer.render(pass, layer)
				}
			}
		}

		outlinedLayers.forEach { (id, idLayers) ->
			val style = chunks.firstNotNullOfOrNull { it.first.getOutlineStyle(id) } ?: OutlineStyle.DEFAULT

			RegionRenderer.createRenderPass("$name Outlined Draw $id", depth)?.use { pass ->
				renderOutlined(pass, chunks, idLayers, id) { it.pipeline }
			}

			OutlineRenderer.beginGroupPass("$name Group $id")
			val groupTarget = OutlineRenderer.getGroupView() ?: return@forEach
			val groupDepthView = OutlineRenderer.getGroupDepthView() ?: return@forEach

			RenderSystem.getDevice()
				.createCommandEncoder()
				.createRenderPass(
					{ "$name Outline Group $id - Draw" },
					groupTarget,
					OptionalInt.empty(),
					groupDepthView,
					OptionalDouble.empty()
				)?.use { pass ->
					renderOutlined(pass, chunks, idLayers, id) { it.outlinePipeline }
				}

			OutlineRenderer.endGroupPass(style, depth)
		}
	}

	private fun renderOutlined(
		pass: RenderPass,
		chunks: List<Pair<RegionRenderer, GpuBufferSlice>>,
		layers: List<RenderLayer<*, *>>,
		id: Int,
		pipeline: (RenderLayer<*, *>) -> RenderPipeline
	) = layers.forEach { layer ->
		pass.setPipeline(pipeline(layer))
		RenderSystem.bindDefaultUniforms(pass)
		chunks.forEach { (renderer, transform) ->
			if (layer !in renderer.outlinedLayers(id)) return@forEach
			pass.setUniform("DynamicTransforms", transform)
			renderer.renderOutlined(pass, layer, id)
		}
	}
}
