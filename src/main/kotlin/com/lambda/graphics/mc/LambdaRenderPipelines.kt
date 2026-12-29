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

import com.lambda.core.Loadable
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.DepthTestFunction
import com.mojang.blaze3d.vertex.VertexFormat
import net.minecraft.client.gl.RenderPipelines
import net.minecraft.client.gl.UniformType
import net.minecraft.client.render.VertexFormats
import net.minecraft.util.Identifier

object LambdaRenderPipelines : Loadable {
	override val priority get() = 100

	private val LAMBDA_ESP_SNIPPET = RenderPipeline.builder(RenderPipelines.TRANSFORMS_AND_PROJECTION_SNIPPET).buildSnippet()

	private fun lambda(path: String) = Identifier.of("lambda", path)

	fun worldPipeline(
		location: Identifier,
		shader: Identifier,
		format: VertexFormat,
		drawMode: VertexFormat.DrawMode = VertexFormat.DrawMode.QUADS,
		globals: Boolean = false,
		depthWrite: Boolean = false,
		block: RenderPipeline.Builder.() -> Unit = {}
	): RenderPipeline {
		val builder =
			if (globals) RenderPipeline.builder(LAMBDA_ESP_SNIPPET, RenderPipelines.GLOBALS_SNIPPET)
			else RenderPipeline.builder(LAMBDA_ESP_SNIPPET)

		return RenderPipelines.register(
			builder
				.withLocation(location)
				.withVertexShader(shader)
				.withFragmentShader(shader)
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(depthWrite)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(format, drawMode)
				.apply(block)
				.build()
		)
	}

