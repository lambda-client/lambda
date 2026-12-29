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

package com.lambda.graphics.mc.layer

import com.lambda.graphics.mc.LambdaRenderPipelines
import com.lambda.graphics.mc.LambdaVertexFormats
import com.lambda.graphics.mc.LineDashStyle
import com.lambda.graphics.mc.LineStyle
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.VertexFormatElement
import net.minecraft.client.render.BufferBuilder
import org.joml.Vector3f
import org.lwjgl.system.MemoryUtil
import java.awt.Color

class StyledLineVertex(
	val position: Vector3f,
	val color: Color,
	val direction: Vector3f,
	val lineWidth: Float,
	val dash: LineDashStyle?,
	val style: LineStyle,
	val time: Float,
	val pace: Float,
	val tangent: Vector3f,
	val tube: FloatArray? = null
)

object StyledLineLayer : RenderLayer<StyledLineVertex, Unit>("Styled Lines", 210) {
	override val pipeline: RenderPipeline get() = LambdaRenderPipelines.WORLD_STYLED_LINES

	override fun write(builder: BufferBuilder, vertices: List<StyledLineVertex>) =
		vertices.forEach { writeStyled(builder, it) }
}

object TubeLayer : RenderLayer<StyledLineVertex, Unit>("Tubes", 220) {
	private val STILL = FloatArray(17)

	override val pipeline: RenderPipeline get() = LambdaRenderPipelines.WORLD_TUBES

	override fun write(builder: BufferBuilder, vertices: List<StyledLineVertex>) =
		vertices.forEach { v ->
			writeStyled(builder, v)
			val tube = v.tube ?: STILL
			builder.floats(LambdaVertexFormats.TUBE_PROGRESS_ELEMENT, tube[0], tube[1], tube[2], tube[3])
			builder.floats(LambdaVertexFormats.TUBE_MOTION_ELEMENT, tube[5], tube[6], tube[7], tube[4])
			builder.floats(LambdaVertexFormats.TUBE_MOTION_END_ELEMENT, tube[8], tube[9], tube[10])
			builder.floats(LambdaVertexFormats.TUBE_DRIFT_ELEMENT, tube[11], tube[12], tube[13])
			builder.floats(LambdaVertexFormats.TUBE_DRIFT_END_ELEMENT, tube[14], tube[15], tube[16])
		}
}

private fun writeStyled(builder: BufferBuilder, v: StyledLineVertex) {
	val dash = v.dash
	builder.vertex(v.position.x, v.position.y, v.position.z).color(v.color.red, v.color.green, v.color.blue, v.color.alpha)
	builder.floats(LambdaVertexFormats.NORMAL_FLOAT, v.direction.x, v.direction.y, v.direction.z)
	builder.floats(LambdaVertexFormats.LINE_WIDTH_FLOAT, v.lineWidth)
	builder.floats(
		LambdaVertexFormats.DASH_ELEMENT,
		dash?.dashLength ?: 0f, dash?.gapLength ?: 0f, dash?.offset ?: 0f, if (dash?.animated == true) dash.animationSpeed else 0f
	)
	builder.floats(LambdaVertexFormats.LINE_STYLE_ELEMENT, v.style.glow, v.style.pulsePeriod, v.time, v.pace)
	builder.floats(LambdaVertexFormats.LINE_TANGENT_ELEMENT, v.tangent.x, v.tangent.y, v.tangent.z)
}

private fun BufferBuilder.floats(element: VertexFormatElement, x: Float, y: Float = 0f, z: Float = 0f, w: Float = 0f) {
	val p = beginElement(element)
	if (p == -1L) return
	MemoryUtil.memPutFloat(p, x)
	if (element.count() > 1) MemoryUtil.memPutFloat(p + 4, y)
	if (element.count() > 2) MemoryUtil.memPutFloat(p + 8, z)
	if (element.count() > 3) MemoryUtil.memPutFloat(p + 12, w)
}
