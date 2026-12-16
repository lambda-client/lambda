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
import com.lambda.config.ClientConfig
import com.lambda.event.Muteable
import com.lambda.event.events.RenderEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.RenderMain
import com.lambda.graphics.mc.RegionRenderer
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import com.lambda.util.world.FastVector
import com.lambda.util.world.ScanRegion
import com.lambda.util.world.ScanUnit
import com.lambda.util.world.WorldScanner
import com.lambda.util.world.fastVectorOf
import com.mojang.blaze3d.buffers.GpuBufferSlice
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.util.math.ChunkPos
import net.minecraft.util.math.Vec3d
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque

class ChunkedRenderer(
	name: String,
	private val preChunkBuild: (ChunkPos) -> Unit = {},
	private val preChunkClear: (ChunkPos) -> Unit = {},
	depthTest: () -> Boolean,
	private val muted: () -> Boolean,
	private val update: RenderBuilder.(FastVector) -> Unit
) : AbstractRenderer(name, depthTest), Muteable {
	override val isMuted get() = muted()

	private val meshes = ConcurrentHashMap<Long, ChunkMesh>()
	private val pendingBuilds = ConcurrentHashMap<Long, ChunkBuild>()
	private val uploadQueue = ConcurrentLinkedDeque<Long>()

	private val scanner =
		WorldScanner(
			ScanUnit.Chunk,
			neighborUpdates = true,
			neighborLoads = true,
			scansPerTick = { ClientConfig.chunkRebuildsPerTick },
			muted = muted,
			onUpdate = { key, build ->
				pendingBuilds[key] = build
				uploadQueue.add(key)
			},
			onRemove = ::remove,
			onClear = ::removeAll
		) { region -> build(region, depthTest()) }

	init {
		listenUnsafe<TickEvent.Pre> {
			val polls = minOf(ClientConfig.chunkUploadsPerTick, uploadQueue.size)
			repeat(polls) { uploadQueue.poll()?.let { upload(it) } }
		}

		listenUnsafe<RenderEvent.RenderWorld> { render() }
	}

	fun rebuildChunk(x: Int, z: Int) = scanner.markDirty(x, z)

	fun rebuild() = scanner.rescan()

	fun clear() = scanner.clear()

	override fun getRendererTransforms(): List<Pair<RegionRenderer, GpuBufferSlice>> {
		val cameraPos = mc.gameRenderer?.camera?.pos ?: return emptyList()

		val activeChunks = meshes.values.filter { it.renderer.hasData() }
		if (activeChunks.isEmpty()) return emptyList()

		return activeChunks.map { mesh ->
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

	private fun build(region: ScanRegion, depthTest: Boolean): ChunkBuild {
		val origin =
			Vec3d(
				region.minX.toDouble(),
				region.minY.toDouble(),
				region.minZ.toDouble()
			)
		val scope = RenderBuilder(origin, depthTest = depthTest)

		preChunkBuild(region.chunk.pos)
		region.forEachPos { x, y, z -> update(scope, fastVectorOf(x, y, z)) }

		return ChunkBuild(origin, scope)
	}

	private fun upload(key: Long) {
		val build = pendingBuilds.remove(key) ?: return
		meshes.getOrPut(key) { ChunkMesh(build.origin) }.renderer.upload(build.scope.collector)
	}

	private fun remove(key: Long) {
		pendingBuilds.remove(key)
		preChunkClear(ChunkPos(key))
		meshes.remove(key)?.renderer?.clearData()
	}

	private fun removeAll() {
		uploadQueue.clear()
		(meshes.keys + pendingBuilds.keys).forEach { remove(it) }
	}

	private class ChunkBuild(val origin: Vec3d, val scope: RenderBuilder)

	private class ChunkMesh(val origin: Vec3d) {
		val renderer = RegionRenderer()
	}

	companion object {
		@RenderDsl
		fun Any.chunkedRenderer(
			name: String,
			preChunkBuild: (ChunkPos) -> Unit = {},
			preChunkClear: (ChunkPos) -> Unit = {},
			depthTest: () -> Boolean = { false },
			muted: () -> Boolean = { (this as? Muteable)?.isMuted == true },
			update: RenderBuilder.(FastVector) -> Unit
		) = ChunkedRenderer(name, preChunkBuild, preChunkClear, depthTest, muted, update)
	}
}