	fun guiPipeline(
		location: Identifier,
		fragmentShader: Identifier,
		samplers: List<String>,
		uniform: String? = null,
		blend: BlendFunction? = null
	): RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder()
				.withLocation(location)
				.withVertexShader("core/screenquad")
				.withFragmentShader(fragmentShader)
				.apply {
					samplers.forEach { withSampler(it) }
					uniform?.let { withUniform(it, UniformType.UNIFORM_BUFFER) }
					blend?.let { withBlend(it) } ?: withoutBlend()
				}
				.withDepthWrite(false)
				.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(VertexFormats.EMPTY, VertexFormat.DrawMode.TRIANGLES)
				.build()
		)

	private val lineUniforms: RenderPipeline.Builder.() -> Unit = {
		withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
		withUniform("Projection", UniformType.UNIFORM_BUFFER)
	}

	val LINES: RenderPipeline =
		worldPipeline(
			lambda("pipeline/lines"),
			lambda("core/lines"),
			LambdaVertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH,
			globals = true,
			block = lineUniforms
		)

	val QUADS: RenderPipeline =
		worldPipeline(
			lambda("pipeline/quads"),
			lambda("core/quads"),
			LambdaVertexFormats.POSITION_COLOR_QUAD,
			globals = true
		) { withShaderDefine("EDGE_ANTIALIAS") }

	val SDF_TEXT: RenderPipeline =
		worldPipeline(
			lambda("pipeline/sdf_text"),
			lambda("core/sdf_text"),
			LambdaVertexFormats.POSITION_TEXTURE_COLOR_ANCHOR_SDF,
			globals = true
		) { withSampler("Sampler0") }

	val IMAGES: RenderPipeline =
		worldPipeline(
			lambda("pipeline/image"),
			lambda("core/image"),
			LambdaVertexFormats.IMAGE_FORMAT
		) { withSampler("Sampler0") }

	val MODELS: RenderPipeline =
		worldPipeline(
			lambda("pipeline/model"),
			lambda("core/model"),
			LambdaVertexFormats.MODEL_FORMAT,
			depthWrite = true
		) {
			withSampler("Sampler0")
			withCull(true)
		}

	val WORLD_STYLED_LINES: RenderPipeline =
		worldPipeline(
			lambda("pipeline/world_styled_lines"),
			lambda("core/world_styled_lines"),
			LambdaVertexFormats.STYLED_LINE,
			globals = true,
			block = lineUniforms
		)

	val WORLD_TUBES: RenderPipeline =
		worldPipeline(
			lambda("pipeline/world_tubes"),
			lambda("core/world_tubes"),
			LambdaVertexFormats.TUBE_LINE,
			globals = true
		) {
			lineUniforms()
			withUniform("TubeMotion", UniformType.UNIFORM_BUFFER)
			withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA)
		}

	val OUTLINE_LINES: RenderPipeline =
		worldPipeline(
			lambda("pipeline/outline_lines"),
			lambda("core/lines"),
			LambdaVertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH,
			globals = true,
			depthWrite = true,
			block = lineUniforms
		)

	val OUTLINE_QUADS: RenderPipeline =
		worldPipeline(
			lambda("pipeline/outline_quads"),
			lambda("core/quads"),
			LambdaVertexFormats.POSITION_COLOR_QUAD,
			globals = true,
			depthWrite = true
		)

	val OUTLINE_SDF_TEXT: RenderPipeline =
		worldPipeline(
			lambda("pipeline/outline_sdf_text"),
			lambda("core/sdf_text"),
			LambdaVertexFormats.POSITION_TEXTURE_COLOR_ANCHOR_SDF,
			globals = true,
			depthWrite = true
		) { withSampler("Sampler0") }

	val OUTLINE_IMAGES: RenderPipeline =
		worldPipeline(
			lambda("pipeline/outline_image"),
			lambda("core/image"),
			LambdaVertexFormats.IMAGE_FORMAT,
			depthWrite = true
		) { withSampler("Sampler0") }

	val OUTLINE_ID: RenderPipeline =
		worldPipeline(
			lambda("pipeline/outline_id"),
			lambda("core/outline_id"),
			LambdaVertexFormats.OUTLINE_ID_FORMAT,
			VertexFormat.DrawMode.TRIANGLES,
			globals = true,
			depthWrite = true
		) {
			withSampler("Sampler0")
			withoutBlend()
		}

	val OUTLINE_SOBEL: RenderPipeline =
		worldPipeline(
			lambda("pipeline/outline_sobel"),
			lambda("core/outline_sobel"),
			VertexFormats.POSITION_TEXTURE
		) {
			withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
			withSampler("Sampler0")
			withSampler("Sampler1")
			withSampler("Sampler2")
			withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
		}

	val GUI_BLIT =
		guiPipeline(
			lambda("pipeline/gui_blit"),
			Identifier.ofVanilla("core/blit_screen"),
			samplers = listOf("InSampler"),
			blend = BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA
		)

	val WORLD_BLOOM =
		guiPipeline(
			lambda("pipeline/world_bloom"),
			Identifier.ofVanilla("core/blit_screen"),
			samplers = listOf("InSampler"),
			blend = BlendFunction.ADDITIVE
		)

	val WORLD_TUBE_LAYER =
		guiPipeline(
			lambda("pipeline/world_tube_layer"),
			Identifier.ofVanilla("core/blit_screen"),
			samplers = listOf("InSampler"),
			blend = BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA
		)

	val GUI_COMPOSITE =
		guiPipeline(
			lambda("pipeline/gui_composite"),
			lambda("core/gui_composite"),
			samplers = listOf("GuiSampler", "BackdropSampler", "GlowSampler"),
			uniform = "GuiEffects",
			blend = BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA
		)

	val GUI_BLUR_DOWN =
		guiPipeline(
			lambda("pipeline/gui_blur_down"),
			lambda("core/gui_blur_down"),
			samplers = listOf("InSampler"),
			uniform = "BlurSpread"
		)

	val GUI_BLUR_UP =
		guiPipeline(
			lambda("pipeline/gui_blur_up"),
			lambda("core/gui_blur_up"),
			samplers = listOf("InSampler"),
			uniform = "BlurSpread"
		)
}
