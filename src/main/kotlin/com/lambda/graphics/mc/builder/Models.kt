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

import com.lambda.Lambda.mc
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.RenderDsl
import com.lambda.graphics.mc.layer.ModelLayer
import com.lambda.graphics.mc.layer.ModelVertex
import com.lambda.graphics.mc.layer.TextureKey
import net.minecraft.block.BlockState
import net.minecraft.client.render.model.BlockModelPart
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import net.minecraft.util.math.random.Random
import org.joml.Quaternionf
import org.joml.Vector3f
import java.awt.Color

@RenderDsl
fun RenderBuilder.model(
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

@RenderDsl
fun RenderBuilder.model(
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

	val vertices = ArrayList<ModelVertex>()

	val scaleVec = Vector3f(scale.x.toFloat(), scale.y.toFloat(), scale.z.toFloat())
	val posVec = relative(pos)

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

			vertices.add(ModelVertex(
				vertexPos.x, vertexPos.y, vertexPos.z,
				u, v,
				red, green, blue, color.alpha,
				normalVec.x, normalVec.y, normalVec.z
			))
		}
	}

	if (vertices.isNotEmpty()) vertices(ModelLayer, vertices, TextureKey(textureView, true))
}
