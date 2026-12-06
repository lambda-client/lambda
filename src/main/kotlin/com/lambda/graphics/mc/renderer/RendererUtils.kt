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

import androidx.compose.ui.geometry.Offset
import com.lambda.Lambda.mc
import com.lambda.graphics.RenderMain.projModel
import com.lambda.graphics.mc.LambdaRenderPipelines
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.GpuTexture
import com.mojang.blaze3d.textures.GpuTextureView
import com.mojang.blaze3d.textures.TextureFormat
import net.minecraft.util.math.Vec3d
import org.joml.Vector2f
import org.joml.Vector4f
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt

@Suppress("unused")
object RendererUtils {
	val facesPipeline: RenderPipeline get() = LambdaRenderPipelines.QUADS
	val linesPipeline: RenderPipeline get() = LambdaRenderPipelines.LINES
	val textPipeline: RenderPipeline get() = LambdaRenderPipelines.SDF_TEXT
	val imagePipeline: RenderPipeline get() = LambdaRenderPipelines.IMAGES
	val modelPipeline: RenderPipeline get() = LambdaRenderPipelines.MODELS

	val outlineFacesPipeline: RenderPipeline get() = LambdaRenderPipelines.OUTLINE_QUADS
	val outlineEdgesPipeline: RenderPipeline get() = LambdaRenderPipelines.OUTLINE_LINES
	val outlineTextPipeline: RenderPipeline get() = LambdaRenderPipelines.OUTLINE_SDF_TEXT
	val outlineImagePipeline: RenderPipeline get() = LambdaRenderPipelines.OUTLINE_IMAGES
	val outlineModelPipeline: RenderPipeline get() = LambdaRenderPipelines.MODELS

	private var xrayDepthTexture: GpuTexture? = null
	private var xrayDepthView: GpuTextureView? = null
	private var xrayDepthWidth = 0
	private var xrayDepthHeight = 0

	fun getXrayDepthView(): GpuTextureView? {
		val framebuffer = mc.framebuffer ?: return null
		val width = framebuffer.textureWidth
		val height = framebuffer.textureHeight

		if (xrayDepthTexture == null || xrayDepthWidth != width || xrayDepthHeight != height) {
			xrayDepthView?.close()
			xrayDepthTexture?.close()

			val gpuDevice = RenderSystem.getDevice()
			xrayDepthTexture = gpuDevice.createTexture(
				{ "Lambda Xray Depth Buffer" },
				15,
				TextureFormat.DEPTH32,
				width,
				height,
				1,
				1
			)
			xrayDepthView = gpuDevice.createTextureView(xrayDepthTexture)
			xrayDepthWidth = width
			xrayDepthHeight = height

			RenderSystem.getDevice()
				.createCommandEncoder()
				.createRenderPass(
					{ "Lambda Clear Xray Depth" },
					framebuffer.colorAttachmentView,
					java.util.OptionalInt.empty(),
					xrayDepthView,
					java.util.OptionalDouble.of(1.0)
				)?.close()
		}

		return xrayDepthView
	}

	fun clearXrayDepthBuffer() {
		val depthView = getXrayDepthView() ?: return
		val framebuffer = mc.framebuffer ?: return

		RenderSystem.getDevice()
			.createCommandEncoder()
			.createRenderPass(
				{ "Lambda Clear Xray Depth" },
				framebuffer.colorAttachmentView,
				java.util.OptionalInt.empty(),
				depthView,
				java.util.OptionalDouble.of(1.0)
			)?.close()
	}

	fun worldToScreenNormalized(worldPos: Vec3d): Vector2f? {
		val camera = mc.gameRenderer?.camera ?: return null
		val cameraPos = camera.pos

		val relX = (worldPos.x - cameraPos.x).toFloat()
		val relY = (worldPos.y - cameraPos.y).toFloat()
		val relZ = (worldPos.z - cameraPos.z).toFloat()

		val vec = Vector4f(relX, relY, relZ, 1f)
		projModel.transform(vec)

		val isBehind = vec.w < 0
		val w = if (abs(vec.w) < 0.001f) 0.001f else abs(vec.w)

		var ndcX = vec.x / w
		var ndcY = vec.y / w

		if (isBehind) {
			val len = sqrt(ndcX * ndcX + ndcY * ndcY)
			if (len > 0.0001f) {
				ndcX = (ndcX / len) * 3f
				ndcY = (ndcY / len) * 3f
			} else ndcY = -3f
		}

		val normalizedX = (ndcX + 1f) * 0.5f
		val normalizedY = (ndcY + 1f) * 0.5f

		return Vector2f(normalizedX, normalizedY)
	}

	fun worldToScreen(worldPos: Vec3d): Offset? {
		val normalized = worldToScreenNormalized(worldPos) ?: return null
		return Offset(normalized.x * mc.window.framebufferWidth, (1f - normalized.y) * mc.window.framebufferHeight)
	}

	val screenCenter get() = Offset(mc.window.framebufferWidth * 0.5f, mc.window.framebufferHeight * 0.5f)

	fun isOnScreen(worldPos: Vec3d): Boolean {
		val camera = mc.gameRenderer?.camera ?: return false
		val cameraPos = camera.pos

		val relX = (worldPos.x - cameraPos.x).toFloat()
		val relY = (worldPos.y - cameraPos.y).toFloat()
		val relZ = (worldPos.z - cameraPos.z).toFloat()
		val vec = Vector4f(relX, relY, relZ, 1f)
		projModel.transform(vec)
		if (vec.w <= 0) return false

		val pos = worldToScreenNormalized(worldPos) ?: return false
		return pos.x in 0f..1f && pos.y in 0f..1f
	}
}

fun GpuBuffer.upload(data: ByteBuffer) =
	RenderSystem.getDevice().createCommandEncoder().writeToBuffer(this.slice(), data)
