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
import com.lambda.graphics.outline.OutlineRenderer
import com.lambda.graphics.outline.OutlineStyle
import com.lambda.graphics.text.FontHandler
import com.lambda.graphics.texture.LambdaImageAtlas
import com.mojang.blaze3d.buffers.GpuBufferSlice
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode

abstract class AbstractRenderer(val name: String, var depthTest: () -> Boolean) {
	protected abstract fun getRendererTransforms(): List<Pair<RegionRenderer, GpuBufferSlice>>

	fun render() {
		val depth = depthTest()
		val chunks = getRendererTransforms()
		if (chunks.isEmpty()) return

		val modelChunks = chunks.filter { (renderer, _) -> renderer.hasModelData() }
		if (modelChunks.isNotEmpty()) {
			RegionRenderer.createRenderPass("$name Models", depth)?.use { pass ->
				pass.setPipeline(RendererUtils.modelPipeline)
				RenderSystem.bindDefaultUniforms(pass)

				modelChunks.forEach { (renderer, transform) ->
					pass.setUniform("DynamicTransforms", transform)
					renderer.renderModels(pass)
				}
			}
		}

		RegionRenderer.createRenderPass("$name Faces", depth)?.use { pass ->
			pass.setPipeline(RendererUtils.facesPipeline)
			RenderSystem.bindDefaultUniforms(pass)
			chunks.forEach { (renderer, transform) ->
				pass.setUniform("DynamicTransforms", transform)
				renderer.renderFaces(pass)
			}
		}

		RegionRenderer.createRenderPass("$name Edges", depth)?.use { pass ->
			pass.setPipeline(RendererUtils.linesPipeline)
			RenderSystem.bindDefaultUniforms(pass)
			chunks.forEach { (renderer, transform) ->
				pass.setUniform("DynamicTransforms", transform)
				renderer.renderEdges(pass)
			}
		}

		val font = FontHandler.activeFont
		val textureView = font.textureView
		val sampler = font.sampler
		val textChunks = chunks.filter { (renderer, _) -> renderer.hasTextData() }
		if (textChunks.isNotEmpty()) {
			if (textureView != null && sampler != null) {
				RegionRenderer.createRenderPass("$name Text", depth)?.use { pass ->
					pass.setPipeline(RendererUtils.textPipeline)
					RenderSystem.bindDefaultUniforms(pass)
					pass.bindTexture("Sampler0", textureView, sampler)
					textChunks.forEach { (renderer, transform) ->
						pass.setUniform("DynamicTransforms", transform)
						renderer.renderText(pass)
					}
				}
			}
		}

		val imageChunks = chunks.filter { (renderer, _) -> renderer.hasImageData() }
		if (imageChunks.isNotEmpty()) {
			LambdaImageAtlas.processPendingLoads()

			RegionRenderer.createRenderPass("$name Images", depth)?.use { pass ->
				pass.setPipeline(RendererUtils.imagePipeline)
				RenderSystem.bindDefaultUniforms(pass)

				imageChunks.forEach { (renderer, transform) ->
					pass.setUniform("DynamicTransforms", transform)
					renderer.renderImages(pass)
				}
			}
		}

		val outlinedIds = chunks.flatMap { it.first.getOutlineIds() }.toSet()
		if (outlinedIds.isNotEmpty()) {
			val nearestSampler = RenderSystem.getSamplerCache().get(FilterMode.NEAREST)

			LambdaImageAtlas.processPendingLoads()

			outlinedIds.forEach { id ->
				val style = chunks.firstNotNullOfOrNull { it.first.getOutlineStyle(id) } ?: OutlineStyle.DEFAULT

				RegionRenderer.createRenderPass("$name Outlined Draw $id", depth)?.use { pass ->
					pass.setPipeline(RendererUtils.modelPipeline)
					RenderSystem.bindDefaultUniforms(pass)
					chunks.forEach { (renderer, transform) ->
						if (renderer.hasOutlinedData(id)) {
							pass.setUniform("DynamicTransforms", transform)
							renderer.renderOutlinedModels(pass, id)
						}
					}

					pass.setPipeline(RendererUtils.facesPipeline)
					RenderSystem.bindDefaultUniforms(pass)
					chunks.forEach { (renderer, transform) ->
						if (renderer.hasOutlinedData(id)) {
							pass.setUniform("DynamicTransforms", transform)
							renderer.renderOutlinedFaces(pass, id)
						}
					}

					pass.setPipeline(RendererUtils.linesPipeline)
					RenderSystem.bindDefaultUniforms(pass)
					chunks.forEach { (renderer, transform) ->
						if (renderer.hasOutlinedData(id)) {
							pass.setUniform("DynamicTransforms", transform)
							renderer.renderOutlinedEdges(pass, id)
						}
					}

					if (textureView != null) {
						pass.setPipeline(RendererUtils.textPipeline)
						RenderSystem.bindDefaultUniforms(pass)
						pass.bindTexture("Sampler0", textureView, font.sampler ?: nearestSampler)
						chunks.forEach { (renderer, transform) ->
							if (renderer.hasOutlinedData(id)) {
								pass.setUniform("DynamicTransforms", transform)
								renderer.renderOutlinedText(pass, id)
							}
						}
					}

					pass.setPipeline(RendererUtils.imagePipeline)
					RenderSystem.bindDefaultUniforms(pass)
					chunks.forEach { (renderer, transform) ->
						if (renderer.hasOutlinedData(id)) {
							pass.setUniform("DynamicTransforms", transform)
							renderer.renderOutlinedImages(pass, id)
						}
					}
				}

				OutlineRenderer.beginGroupPass("$name Group $id")
				val groupTarget = OutlineRenderer.getGroupView() ?: return@forEach
				val groupDepthView = OutlineRenderer.getGroupDepthView() ?: return@forEach

				RenderSystem.getDevice()
					.createCommandEncoder()
					.createRenderPass(
						{ "$name Outline Group $id - Draw" },
						groupTarget,
						java.util.OptionalInt.empty(),
						groupDepthView,
						java.util.OptionalDouble.empty()
					)?.use { pass ->
						pass.setPipeline(RendererUtils.outlineFacesPipeline)
						RenderSystem.bindDefaultUniforms(pass)
						chunks.forEach { (renderer, transform) ->
							if (renderer.hasOutlinedData(id)) {
								pass.setUniform("DynamicTransforms", transform)
								renderer.renderOutlinedFaces(pass, id)
							}
						}

						pass.setPipeline(RendererUtils.outlineEdgesPipeline)
						RenderSystem.bindDefaultUniforms(pass)
						chunks.forEach { (renderer, transform) ->
							if (renderer.hasOutlinedData(id)) {
								pass.setUniform("DynamicTransforms", transform)
								renderer.renderOutlinedEdges(pass, id)
							}
						}

						if (textureView != null) {
							pass.setPipeline(RendererUtils.outlineTextPipeline)
							RenderSystem.bindDefaultUniforms(pass)
							pass.bindTexture("Sampler0", textureView, sampler ?: nearestSampler)
							chunks.forEach { (renderer, transform) ->
								if (renderer.hasOutlinedData(id)) {
									pass.setUniform("DynamicTransforms", transform)
									renderer.renderOutlinedText(pass, id)
								}
							}
						}

						pass.setPipeline(RendererUtils.outlineImagePipeline)
						RenderSystem.bindDefaultUniforms(pass)
						chunks.forEach { (renderer, transform) ->
							if (renderer.hasOutlinedData(id)) {
								pass.setUniform("DynamicTransforms", transform)
								renderer.renderOutlinedImages(pass, id)
							}
						}

						pass.setPipeline(RendererUtils.outlineModelPipeline)
						RenderSystem.bindDefaultUniforms(pass)
						chunks.forEach { (renderer, transform) ->
							if (renderer.hasOutlinedData(id)) {
								pass.setUniform("DynamicTransforms", transform)
								renderer.renderOutlinedModels(pass, id)
							}
						}
					}

				OutlineRenderer.endGroupPass(style, depth)
			}
		}
	}

}
