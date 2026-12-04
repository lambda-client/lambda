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

package com.lambda.gui.render

import com.lambda.Lambda.mc
import com.lambda.gui.core.GlState
import com.lambda.gui.core.SkiaContext
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.gl.Framebuffer
import net.minecraft.client.gl.GlBackend
import net.minecraft.client.gl.SimpleFramebuffer
import net.minecraft.client.gui.render.GuiRenderer
import net.minecraft.client.render.fog.FogRenderer
import net.minecraft.client.texture.GlTexture
import org.jetbrains.skia.BackendRenderTarget
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ContentChangeMode
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.FramebufferFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import org.jetbrains.skia.SurfaceColorFormat
import org.jetbrains.skia.SurfaceOrigin

object GameTarget {
	@JvmStatic
	var framebuffer: Framebuffer? = null
		private set

	@JvmStatic
	var scale = 1
		private set

	fun render(): Boolean {
		val changed = ItemAtlas.render() or GameCanvases.render()
		if (changed) import()
		return changed
	}

	private fun import() =
		GlState.borrow {
			val skia = SkiaContext.get()
			skia.resetGLAll()
			ItemAtlas.import(skia)
			GameCanvases.import(skia)
			skia.flush().submit(false)
		}

	fun release() {
		ItemAtlas.release()
		GameCanvases.release()
	}

	internal fun draw(renderer: GuiRenderer, framebuffer: Framebuffer, scale: Int) {
		RenderSystem.getDevice().createCommandEncoder()
			.clearColorAndDepthTextures(
				framebuffer.colorAttachment,
				0,
				framebuffer.depthAttachment,
				1.0
			)

		val projection = RenderSystem.getProjectionMatrixBuffer()
		val projectionType = RenderSystem.getProjectionType()
		val lights = RenderSystem.getShaderLights()
		val previousScale = this.scale
		this.framebuffer = framebuffer
		this.scale = scale
		try {
			renderer.incrementFrame()
			renderer.render(mc.gameRenderer.fogRenderer.getFogBuffer(FogRenderer.FogType.NONE))
		} finally {
			this.framebuffer = null
			this.scale = previousScale
			if (projection != null) RenderSystem.setProjectionMatrix(projection, projectionType)
			if (lights != null) RenderSystem.setShaderLights(lights)
		}
	}
}

internal class GameFramebuffer(name: String, val width: Int, val height: Int) : AutoCloseable {
	val framebuffer = SimpleFramebuffer(name, width, height, true)

	private val glFramebuffer =
		(framebuffer.colorAttachment as GlTexture)
			.getOrCreateFramebuffer((RenderSystem.getDevice() as GlBackend).bufferManager, null)
	private var renderTarget: BackendRenderTarget? = null
	private var surface: Surface? = null

	fun snapshot(skia: DirectContext): Image? {
		val surface = surface
			?: run {
				val renderTarget =
					BackendRenderTarget.makeGL(
						width,
						height,
						0,
						0,
						glFramebuffer,
						FramebufferFormat.GR_GL_RGBA8
					).also { renderTarget = it }
				Surface.makeFromBackendRenderTarget(
					skia,
					renderTarget,
					SurfaceOrigin.BOTTOM_LEFT,
					SurfaceColorFormat.RGBA_8888,
					ColorSpace.sRGB
				).also { surface = it }
			} ?: return null
		surface.notifyContentWillChange(ContentChangeMode.DISCARD)
		return surface.makeImageSnapshot()
	}

	override fun close() {
		surface?.close()
		renderTarget?.close()
		framebuffer.delete()
	}
}
