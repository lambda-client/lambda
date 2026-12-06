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

import com.lambda.Lambda.mc
import com.lambda.config.blocks.LineConfig
import com.lambda.context.SafeContext
import com.lambda.graphics.outline.OutlineHandler
import com.lambda.graphics.outline.OutlineStyle
import com.lambda.graphics.text.FontHandler
import com.lambda.graphics.text.SDFFontAtlas
import com.lambda.graphics.texture.LambdaImageAtlas
import com.lambda.graphics.util.DirectionMask
import com.lambda.graphics.util.DirectionMask.hasDirection
import com.lambda.util.BlockUtils.blockState
import net.minecraft.block.BlockState
import net.minecraft.client.render.model.BlockModelPart
import net.minecraft.entity.Entity
import net.minecraft.util.Identifier
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import net.minecraft.util.math.random.Random
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import org.joml.Vector4f
import java.awt.Color
import kotlin.math.cos
import kotlin.math.sin

@DslMarker
annotation class RenderDsl

@Suppress("unused")
@RenderDsl
class RenderBuilder(private val cameraPos: Vec3d, var depthTest: Boolean = false) {
	val collector = RegionVertexCollector()

	var fontAtlas: SDFFontAtlas? = null
		private set

	private var activeOutlineId: Int? = null

	fun box(
		box: Box,
		lineConfig: LineConfig? = null,
		builder: (BoxBuilder.() -> Unit)? = null
	) {
		val boxBuilder = BoxBuilder(lineConfig).apply { builder?.invoke(this) }
		if (boxBuilder.fillSides != DirectionMask.NONE) boxBuilder.boxFaces(box)
		if (boxBuilder.outlineSides != DirectionMask.NONE) boxBuilder.boxOutline(box)
	}

	context(safeContext: SafeContext)
	fun boxes(
		pos: BlockPos,
		state: BlockState,
		lineConfig: LineConfig? = null,
		builder: (BoxBuilder.() -> Unit)? = null
	) = with(safeContext) {
		val boxes = state.getOutlineShape(world, pos).boundingBoxes.map { it.offset(pos) }
		val boxBuilder = BoxBuilder(lineConfig).apply { builder?.invoke(this) }
		boxes.forEach { box ->
			if (boxBuilder.fillSides != DirectionMask.NONE) boxBuilder.boxFaces(box)
			if (boxBuilder.outlineSides != DirectionMask.NONE) boxBuilder.boxOutline(box)
		}
	}

	fun box(
		pos: BlockPos,
		lineConfig: LineConfig? = null,
		builder: (BoxBuilder.() -> Unit)? = null
	) = box(Box(pos), lineConfig, builder)

	context(safeContext: SafeContext)
	fun boxes(
		pos: BlockPos,
		lineConfig: LineConfig? = null,
		builder: (BoxBuilder.() -> Unit)? = null
	) = boxes(pos, safeContext.blockState(pos), lineConfig, builder)

	fun filledQuad(
		corner1: Vec3d,
		corner2: Vec3d,
		corner3: Vec3d,
		corner4: Vec3d,
		color: Color
	) {
		faceVertex(corner1.x, corner1.y, corner1.z, color)
		faceVertex(corner2.x, corner2.y, corner2.z, color)
		faceVertex(corner3.x, corner3.y, corner3.z, color)
		faceVertex(corner4.x, corner4.y, corner4.z, color)
	}

	fun filledQuadGradient(
		x1: Double, y1: Double, z1: Double, c1: Color,
		x2: Double, y2: Double, z2: Double, c2: Color,
		x3: Double, y3: Double, z3: Double, c3: Color,
		x4: Double, y4: Double, z4: Double, c4: Color
	) {
		faceVertex(x1, y1, z1, c1)
		faceVertex(x2, y2, z2, c2)
		faceVertex(x3, y3, z3, c3)
		faceVertex(x4, y4, z4, c4)
	}

