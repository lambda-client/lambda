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

import com.lambda.graphics.mc.layer.LineLayer
import com.lambda.graphics.mc.layer.LineVertex
import com.lambda.graphics.mc.layer.QuadLayer
import com.lambda.graphics.mc.layer.QuadVertex
import com.lambda.graphics.mc.layer.RenderLayer
import com.lambda.graphics.outline.OutlineStyle
import net.minecraft.util.math.Vec3d
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import java.awt.Color

@DslMarker
annotation class RenderDsl

@RenderDsl
class RenderBuilder(val cameraPos: Vec3d, var depthTest: Boolean = false) {
	val collector = RegionVertexCollector()

	var activeOutlineId: Int? = null
		private set

	fun withOutline(style: OutlineStyle, block: RenderBuilder.() -> Unit) {
		val previousId = activeOutlineId
		activeOutlineId = collector.registerCustomOutline(style)
		try {
			block()
		} finally {
			activeOutlineId = previousId
		}
	}

	fun relative(pos: Vec3d) =
		Vector3f(
			(pos.x - cameraPos.x).toFloat(),
			(pos.y - cameraPos.y).toFloat(),
			(pos.z - cameraPos.z).toFloat()
		)

	fun <V : Any, K : Any> vertex(layer: RenderLayer<V, K>, vertex: V, key: K) =
		collector.add(layer, vertex, key, activeOutlineId)

	fun <V : Any> vertex(layer: RenderLayer<V, Unit>, vertex: V) =
		vertex(layer, vertex, Unit)

	fun <V : Any, K : Any> vertices(layer: RenderLayer<V, K>, vertices: Collection<V>, key: K) =
		collector.addAll(layer, vertices, key, activeOutlineId)

	fun <V : Any> vertices(layer: RenderLayer<V, Unit>, vertices: Collection<V>) =
		vertices(layer, vertices, Unit)

	fun quadVertex(x: Double, y: Double, z: Double, color: Color) {
		val rx = (x - cameraPos.x).toFloat()
		val ry = (y - cameraPos.y).toFloat()
		val rz = (z - cameraPos.z).toFloat()
		vertex(QuadLayer, QuadVertex(rx, ry, rz, color.red, color.green, color.blue, color.alpha))
	}

	fun line(
		x1: Double, y1: Double, z1: Double,
		x2: Double, y2: Double, z2: Double,
		color: Color,
		width: Float = -0.0005f
	) {
		val rx1 = (x1 - cameraPos.x).toFloat()
		val ry1 = (y1 - cameraPos.y).toFloat()
		val rz1 = (z1 - cameraPos.z).toFloat()
		val rx2 = (x2 - cameraPos.x).toFloat()
		val ry2 = (y2 - cameraPos.y).toFloat()
		val rz2 = (z2 - cameraPos.z).toFloat()

		val dx = rx2 - rx1
		val dy = ry2 - ry1
		val dz = rz2 - rz1

		val start = LineVertex(rx1, ry1, rz1, color.red, color.green, color.blue, color.alpha, dx, dy, dz, width)
		val end = LineVertex(rx2, ry2, rz2, color.red, color.green, color.blue, color.alpha, dx, dy, dz, width)
		vertices(LineLayer, listOf(start, start, end, end))
	}

	fun transformPoint(matrix: Matrix4f, x: Float, y: Float, z: Float): Vector3f {
		val result = Vector4f(x, y, z, 1f)
		matrix.transform(result)
		return Vector3f(result.x, result.y, result.z)
	}
}
