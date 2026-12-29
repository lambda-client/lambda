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
import com.lambda.graphics.mc.layer.TextLayer
import com.lambda.graphics.mc.layer.TextVertex
import com.lambda.graphics.text.FontHandler
import com.lambda.graphics.text.SDFFontAtlas
import net.minecraft.util.math.Vec3d
import org.joml.Matrix4f
import java.awt.Color
import kotlin.math.cos
import kotlin.math.sin

data class SDFOutline(
	val color: Color = Color.BLACK,
	val width: Float = 0.1f
)

data class SDFGlow(
	val color: Color = Color(0, 200, 255, 180),
	val radius: Float = 0.2f
)

data class SDFShadow(
	val color: Color = Color(0, 0, 0, 180),
	val offset: Float = 0.05f,
	val angle: Float = 135f,
	val softness: Float = 0f
) {
	val offsetX: Float get() = offset * cos(Math.toRadians(angle.toDouble())).toFloat()
	val offsetY: Float get() = offset * sin(Math.toRadians(angle.toDouble())).toFloat()
}

data class SDFStyle(
	var color: Color = Color.WHITE,
	val outline: SDFOutline? = null,
	val glow: SDFGlow? = null,
	val shadow: SDFShadow? = SDFShadow()
)

@RenderDsl
fun RenderBuilder.text(
	text: String,
	pos: Vec3d,
	size: Float = 0.5f,
	font: SDFFontAtlas = FontHandler.activeFont,
	style: SDFStyle = SDFStyle(),
	centered: Boolean = true,
	rotation: Vec3d? = null
) {
	val anchor = relative(pos)

	val textWidth = if (centered) text.sumOf { (font.getGlyph(it.code)?.advance ?: 0f).toDouble() }.toFloat() else 0f
	val startX = -textWidth / 2f

	val rotationMatrix: Matrix4f? = if (rotation != null) {
		Matrix4f()
			.rotateY(Math.toRadians(rotation.y).toFloat())
			.rotateX(Math.toRadians(rotation.x).toFloat())
			.rotateZ(Math.toRadians(rotation.z).toFloat())
	} else null

	if (style.shadow != null) {
		val shadowColor = style.shadow.color
		val offsetX = style.shadow.offsetX
		val offsetY = style.shadow.offsetY
		buildTextQuads(text, startX + offsetX, offsetY,
			shadowColor.red, shadowColor.green, shadowColor.blue, shadowColor.alpha,
			anchor.x, anchor.y, anchor.z, size, rotationMatrix, style, font, 0)
	}

	if (style.glow != null) {
		val glowColor = style.glow.color
		buildTextQuads(text, startX, 0f,
			glowColor.red, glowColor.green, glowColor.blue, glowColor.alpha,
			anchor.x, anchor.y, anchor.z, size, rotationMatrix, style, font, 1)
	}

	if (style.outline != null) {
		val outlineColor = style.outline.color
		buildTextQuads(text, startX, 0f,
			outlineColor.red, outlineColor.green, outlineColor.blue, outlineColor.alpha,
			anchor.x, anchor.y, anchor.z, size, rotationMatrix, style, font, 2)
	}

	val mainColor = style.color
	buildTextQuads(text, startX, 0f,
		mainColor.red, mainColor.green, mainColor.blue, 255,
		anchor.x, anchor.y, anchor.z, size, rotationMatrix, style, font)
}

private fun RenderBuilder.buildTextQuads(
	text: String,
	startX: Float,
	startY: Float,
	r: Int, g: Int, b: Int, a: Int,
	anchorX: Float, anchorY: Float, anchorZ: Float,
	scale: Float,
	rotationMatrix: Matrix4f?,
	style: SDFStyle,
	atlas: SDFFontAtlas,
	layerType: Int = 3
) {
	val outlineWidth = style.outline?.width ?: 0f
	val glowRadius = style.glow?.radius ?: 0f
	val shadowSoftness = style.shadow?.softness ?: 0f
	val threshold = 0.5f

	fun glyphVertex(x: Float, y: Float, u: Float, v: Float, billboard: Boolean) =
		vertex(
			TextLayer,
			TextVertex(
				x, y, layerType, u, v, r, g, b, a,
				anchorX, anchorY, anchorZ, scale, if (billboard) 0f else 1f,
				outlineWidth, glowRadius, shadowSoftness, threshold
			),
			atlas
		)

	var penX = startX
	text.forEach { char ->
		val glyph = atlas.getGlyph(char.code) ?: return@forEach

		val x0 = penX + glyph.bearingX
		val y0 = startY - glyph.bearingY
		val x1 = x0 + glyph.width / atlas.baseSize
		val y1 = y0 + glyph.height / atlas.baseSize

		if (rotationMatrix == null) {
			glyphVertex(x0, y1, glyph.u0, glyph.v1, true)
			glyphVertex(x1, y1, glyph.u1, glyph.v1, true)
			glyphVertex(x1, y0, glyph.u1, glyph.v0, true)
			glyphVertex(x0, y0, glyph.u0, glyph.v0, true)
		} else {
			val p0 = transformPoint(rotationMatrix, x0, -y1, 0f)
			val p1 = transformPoint(rotationMatrix, x1, -y1, 0f)
			val p2 = transformPoint(rotationMatrix, x1, -y0, 0f)
			val p3 = transformPoint(rotationMatrix, x0, -y0, 0f)

			glyphVertex(p0.x, p0.y, glyph.u0, glyph.v1, false)
			glyphVertex(p1.x, p1.y, glyph.u1, glyph.v1, false)
			glyphVertex(p2.x, p2.y, glyph.u1, glyph.v0, false)
			glyphVertex(p3.x, p3.y, glyph.u0, glyph.v0, false)
		}

		penX += glyph.advance
	}
}