	fun line(
		start: Vec3d,
		end: Vec3d,
		color: Color,
		width: Float = -0.0005f
	) = line(start.x, start.y, start.z, end.x, end.y, end.z, color, width)

	fun polyline(
		points: List<Vec3d>,
		color: Color,
		width: Float = -0.0005f
	) {
		points.zipWithNext { start, end -> line(start, end, color, width) }
	}

	fun quadraticBezierLine(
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

	fun cubicBezierLine(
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

	fun catmullRomSplineLine(
		controlPoints: List<Vec3d>,
		color: Color,
		segmentsPerSection: Int = 16,
		width: Float = -0.0005f
	) {
		val points = CurveUtils.catmullRomSplinePoints(controlPoints, segmentsPerSection)
		polyline(points, color, width)
	}

	fun smoothLine(
		waypoints: List<Vec3d>,
		color: Color,
		segmentsPerSection: Int = 16,
		width: Float = -0.0005f
	) {
		val points = CurveUtils.smoothPath(waypoints, segmentsPerSection)
		polyline(points, color, width)
	}

	fun circleLine(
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

	@JvmName("outline1")
	fun outline(
		entity: Entity,
		style: OutlineStyle
	) = OutlineHandler.setEntityOutline(entity.id, style, depthTest = depthTest)

	@JvmName("outlines1")
	fun outlines(
		entities: Iterable<Entity>,
		style: OutlineStyle
	) = entities.forEach {
		OutlineHandler.setEntityOutline(it.id, style, depthTest = depthTest)
	}

	@JvmName("outline2")
	fun outline(
		pos: BlockPos,
		style: OutlineStyle
	) = OutlineHandler.setBlockOutline(pos, style, depthTest = depthTest)

	@JvmName("outlines2")
	fun outlines(
		positions: Iterable<BlockPos>,
		style: OutlineStyle
	) = positions.forEach {
		OutlineHandler.setBlockOutline(it, style, depthTest = depthTest)
	}

	fun withOutline(style: OutlineStyle, block: RenderBuilder.() -> Unit) {
		val previousId = activeOutlineId
		activeOutlineId = collector.registerCustomOutline(style, depthTest = depthTest)
		try {
			block()
		} finally {
			activeOutlineId = previousId
		}
	}

	fun text(
		text: String,
		pos: Vec3d,
		size: Float = 0.5f,
		font: SDFFontAtlas = FontHandler.activeFont,
		style: SDFStyle = SDFStyle(),
		centered: Boolean = true,
		rotation: Vec3d? = null
	) {
		val anchorX = (pos.x - cameraPos.x).toFloat()
		val anchorY = (pos.y - cameraPos.y).toFloat()
		val anchorZ = (pos.z - cameraPos.z).toFloat()

		val textWidth = if (centered) FontHandler.getStringWidthNormalized(text, 1f) else 0f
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
				anchorX, anchorY, anchorZ, size, rotationMatrix, style, font, activeOutlineId, 0)
		}

		if (style.glow != null) {
			val glowColor = style.glow.color
			buildTextQuads(text, startX, 0f,
				glowColor.red, glowColor.green, glowColor.blue, glowColor.alpha,
				anchorX, anchorY, anchorZ, size, rotationMatrix, style, font, activeOutlineId, 1)
		}

		if (style.outline != null) {
			val outlineColor = style.outline.color
			buildTextQuads(text, startX, 0f,
				outlineColor.red, outlineColor.green, outlineColor.blue, outlineColor.alpha,
				anchorX, anchorY, anchorZ, size, rotationMatrix, style, font, activeOutlineId, 2)
		}

		val mainColor = style.color
		buildTextQuads(text, startX, 0f,
			mainColor.red, mainColor.green, mainColor.blue, 255,
			anchorX, anchorY, anchorZ, size, rotationMatrix, style, font, activeOutlineId)
	}

	fun model(
		state: BlockState,
		pos: Vec3d,
		scale: Vec3d = Vec3d(1.0, 1.0, 1.0),
		rotation: Quaternionf? = null,
		color: Color = Color.WHITE,
		centered: Boolean = false,
		tinted: Boolean = true
	) = mc.bakedModelManager.blockModels.getModel(state)
		.getParts(Random.create(state.getRenderingSeed(BlockPos.ofFloored(pos))))
		.forEach { model(it, pos, scale, rotation, color, centered, state.takeIf { tinted }) }

	fun model(
		model: BlockModelPart,
		pos: Vec3d,
		scale: Vec3d = Vec3d(1.0, 1.0, 1.0),
		rotation: Quaternionf? = null,
		color: Color = Color.WHITE,
		centered: Boolean = false,
		state: BlockState? = null
	) {
		val sprite = model.particleSprite() ?: return
		val textureView = mc.textureManager.getTexture(sprite.atlasId)?.glTextureView ?: return

		val vertices = ArrayList<RegionVertexCollector.ModelVertex>()

		val scaleVec = Vector3f(scale.x.toFloat(), scale.y.toFloat(), scale.z.toFloat())
		val posVec = Vector3f(
			(pos.x - cameraPos.x).toFloat(),
			(pos.y - cameraPos.y).toFloat(),
			(pos.z - cameraPos.z).toFloat()
		)

		val vertexPos = Vector3f()
		val normalVec = Vector3f()

		val quads = Direction.entries.flatMap { model.getQuads(it) } + model.getQuads(null)

		quads.forEach { quad ->
			val tint =
				if (state != null && quad.tintIndex != -1) mc.blockColors.getColor(state, mc.world, BlockPos.ofFloored(pos), quad.tintIndex)
				else -1
			val red = color.red * (tint shr 16 and 0xFF) / 255
			val green = color.green * (tint shr 8 and 0xFF) / 255
			val blue = color.blue * (tint and 0xFF) / 255

			val face = quad.face
			if (face != null) normalVec.set(face.offsetX.toFloat(), face.offsetY.toFloat(), face.offsetZ.toFloat())
			else {
				val v0 = quad.getPosition(0)
				val v1 = quad.getPosition(1)
				val v2 = quad.getPosition(2)
				Vector3f(v1.x() - v0.x(), v1.y() - v0.y(), v1.z() - v0.z())
					.cross(v2.x() - v0.x(), v2.y() - v0.y(), v2.z() - v0.z(), normalVec)
				if (normalVec.lengthSquared() > 0f) normalVec.normalize()
			}
			rotation?.transform(normalVec)

			repeat(4) { i ->
				val source = quad.getPosition(i)
				vertexPos.set(source.x(), source.y(), source.z())
				if (centered) vertexPos.sub(0.5f, 0.5f, 0.5f)
				vertexPos.mul(scaleVec)
				rotation?.transform(vertexPos)
				vertexPos.add(posVec)

				val packedUV = quad.getTexcoords(i)
				val u = Float.fromBits((packedUV ushr 32).toInt())
				val v = Float.fromBits((packedUV and 0xFFFFFFFFL).toInt())

				vertices.add(RegionVertexCollector.ModelVertex(
					vertexPos.x, vertexPos.y, vertexPos.z,
					u, v,
					red, green, blue, color.alpha,
					normalVec.x, normalVec.y, normalVec.z
				))
			}
		}

		if (vertices.isNotEmpty()) collector.addModelVertices(textureView, vertices, true, activeOutlineId)
	}

	fun image(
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

		val anchorX = (pos.x - cameraPos.x).toFloat()
		val anchorY = (pos.y - cameraPos.y).toFloat()
		val anchorZ = (pos.z - cameraPos.z).toFloat()

		val halfWidth = size * ratio / 2f
		val halfHeight = size / 2f

		val billboardFlag = if (rotation == null) 0f else 1f

		val x0 = -halfWidth / size
		val x1 = halfWidth / size
		val y0 = -halfHeight / size
		val y1 = halfHeight / size

		val vertices = if (rotation == null) {
			listOf(
				RegionVertexCollector.ImageVertex(
					x0, y0, u0, v1, tint.red, tint.green, tint.blue, tint.alpha,
					anchorX, anchorY, anchorZ, size, billboardFlag
				),
				RegionVertexCollector.ImageVertex(
					x1, y0, u1, v1, tint.red, tint.green, tint.blue, tint.alpha,
					anchorX, anchorY, anchorZ, size, billboardFlag
				),
				RegionVertexCollector.ImageVertex(
					x1, y1, u1, v0, tint.red, tint.green, tint.blue, tint.alpha,
					anchorX, anchorY, anchorZ, size, billboardFlag
				),
				RegionVertexCollector.ImageVertex(
					x0, y1, u0, v0, tint.red, tint.green, tint.blue, tint.alpha,
					anchorX, anchorY, anchorZ, size, billboardFlag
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
				RegionVertexCollector.ImageVertex(
					p0.x, p0.y, u0, v1, tint.red, tint.green, tint.blue, tint.alpha,
					anchorX, anchorY, anchorZ, size, billboardFlag
				),
				RegionVertexCollector.ImageVertex(
					p1.x, p1.y, u1, v1, tint.red, tint.green, tint.blue, tint.alpha,
					anchorX, anchorY, anchorZ, size, billboardFlag
				),
				RegionVertexCollector.ImageVertex(
					p2.x, p2.y, u1, v0, tint.red, tint.green, tint.blue, tint.alpha,
					anchorX, anchorY, anchorZ, size, billboardFlag
				),
				RegionVertexCollector.ImageVertex(
					p3.x, p3.y, u0, v0, tint.red, tint.green, tint.blue, tint.alpha,
					anchorX, anchorY, anchorZ, size, billboardFlag
				)
			)
		}
		collector.addImageVertices(image.textureView, vertices, pixelPerfect, activeOutlineId)
	}

	fun image(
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

	private fun buildTextQuads(
		text: String,
		startX: Float,
		startY: Float,
		r: Int, g: Int, b: Int, a: Int,
		anchorX: Float, anchorY: Float, anchorZ: Float,
		scale: Float,
		rotationMatrix: Matrix4f?,
		style: SDFStyle,
		atlas: SDFFontAtlas = FontHandler.activeFont,
		outlineId: Int? = null,
		layerType: Int = 3
	) {
		val outlineWidth = style.outline?.width ?: 0f
		val glowRadius = style.glow?.radius ?: 0f
		val shadowSoftness = style.shadow?.softness ?: 0f
		val threshold = 0.5f

		var penX = startX
		text.forEach { char ->
			val glyph = atlas.getGlyph(char.code) ?: return@forEach

			val x0 = penX + glyph.bearingX
			val y0 = startY - glyph.bearingY
			val x1 = x0 + glyph.width / atlas.baseSize
			val y1 = y0 + glyph.height / atlas.baseSize

			if (rotationMatrix == null) {
				collector.addTextVertex(x0, y1, glyph.u0, glyph.v1, r, g, b, a, anchorX, anchorY, anchorZ, scale, true, outlineWidth, glowRadius, shadowSoftness, threshold, outlineId, layerType)
				collector.addTextVertex(x1, y1, glyph.u1, glyph.v1, r, g, b, a, anchorX, anchorY, anchorZ, scale, true, outlineWidth, glowRadius, shadowSoftness, threshold, outlineId, layerType)
				collector.addTextVertex(x1, y0, glyph.u1, glyph.v0, r, g, b, a, anchorX, anchorY, anchorZ, scale, true, outlineWidth, glowRadius, shadowSoftness, threshold, outlineId, layerType)
				collector.addTextVertex(x0, y0, glyph.u0, glyph.v0, r, g, b, a, anchorX, anchorY, anchorZ, scale, true, outlineWidth, glowRadius, shadowSoftness, threshold, outlineId, layerType)
			} else {
				val p0 = transformPoint(rotationMatrix, x0, -y1, 0f)
				val p1 = transformPoint(rotationMatrix, x1, -y1, 0f)
				val p2 = transformPoint(rotationMatrix, x1, -y0, 0f)
				val p3 = transformPoint(rotationMatrix, x0, -y0, 0f)

				collector.addTextVertex(p0.x, p0.y, glyph.u0, glyph.v1, r, g, b, a, anchorX, anchorY, anchorZ, scale, false, outlineWidth, glowRadius, shadowSoftness, threshold, outlineId, layerType)
				collector.addTextVertex(p1.x, p1.y, glyph.u1, glyph.v1, r, g, b, a, anchorX, anchorY, anchorZ, scale, false, outlineWidth, glowRadius, shadowSoftness, threshold, outlineId, layerType)
				collector.addTextVertex(p2.x, p2.y, glyph.u1, glyph.v0, r, g, b, a, anchorX, anchorY, anchorZ, scale, false, outlineWidth, glowRadius, shadowSoftness, threshold, outlineId, layerType)
				collector.addTextVertex(p3.x, p3.y, glyph.u0, glyph.v0, r, g, b, a, anchorX, anchorY, anchorZ, scale, false, outlineWidth, glowRadius, shadowSoftness, threshold, outlineId, layerType)
			}

			penX += glyph.advance
		}
	}

	private fun BoxBuilder.boxFaces(box: Box) {
		if (fillSides.hasDirection(DirectionMask.EAST)) {
			filledQuadGradient(
				box.maxX, box.minY, box.minZ, fillBottomNorthEast,
				box.maxX, box.maxY, box.minZ, fillTopNorthEast,
				box.maxX, box.maxY, box.maxZ, fillTopSouthEast,
				box.maxX, box.minY, box.maxZ, fillBottomSouthEast
			)
		}
		if (fillSides.hasDirection(DirectionMask.WEST)) {
			filledQuadGradient(
				box.minX, box.minY, box.minZ, fillBottomNorthWest,
				box.minX, box.minY, box.maxZ, fillBottomSouthWest,
				box.minX, box.maxY, box.maxZ, fillTopSouthWest,
				box.minX, box.maxY, box.minZ, fillTopNorthWest
			)
		}
		if (fillSides.hasDirection(DirectionMask.UP)) {
			filledQuadGradient(
				box.minX, box.maxY, box.minZ, fillTopNorthWest,
				box.minX, box.maxY, box.maxZ, fillTopSouthWest,
				box.maxX, box.maxY, box.maxZ, fillTopSouthEast,
				box.maxX, box.maxY, box.minZ, fillTopNorthEast
			)
		}
		if (fillSides.hasDirection(DirectionMask.DOWN)) {
			filledQuadGradient(
				box.minX, box.minY, box.minZ, fillBottomNorthWest,
				box.maxX, box.minY, box.minZ, fillBottomNorthEast,
				box.maxX, box.minY, box.maxZ, fillBottomSouthEast,
				box.minX, box.minY, box.maxZ, fillBottomSouthWest
			)
		}
		if (fillSides.hasDirection(DirectionMask.SOUTH)) {
			filledQuadGradient(
				box.minX, box.minY, box.maxZ, fillBottomSouthWest,
				box.maxX, box.minY, box.maxZ, fillBottomSouthEast,
				box.maxX, box.maxY, box.maxZ, fillTopSouthEast,
				box.minX, box.maxY, box.maxZ, fillTopSouthWest
			)
		}
		if (fillSides.hasDirection(DirectionMask.NORTH)) {
			filledQuadGradient(
				box.minX, box.minY, box.minZ, fillBottomNorthWest,
				box.minX, box.maxY, box.minZ, fillTopNorthWest,
				box.maxX, box.maxY, box.minZ, fillTopNorthEast,
				box.maxX, box.minY, box.minZ, fillBottomNorthEast
			)
		}
	}

	private fun BoxBuilder.boxOutline(box: Box) {
		val hasEast = outlineSides.hasDirection(DirectionMask.EAST)
		val hasWest = outlineSides.hasDirection(DirectionMask.WEST)
		val hasUp = outlineSides.hasDirection(DirectionMask.UP)
		val hasDown = outlineSides.hasDirection(DirectionMask.DOWN)
		val hasSouth = outlineSides.hasDirection(DirectionMask.SOUTH)
		val hasNorth = outlineSides.hasDirection(DirectionMask.NORTH)

		if (outlineMode.check(hasUp, hasNorth)) {
			line(
				box.minX, box.maxY, box.minZ,
				box.maxX, box.maxY, box.minZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasUp, hasSouth)) {
			line(
				box.minX, box.maxY, box.maxZ,
				box.maxX, box.maxY, box.maxZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasUp, hasWest)) {
			line(
				box.minX, box.maxY, box.minZ,
				box.minX, box.maxY, box.maxZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasUp, hasEast)) {
			line(
				box.maxX, box.maxY, box.maxZ,
				box.maxX, box.maxY, box.minZ,
				lineColor, lineWidth
			)
		}

		if (outlineMode.check(hasDown, hasNorth)) {
			line(
				box.minX, box.minY, box.minZ,
				box.maxX, box.minY, box.minZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasDown, hasSouth)) {
			line(
				box.minX, box.minY, box.maxZ,
				box.maxX, box.minY, box.maxZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasDown, hasWest)) {
			line(
				box.minX, box.minY, box.minZ,
				box.minX, box.minY, box.maxZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasDown, hasEast)) {
			line(
				box.maxX, box.minY, box.minZ,
				box.maxX, box.minY, box.maxZ,
				lineColor, lineWidth
			)
		}

		if (outlineMode.check(hasWest, hasNorth)) {
			line(
				box.minX, box.maxY, box.minZ,
				box.minX, box.minY, box.minZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasNorth, hasEast)) {
			line(
				box.maxX, box.maxY, box.minZ,
				box.maxX, box.minY, box.minZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasEast, hasSouth)) {
			line(
				box.maxX, box.maxY, box.maxZ,
				box.maxX, box.minY, box.maxZ,
				lineColor, lineWidth
			)
		}
		if (outlineMode.check(hasSouth, hasWest)) {
			line(
				box.minX, box.maxY, box.maxZ,
				box.minX, box.minY, box.maxZ,
				lineColor, lineWidth
			)
		}
	}

	private fun line(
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

		collector.addEdgeVertex(rx1, ry1, rz1, color, dx, dy, dz, width, activeOutlineId)
		collector.addEdgeVertex(rx1, ry1, rz1, color, dx, dy, dz, width, activeOutlineId)
		collector.addEdgeVertex(rx2, ry2, rz2, color, dx, dy, dz, width, activeOutlineId)
		collector.addEdgeVertex(rx2, ry2, rz2, color, dx, dy, dz, width, activeOutlineId)
	}

	@Suppress("SameParameterValue")
	private fun transformPoint(matrix: Matrix4f, x: Float, y: Float, z: Float): Vector3f {
		val result = Vector4f(x, y, z, 1f)
		matrix.transform(result)
		return Vector3f(result.x, result.y, result.z)
	}

	private fun faceVertex(x: Double, y: Double, z: Double, color: Color) {
		val rx = (x - cameraPos.x).toFloat()
		val ry = (y - cameraPos.y).toFloat()
		val rz = (z - cameraPos.z).toFloat()
		collector.addFaceVertex(rx, ry, rz, color, activeOutlineId)
	}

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
}