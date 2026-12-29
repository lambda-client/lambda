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
import com.lambda.graphics.mc.layer.ImageLayer
import com.lambda.graphics.mc.layer.ImageVertex
import com.lambda.graphics.mc.layer.TextureKey
import com.lambda.graphics.texture.LambdaImageAtlas
import net.minecraft.util.Identifier
import net.minecraft.util.math.Vec3d
import org.joml.Matrix4f
import java.awt.Color

@RenderDsl
fun RenderBuilder.image(
	image: LambdaImageAtlas.ImageEntry,
	pos: Vec3d,
	size: Float = 0.5f,
	tint: Color = Color.WHITE,
	aspectRatio: Float? = null,
	rotation: Vec3d? = null,
	pixelPerfect: Boolean = false
) {
	val ratio = aspectRatio ?: image.aspectRatio
	val u0 = image.u0
	val v0 = image.v0
	val u1 = image.u1
	val v1 = image.v1

	val anchor = relative(pos)

	val halfWidth = size * ratio / 2f
	val halfHeight = size / 2f

	val billboardFlag = if (rotation == null) 0f else 1f

	val x0 = -halfWidth / size
	val x1 = halfWidth / size
	val y0 = -halfHeight / size
	val y1 = halfHeight / size

	val vertices = if (rotation == null) {
		listOf(
			ImageVertex(
				x0, y0, u0, v1, tint.red, tint.green, tint.blue, tint.alpha,
				anchor.x, anchor.y, anchor.z, size, billboardFlag
			),
			ImageVertex(
				x1, y0, u1, v1, tint.red, tint.green, tint.blue, tint.alpha,
				anchor.x, anchor.y, anchor.z, size, billboardFlag
			),
			ImageVertex(
				x1, y1, u1, v0, tint.red, tint.green, tint.blue, tint.alpha,
				anchor.x, anchor.y, anchor.z, size, billboardFlag
			),
			ImageVertex(
				x0, y1, u0, v0, tint.red, tint.green, tint.blue, tint.alpha,
				anchor.x, anchor.y, anchor.z, size, billboardFlag
			)
		)
	} else {
		val rotationMatrix = Matrix4f()
			.rotateY(Math.toRadians(rotation.y).toFloat())
			.rotateX(Math.toRadians(rotation.x).toFloat())
			.rotateZ(Math.toRadians(rotation.z).toFloat())

		val p0 = transformPoint(rotationMatrix, x0, y0, 0f)
		val p1 = transformPoint(rotationMatrix, x1, y0, 0f)
		val p2 = transformPoint(rotationMatrix, x1, y1, 0f)
		val p3 = transformPoint(rotationMatrix, x0, y1, 0f)

		listOf(
			ImageVertex(
				p0.x, p0.y, u0, v1, tint.red, tint.green, tint.blue, tint.alpha,
				anchor.x, anchor.y, anchor.z, size, billboardFlag
			),
			ImageVertex(
				p1.x, p1.y, u1, v1, tint.red, tint.green, tint.blue, tint.alpha,
				anchor.x, anchor.y, anchor.z, size, billboardFlag
			),
			ImageVertex(
				p2.x, p2.y, u1, v0, tint.red, tint.green, tint.blue, tint.alpha,
				anchor.x, anchor.y, anchor.z, size, billboardFlag
			),
			ImageVertex(
				p3.x, p3.y, u0, v0, tint.red, tint.green, tint.blue, tint.alpha,
				anchor.x, anchor.y, anchor.z, size, billboardFlag
			)
		)
	}
	vertices(ImageLayer, vertices, TextureKey(image.textureView, pixelPerfect))
}

@RenderDsl
fun RenderBuilder.image(
	texture: Identifier,
	pos: Vec3d,
	size: Float = 0.5f,
	tint: Color = Color.WHITE,
	aspectRatio: Float? = null,
	rotation: Vec3d? = null,
	pixelPerfect: Boolean = true
) {
	val imageEntry = LambdaImageAtlas.loadMCTexture(texture) ?: return
	val ratio = aspectRatio ?: imageEntry.aspectRatio
	image(imageEntry, pos, size, tint, ratio, rotation, pixelPerfect)
}
