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

import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import net.minecraft.util.math.Vec3d
import java.awt.Color

@RenderDsl
fun RenderBuilder.filledQuad(
	corner1: Vec3d,
	corner2: Vec3d,
	corner3: Vec3d,
	corner4: Vec3d,
	color: Color
) {
	quadVertex(corner1.x, corner1.y, corner1.z, color)
	quadVertex(corner2.x, corner2.y, corner2.z, color)
	quadVertex(corner3.x, corner3.y, corner3.z, color)
	quadVertex(corner4.x, corner4.y, corner4.z, color)
}

@RenderDsl
fun RenderBuilder.filledQuadGradient(
	x1: Double, y1: Double, z1: Double, c1: Color,
	x2: Double, y2: Double, z2: Double, c2: Color,
	x3: Double, y3: Double, z3: Double, c3: Color,
	x4: Double, y4: Double, z4: Double, c4: Color
) {
	quadVertex(x1, y1, z1, c1)
	quadVertex(x2, y2, z2, c2)
	quadVertex(x3, y3, z3, c3)
	quadVertex(x4, y4, z4, c4)
}
