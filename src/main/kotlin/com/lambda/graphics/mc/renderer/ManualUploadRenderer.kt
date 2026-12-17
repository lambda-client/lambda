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
import com.lambda.event.Muteable
import com.lambda.event.events.RenderEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.RenderMain
import com.lambda.graphics.mc.RegionRenderer
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import com.mojang.blaze3d.buffers.GpuBufferSlice
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.util.math.Vec3d
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f

class ManualUploadRenderer<K : Any>(
	name: String,
	depthTest: () -> Boolean,
	private val muted: () -> Boolean,
	private val limit: () -> Int,
	private val onCull: (K) -> Unit
) : AbstractRenderer(name, depthTest), Muteable {
	override val isMuted get() = muted()

	private val meshes = HashMap<K, Mesh>()

	val size get() = meshes.size

	init {
		listenUnsafe<TickEvent.Pre> { cull() }

		listenUnsafe<RenderEvent.RenderWorld> { render() }
	}

	operator fun contains(key: K) = key in meshes

	fun upload(key: K, origin: Vec3d, block: RenderBuilder.() -> Unit) {
		val renderBuilder = RenderBuilder(origin, depthTest = depthTest()).apply(block)
		val mesh = meshes.getOrPut(key) { Mesh() }
		mesh.origin = origin
		mesh.renderer.upload(renderBuilder.collector)
		if (!mesh.renderer.hasData()) meshes.remove(key)
	}

	fun remove(key: K) {
		meshes.remove(key)?.renderer?.clearData()
	}

	fun clear() {
		meshes.values.forEach { it.renderer.clearData() }
		meshes.clear()
	}

	private fun cull() {
		val overflow = meshes.size - limit()
		if (overflow <= 0) return
		val cameraPos = mc.gameRenderer?.camera?.pos ?: return
		meshes.entries
			.sortedByDescending { it.value.origin.squaredDistanceTo(cameraPos) }
			.take(overflow)
			.forEach { (key, _) ->
				remove(key)
				onCull(key)
			}
	}

	override fun getRendererTransforms(): List<Pair<RegionRenderer, GpuBufferSlice>> {
		val cameraPos = mc.gameRenderer?.camera?.pos ?: return emptyList()

		return meshes.values.map { mesh ->
			val offsetX = (mesh.origin.x - cameraPos.x).toFloat()
			val offsetY = (mesh.origin.y - cameraPos.y).toFloat()
			val offsetZ = (mesh.origin.z - cameraPos.z).toFloat()

			val dynamicTransform = RenderSystem.getDynamicUniforms()
				.write(
					RenderMain.cameraRotationMatrix,
					Vector4f(1f, 1f, 1f, 1f),
					Vector3f(offsetX, offsetY, offsetZ),
					Matrix4f()
				)

			mesh.renderer to dynamicTransform
		}
	}

	private class Mesh {
		var origin: Vec3d = Vec3d.ZERO
		val renderer = RegionRenderer()
	}

	companion object {
		@RenderDsl
		fun <K : Any> Any.manualUploadRenderer(
			name: String,
			depthTest: () -> Boolean = { false },
			muted: () -> Boolean = { (this as? Muteable)?.isMuted == true },
			limit: () -> Int = { Int.MAX_VALUE },
			onCull: (K) -> Unit = {}
		) = ManualUploadRenderer(name, depthTest, muted, limit, onCull)
	}
}
