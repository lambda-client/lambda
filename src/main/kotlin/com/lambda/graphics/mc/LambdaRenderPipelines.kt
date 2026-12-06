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

	val LINES: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET, RenderPipelines.GLOBALS_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/lines"))
				.withVertexShader(Identifier.of("lambda", "core/lines"))
				.withFragmentShader(Identifier.of("lambda", "core/lines"))
				.withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
				.withUniform("Projection", UniformType.UNIFORM_BUFFER)
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(false)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(
					LambdaVertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH,
					VertexFormat.DrawMode.QUADS
				)
				.build()
		)

	val QUADS: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET, RenderPipelines.GLOBALS_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/quads"))
				.withVertexShader(Identifier.of("lambda", "core/faces"))
				.withFragmentShader(Identifier.of("lambda", "core/faces"))
				.withShaderDefine("EDGE_ANTIALIAS")
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(false)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(LambdaVertexFormats.POSITION_COLOR_QUAD, VertexFormat.DrawMode.QUADS)
				.build()
		)

	val SDF_TEXT: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET, RenderPipelines.GLOBALS_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/sdf_text"))
				.withVertexShader(Identifier.of("lambda", "core/sdf_text"))
				.withFragmentShader(Identifier.of("lambda", "core/sdf_text"))
				.withSampler("Sampler0")
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(false)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(LambdaVertexFormats.POSITION_TEXTURE_COLOR_ANCHOR_SDF, VertexFormat.DrawMode.QUADS)
				.build()
		)

	val IMAGES: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/image"))
				.withVertexShader(Identifier.of("lambda", "core/image"))
				.withFragmentShader(Identifier.of("lambda", "core/image"))
				.withSampler("Sampler0")
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(false)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(
					LambdaVertexFormats.IMAGE_FORMAT,
					VertexFormat.DrawMode.QUADS
				)
				.build()
		)

	val MODELS: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/model"))
				.withVertexShader(Identifier.of("lambda", "core/model"))
				.withFragmentShader(Identifier.of("lambda", "core/model"))
				.withSampler("Sampler0")
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(true)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(true)
				.withVertexFormat(
					LambdaVertexFormats.MODEL_FORMAT,
					VertexFormat.DrawMode.QUADS
				)
				.build()
		)

	val OUTLINE_LINES: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET, RenderPipelines.GLOBALS_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/outline_lines"))
				.withVertexShader(Identifier.of("lambda", "core/lines"))
				.withFragmentShader(Identifier.of("lambda", "core/lines"))
				.withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
				.withUniform("Projection", UniformType.UNIFORM_BUFFER)
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(true)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(
					LambdaVertexFormats.POSITION_COLOR_NORMAL_LINE_WIDTH,
					VertexFormat.DrawMode.QUADS
				)
				.build()
		)

	val OUTLINE_QUADS: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET, RenderPipelines.GLOBALS_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/outline_quads"))
				.withVertexShader(Identifier.of("lambda", "core/faces"))
				.withFragmentShader(Identifier.of("lambda", "core/faces"))
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(true)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(LambdaVertexFormats.POSITION_COLOR_QUAD, VertexFormat.DrawMode.QUADS)
				.build()
		)

	val OUTLINE_SDF_TEXT: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET, RenderPipelines.GLOBALS_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/outline_sdf_text"))
				.withVertexShader(Identifier.of("lambda", "core/sdf_text"))
				.withFragmentShader(Identifier.of("lambda", "core/sdf_text"))
				.withSampler("Sampler0")
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(true)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(LambdaVertexFormats.POSITION_TEXTURE_COLOR_ANCHOR_SDF, VertexFormat.DrawMode.QUADS)
				.build()
		)

	val OUTLINE_IMAGES: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/outline_image"))
				.withVertexShader(Identifier.of("lambda", "core/image"))
				.withFragmentShader(Identifier.of("lambda", "core/image"))
				.withSampler("Sampler0")
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(true)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(
					LambdaVertexFormats.IMAGE_FORMAT,
					VertexFormat.DrawMode.QUADS
				)
				.build()
		)

	val OUTLINE_ID: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET, RenderPipelines.GLOBALS_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/outline_id"))
				.withVertexShader(Identifier.of("lambda", "core/outline_id"))
				.withFragmentShader(Identifier.of("lambda", "core/outline_id"))
				.withSampler("Sampler0")
				.withoutBlend()
				.withDepthWrite(true)
				.withDepthTestFunction(DepthTestFunction.LEQUAL_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(
					LambdaVertexFormats.OUTLINE_ID_FORMAT,
					VertexFormat.DrawMode.TRIANGLES
				)
				.build()
		)

	val OUTLINE_SOBEL: RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder(LAMBDA_ESP_SNIPPET)
				.withLocation(Identifier.of("lambda", "pipeline/outline_sobel"))
				.withVertexShader(Identifier.of("lambda", "core/outline_sobel"))
				.withFragmentShader(Identifier.of("lambda", "core/outline_sobel"))
				.withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
				.withSampler("Sampler0")
				.withSampler("Sampler1")
				.withSampler("Sampler2")
				.withBlend(BlendFunction.TRANSLUCENT)
				.withDepthWrite(false)
				.withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
				.withCull(false)
				.withVertexFormat(
					VertexFormats.POSITION_TEXTURE,
					VertexFormat.DrawMode.QUADS
				)
				.build()
		)

	private fun guiPass(
		name: String,
		fragmentShader: Identifier,
		samplers: List<String>,
		uniform: String? = null,
		blend: BlendFunction? = null,
	): RenderPipeline =
		RenderPipelines.register(
			RenderPipeline.builder()
				.withLocation(Identifier.of("lambda", "pipeline/$name"))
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

	val GUI_BLIT =
		guiPass(
			"gui_blit",
			Identifier.ofVanilla("core/blit_screen"),
			samplers = listOf("InSampler"),
			blend = BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA
		)

	val GUI_COMPOSITE =
		guiPass(
			"gui_composite",
			Identifier.of("lambda", "core/gui_composite"),
			samplers = listOf("GuiSampler", "BackdropSampler", "GlowSampler"),
			uniform = "GuiEffects",
			blend = BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA
		)

	val GUI_BLUR_DOWN =
		guiPass(
			"gui_blur_down",
			Identifier.of("lambda", "core/gui_blur_down"),
			samplers = listOf("InSampler"),
			uniform = "BlurSpread"
		)

	val GUI_BLUR_UP =
		guiPass(
			"gui_blur_up",
			Identifier.of("lambda", "core/gui_blur_up"),
			samplers = listOf("InSampler"),
			uniform = "BlurSpread"
		)
}
