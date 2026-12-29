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

package com.lambda.graphics.mc.builder

import com.lambda.graphics.mc.LineDashStyle
import com.lambda.graphics.mc.LineStyle
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import com.lambda.graphics.mc.TubeTrack
import com.lambda.graphics.mc.layer.LineLayer
import com.lambda.graphics.mc.layer.LineVertex
import com.lambda.graphics.mc.layer.RenderLayer
import com.lambda.graphics.mc.layer.StyledLineLayer
import com.lambda.graphics.mc.layer.StyledLineVertex
import com.lambda.graphics.mc.layer.TubeLayer
import net.minecraft.util.math.Vec3d
import org.joml.Vector3f
import java.awt.Color
import kotlin.math.floor

private const val SHARPEST_JOINT = 0.2

private val PLAIN = LineStyle()

@RenderDsl
fun RenderBuilder.line(start: Vec3d, end: Vec3d, color: Color, width: Float, dash: LineDashStyle?) =
	polyline(listOf(start, end), color, width, dash)

@RenderDsl
fun RenderBuilder.lineGradient(start: Vec3d, startColor: Color, end: Vec3d, endColor: Color, width: Float) {
	val from = relative(start)
	val to = relative(end)
	val along = Vector3f(to).sub(from)
	fun corner(at: Vector3f, color: Color) =
		LineVertex(at.x, at.y, at.z, color.red, color.green, color.blue, color.alpha, along.x, along.y, along.z, width)
	val first = corner(from, startColor)
	val second = corner(to, endColor)
	vertices(LineLayer, listOf(first, first, second, second))
}

@RenderDsl
fun RenderBuilder.polyline(points: List<Vec3d>, color: Color, width: Float, dash: LineDashStyle?) =
	if (dash == null) polyline(points, color, width)
	else segments(StyledLineLayer, points, { color }, width, dash)

@RenderDsl
fun RenderBuilder.tubePolyline(
	points: List<Vec3d>,
	color: (index: Int) -> Color,
	width: Float,
	style: LineStyle = PLAIN,
	widthAt: ((index: Int) -> Float)? = null,
	time: ((index: Int) -> Double)? = null,
	track: TubeTrack? = null
) = segments(TubeLayer, points, color, width, null, style, widthAt, time, track)

private fun RenderBuilder.segments(
	layer: RenderLayer<StyledLineVertex, Unit>,
	points: List<Vec3d>,
	color: (index: Int) -> Color,
	width: Float,
	dash: LineDashStyle? = null,
	style: LineStyle? = null,
	widthAt: ((index: Int) -> Float)? = null,
	time: ((index: Int) -> Double)? = null,
	track: TubeTrack? = null
) {
	if (points.size < 2) return
	val directions = Array(points.size - 1) { points[it + 1].subtract(points[it]).normalize() }
	val closed = points.size > 2 && points.first().squaredDistanceTo(points.last()) < 1.0e-12
	fun joint(index: Int, own: Vec3d): Vector3f {
		if (style == null) return Vector3f()
		val incoming = directions.getOrNull(index - 1) ?: directions.last().takeIf { closed }
		val outgoing = directions.getOrNull(index) ?: directions.first().takeIf { closed }
		if (incoming == null || outgoing == null || incoming.dotProduct(outgoing) < SHARPEST_JOINT) return own.toVector3f()
		val bisector = incoming.add(outgoing)
		return if (bisector.lengthSquared() < 1.0e-12) own.toVector3f() else bisector.normalize().toVector3f()
	}
	var travelled = 0.0
	for (i in 0 until points.size - 1) {
		val length = points[i].distanceTo(points[i + 1])
		if (length < 1.0e-9) continue
		val shifted = dash?.let {
			val cycles = it.offset + travelled / (it.dashLength + it.gapLength)
			it.copy(offset = (cycles - floor(cycles)).toFloat())
		}
		val from = time?.invoke(i) ?: travelled
		val to = time?.invoke(i + 1) ?: (travelled + length)
		val pace = if (to > from) (length / (to - from)).toFloat() else 0f
		val start = relative(points[i])
		val end = relative(points[i + 1])
		val direction = Vector3f(end).sub(start)
		val tube = track?.segment(i, i + 1)
		fun corner(index: Int, at: Vector3f) = StyledLineVertex(
			at, color(index), direction, widthAt?.invoke(index) ?: width, shifted, style ?: PLAIN, from.toFloat(), pace, joint(index, directions[i]), tube
		)
		val first = corner(i, start)
		val second = corner(i + 1, end)
		vertices(layer, listOf(first, first, second, second))
		travelled += length
	}
}
