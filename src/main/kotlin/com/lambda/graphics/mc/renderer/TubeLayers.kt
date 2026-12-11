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
import com.lambda.graphics.RenderMain
import com.lambda.graphics.mc.CachedTubes
import com.lambda.graphics.mc.RegionRenderer
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.TubeMotion
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.GpuBufferSlice
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.buffers.Std140SizeCalculator
import com.mojang.blaze3d.systems.RenderPass
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.util.math.Vec3d
import org.joml.Vector3f
import org.joml.Vector4f
import org.lwjgl.system.MemoryStack

internal class TubeLayers(
	private val label: String,
	private val motion: () -> TubeMotion,
	cached: List<CachedTubes>,
	private val live: RenderBuilder.() -> Unit,
) {
	private class Layer(val source: CachedTubes) {
		val region = RegionRenderer()
		var origin: Vec3d = Vec3d.ZERO
		var built: Any? = Unbuilt
	}

	private val layers = cached.map(::Layer)
	private val fresh = RegionRenderer()

	private val uniforms: GpuBuffer by lazy {
		RenderSystem.getDevice().createBuffer({ "$label motion" }, GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_COPY_DST, UNIFORM_SIZE.toLong())
	}

	val empty: Boolean get() = !fresh.hasStyledEdgeData() && layers.none { it.region.hasStyledEdgeData() }

	fun prepare(depthTest: Boolean) {
		val camera = mc.gameRenderer.camera.pos
		for (layer in layers) {
			val key = depthTest to layer.source.revision()
			if (key == layer.built) continue
			layer.origin = camera
			layer.region.upload(RenderBuilder(camera, depthTest, tubes = true).also(layer.source.build).collector)
			layer.built = key
		}
		fresh.upload(RenderBuilder(camera, depthTest, tubes = true).also(live).collector)
		write(motion())
	}

	fun transforms(): List<GpuBufferSlice> {
		val camera = mc.gameRenderer.camera.pos
		return layers.map { transform(it.origin.subtract(camera)) } + transform(Vec3d.ZERO)
	}

	fun draw(pass: RenderPass, transforms: List<GpuBufferSlice>) {
		pass.setUniform("TubeMotion", uniforms)
		layers.forEachIndexed { index, layer ->
			if (!layer.region.hasStyledEdgeData()) return@forEachIndexed
			pass.setUniform("DynamicTransforms", transforms[index])
			layer.region.renderStyledEdges(pass)
		}
		if (fresh.hasStyledEdgeData()) {
			pass.setUniform("DynamicTransforms", transforms.last())
			fresh.renderStyledEdges(pass)
		}
	}

	private fun transform(offset: Vec3d) = RenderSystem.getDynamicUniforms().write(
		RenderMain.cameraRotationMatrix,
		Vector4f(1f, 1f, 1f, 1f),
		Vector3f(offset.x.toFloat(), offset.y.toFloat(), offset.z.toFloat()),
		RendererUtils.createGlintTransform(0.125f),
	)

	private fun write(motion: TubeMotion) {
		MemoryStack.stackPush().use { stack ->
			val builder = Std140Builder.onStack(stack, UNIFORM_SIZE)
				.putVec4(motion.head, motion.aheadSpan, motion.tailStart, motion.front)
				.putVec4(motion.now, motion.firmSeconds, motion.springHeld, motion.springDrift)
				.putVec4(motion.startFade, motion.aheadFade, motion.faintAlpha, motion.faintWidth)
				.putVec4(motion.frontSoft, motion.pulseShift, 0f, 0f)
			val fades = motion.fades
			for (slot in 0 until TubeMotion.FADE_SLOTS step 4) {
				builder.putVec4(fades.getOrElse(slot) { 0f }, fades.getOrElse(slot + 1) { 0f }, fades.getOrElse(slot + 2) { 0f }, fades.getOrElse(slot + 3) { 0f })
			}
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(uniforms.slice(), builder.get())
		}
	}

	private object Unbuilt

	private companion object {
		val UNIFORM_SIZE = Std140SizeCalculator().apply { repeat(4 + TubeMotion.FADE_SLOTS / 4) { putVec4() } }.get()
	}
}
