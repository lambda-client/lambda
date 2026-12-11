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

import com.lambda.Lambda.mc
import com.lambda.event.events.RenderEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.LambdaRenderPipelines
import com.lambda.graphics.mc.CachedTubes
import com.lambda.graphics.mc.TubeMotion
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import com.lambda.gui.render.BlurPyramid
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuTexture
import com.mojang.blaze3d.textures.GpuTextureView
import com.mojang.blaze3d.textures.TextureFormat
import org.lwjgl.opengl.GL14
import java.util.OptionalDouble
import java.util.OptionalInt

class BloomRenderer(
	owner: Any,
	private val name: String,
	private val depthTest: () -> Boolean,
	private val radius: () -> Float,
	motion: () -> TubeMotion,
	cached: List<CachedTubes>,
	update: RenderBuilder.() -> Unit,
) {
	private val renderer = TubeLayers(name, motion, cached, update)
	private val pyramid = BlurPyramid("$name bloom")
	private var texture: GpuTexture? = null
	private var view: GpuTextureView? = null
	private var width = 0
	private var height = 0

	init {
		owner.listenUnsafe<RenderEvent.PreRenderWorld> { renderer.prepare(depthTest()) }
		owner.listenUnsafe<RenderEvent.RenderWorld> { render() }
	}

	private fun target(framebufferWidth: Int, framebufferHeight: Int): GpuTextureView {
		view?.takeIf { width == framebufferWidth && height == framebufferHeight }?.let { return it }
		view?.close()
		texture?.close()
		val created = RenderSystem.getDevice().createTexture(
			{ "$name glow" },
			GpuTexture.USAGE_RENDER_ATTACHMENT or GpuTexture.USAGE_TEXTURE_BINDING,
			TextureFormat.RGBA8,
			framebufferWidth, framebufferHeight, 1, 1,
		)
		texture = created
		width = framebufferWidth
		height = framebufferHeight
		return RenderSystem.getDevice().createTextureView(created).also { view = it }
	}

	private fun render() {
		if (renderer.empty) return
		val framebuffer = mc.framebuffer ?: return
		val glow = target(framebuffer.textureWidth, framebuffer.textureHeight)
		val depthView = if (depthTest()) framebuffer.depthAttachmentView else RendererUtils.getXrayDepthView()
		val transforms = renderer.transforms()
		try {
			RenderSystem.getDevice().createCommandEncoder()
				.createRenderPass({ "$name glow" }, glow, OptionalInt.of(0), depthView, OptionalDouble.empty())
				.use { pass ->
					pass.setPipeline(LambdaRenderPipelines.WORLD_TUBES)
					RenderSystem.bindDefaultUniforms(pass)
					GL14.glBlendEquation(GL14.GL_MAX)
					renderer.draw(pass, transforms)
				}
		} finally {
			GL14.glBlendEquation(GL14.GL_FUNC_ADD)
		}
		val blurred = pyramid.blur(glow, width, height, radius())
		RenderSystem.getDevice().createCommandEncoder()
			.createRenderPass({ "$name bloom" }, framebuffer.colorAttachmentView, OptionalInt.empty())
			.use { pass ->
				pass.setPipeline(LambdaRenderPipelines.WORLD_BLOOM)
				pass.bindTexture("InSampler", blurred, RenderSystem.getSamplerCache().get(FilterMode.LINEAR))
				pass.draw(0, 3)
			}
	}

	companion object {
		@RenderDsl
		fun Any.bloomRenderer(
			name: String,
			depthTest: () -> Boolean = { false },
			radius: () -> Float = { 16f },
			motion: () -> TubeMotion = { TubeMotion.STILL },
			cached: List<CachedTubes> = emptyList(),
			update: RenderBuilder.() -> Unit,
		) = BloomRenderer(this, name, depthTest, radius, motion, cached, update)
	}
}
