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

import com.lambda.graphics.mc.CurveUtils
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import net.minecraft.util.math.Vec3d
import java.awt.Color
import kotlin.math.cos
import kotlin.math.sin

@RenderDsl
fun RenderBuilder.line(
	start: Vec3d,
	end: Vec3d,
	color: Color,
	width: Float = -0.0005f
) = line(start.x, start.y, start.z, end.x, end.y, end.z, color, width)

@RenderDsl
fun RenderBuilder.polyline(
	points: List<Vec3d>,
	color: Color,
	width: Float = -0.0005f
) {
	points.zipWithNext { start, end -> line(start, end, color, width) }
}

@RenderDsl
fun RenderBuilder.quadraticBezierLine(
	p0: Vec3d,
	p1: Vec3d,
	p2: Vec3d,
	color: Color,
	segments: Int = 16,
	width: Float = -0.0005f
) {
	val points = CurveUtils.quadraticBezierPoints(p0, p1, p2, segments)
	polyline(points, color, width)
}

@RenderDsl
fun RenderBuilder.cubicBezierLine(
	p0: Vec3d,
	p1: Vec3d,
	p2: Vec3d,
	p3: Vec3d,
	color: Color,
	segments: Int = 32,
	width: Float = -0.0005f
) {
	val points = CurveUtils.cubicBezierPoints(p0, p1, p2, p3, segments)
	polyline(points, color, width)
}

@RenderDsl
fun RenderBuilder.catmullRomSplineLine(
	controlPoints: List<Vec3d>,
	color: Color,
	segmentsPerSection: Int = 16,
	width: Float = -0.0005f
) {
	val points = CurveUtils.catmullRomSplinePoints(controlPoints, segmentsPerSection)
	polyline(points, color, width)
}

@RenderDsl
fun RenderBuilder.smoothLine(
	waypoints: List<Vec3d>,
	color: Color,
	segmentsPerSection: Int = 16,
	width: Float = -0.0005f
) {
	val points = CurveUtils.smoothPath(waypoints, segmentsPerSection)
	polyline(points, color, width)
}

@RenderDsl
fun RenderBuilder.circleLine(
	center: Vec3d,
	radius: Double,
	color: Color,
	width: Float = -0.0005f,
	normal: Vec3d = Vec3d(0.0, 1.0, 0.0),
	segments: Int = 32
) {
	val up =
		if (kotlin.math.abs(normal.y) < 0.99) Vec3d(0.0, 1.0, 0.0)
		else Vec3d(1.0, 0.0, 0.0)
	val u = normal.crossProduct(up).normalize()
	val v = u.crossProduct(normal).normalize()

	val points =
		(0..segments).map { i ->
			val angle = 2.0 * Math.PI * i / segments
			val x = cos(angle) * radius
			val y = sin(angle) * radius
			center.add(u.multiply(x)).add(v.multiply(y))
		}

	polyline(points, color, width)
}
