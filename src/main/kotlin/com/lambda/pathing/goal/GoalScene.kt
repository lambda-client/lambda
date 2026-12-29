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

package com.lambda.pathing.goal

import com.lambda.Lambda.mc
import com.lambda.config.blocks.PathingRenderConfig
import com.lambda.graphics.mc.LineDashStyle
import com.lambda.graphics.mc.LineStyle
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.builder.SDFStyle
import com.lambda.graphics.mc.builder.filledQuad
import com.lambda.graphics.mc.builder.filledQuadGradient
import com.lambda.graphics.mc.builder.line
import com.lambda.graphics.mc.builder.text
import com.lambda.pathing.core.Stance
import com.lambda.pathing.world.block.BlockPhysicsCapture
import com.lambda.util.math.setAlpha
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import java.awt.Color
import kotlin.math.cos
import kotlin.math.sin

class GoalScene internal constructor(
	val builder: RenderBuilder,
	val anchor: Vec3d,
	val player: Vec3d?,
	val config: PathingRenderConfig,
	val grow: Double,
	val flash: Double,
	val seconds: Double,
	private val ripplePhases: List<Double>,
	private val eta: String?,
	private val tube: (points: List<Vec3d>, colors: (Int) -> Color, width: Float, style: LineStyle, widthAt: ((Int) -> Float)?, time: ((Int) -> Double)?) -> Unit,
	private val bloom: (points: List<Vec3d>, colors: List<Color>, width: Float) -> Unit,
) {
	val base: Color get() = config.goalColor

	val color: Color = base.mix(Color.WHITE, FLASH_WHITEN * flash).scaleAlpha(grow)

	val ringWidth: Float = (config.tapeWidth * RING_WIDTHS * (1.0 + FLASH_WIDEN * flash)).toFloat()

	private val glow: Float get() = if (config.glow) GLOW_WIDTHS else 0f

	fun near(at: Vec3d): Double = grow * (player?.let { smoothstep(NEAR_BLOCKS, FAR_BLOCKS, Vec3d(it.x, at.y, it.z).distanceTo(at)) } ?: 1.0)

	fun grown(radius: Double): Double = radius * (GROW_FROM + (1.0 - GROW_FROM) * grow)

	fun line(points: List<Vec3d>, color: (Int) -> Color, width: Float = ringWidth, glowing: Boolean = true) {
		if (points.size >= 2) tube(points, color, width, LineStyle(glow = if (glowing) glow else 0f), null, null)
	}

	fun ring(center: Vec3d, radius: Double, color: Color = this.color, width: Float = ringWidth, glowing: Boolean = true, axis: Direction.Axis = Direction.Axis.Y) {
		val points = (0..SEGMENTS).map { i ->
			val angle = 2.0 * Math.PI * i / SEGMENTS
			val a = cos(angle) * radius
			val b = sin(angle) * radius
			when (axis) {
				Direction.Axis.Y -> Vec3d(center.x + a, center.y, center.z + b)
				Direction.Axis.X -> Vec3d(center.x, center.y + a, center.z + b)
				Direction.Axis.Z -> Vec3d(center.x + a, center.y + b, center.z)
			}
		}
		line(points, { color }, width, glowing)
	}

	fun disc(center: Vec3d, radius: Double, strength: Double = 1.0) {
		val inner = base.scaleAlpha(DISC_ALPHA * grow * strength)
		val rim = base.scaleAlpha(DISC_RIM_ALPHA * grow * strength)
		for (i in 0 until SEGMENTS) {
			val a = 2.0 * Math.PI * i / SEGMENTS
			val b = 2.0 * Math.PI * (i + 1) / SEGMENTS
			builder.filledQuadGradient(
				center.x, center.y, center.z, inner,
				center.x + cos(a) * radius, center.y, center.z + sin(a) * radius, rim,
				center.x + cos(b) * radius, center.y, center.z + sin(b) * radius, rim,
				center.x, center.y, center.z, inner,
			)
		}
	}

	fun ripples(center: Vec3d, radius: Double, reach: Double = RIPPLE_REACH) {
		for (phase in ripplePhases) {
			val eased = 1.0 - (1.0 - phase) * (1.0 - phase)
			val fade = (1.0 - phase) * (1.0 - phase) * smoothstep(0.0, 0.15, phase)
			ring(center, radius + reach * eased, base.scaleAlpha(RIPPLE_ALPHA * fade * grow), ringWidth * RIPPLE_WIDTHS, glowing = false)
		}
	}

	fun marker(center: Vec3d, radius: Double = RADIUS) {
		val shown = grown(radius)
		disc(center, shown)
		ring(center, shown)
		ripples(center, shown)
	}

	fun beacon(from: Vec3d, height: Double = BEACON_HEIGHT) {
		val near = near(from)
		if (near <= 0.0) return
		val top = height * grow
		val heights = (0..BEACON_POINTS).map { top * it / BEACON_POINTS }
		val points = heights.map { from.add(0.0, it, 0.0) }
		fun colorAt(index: Int): Color {
			val up = index.toDouble() / BEACON_POINTS
			return base.scaleAlpha(near * (1.0 - up) * (1.0 - up))
		}
		val width = (config.tapeWidth * BEACON_WIDTHS).toFloat()
		val style = LineStyle(glow = glow, pulsePeriod = if (config.pulses) BEACON_PULSE_SECONDS else 0f)
		tube(points, ::colorAt, width, style, { (width * (1.0 - BEACON_TAPER * it / BEACON_POINTS)).toFloat() }) { heights[it] / BEACON_PULSE_BLOCKS_PER_SECOND }
		if (config.glow && config.bloom) bloom(points, points.indices.map { colorAt(it).scaleAlpha(BLOOM_STRENGTH) }, width)
	}

	fun tether(from: Vec3d, to: Vec3d) {
		builder.line(from, to, base.scaleAlpha(TETHER_ALPHA * grow), -TETHER_PIXELS * PIXEL, TETHER_DASHES)
	}

	fun outline(box: Box, color: Color = this.color, width: Float = ringWidth) {
		val x = listOf(box.minX, box.maxX)
		val y = listOf(box.minY, box.maxY)
		val z = listOf(box.minZ, box.maxZ)
		for (a in x) for (b in y) line(listOf(Vec3d(a, b, box.minZ), Vec3d(a, b, box.maxZ)), { color }, width)
		for (a in x) for (c in z) line(listOf(Vec3d(a, box.minY, c), Vec3d(a, box.maxY, c)), { color }, width)
		for (b in y) for (c in z) line(listOf(Vec3d(box.minX, b, c), Vec3d(box.maxX, b, c)), { color }, width)
	}

	fun face(corners: List<Vec3d>, strength: Double = 1.0) {
		val color = base.scaleAlpha(FACE_ALPHA * grow * strength)
		builder.filledQuad(corners[0], corners[1], corners[2], corners[3], color)
	}

	fun label(at: Vec3d, extra: String? = null) {
		if (!config.renderGoalEta) return
		val player = player ?: return
		val fade = near(at)
		if (fade <= 0.0) return
		val camera = mc.gameRenderer.camera
		val position = at.add(0.0, LABEL_HEIGHT, 0.0)
		val depth = position.subtract(camera.pos).dotProduct(Vec3d.fromPolar(camera.pitch, camera.yaw))
		if (depth < LABEL_NEAREST_DEPTH) return
		val text = listOfNotNull(extra, eta, formatDistance(player.distanceTo(at))).joinToString("  ·  ")
		builder.text(text, position, (depth * LABEL_SCALE).toFloat(), style = SDFStyle(color = Color.WHITE.scaleAlpha(fade * LABEL_ALPHA)))
	}

	companion object {
		fun formatDistance(blocks: Double): String = when {
			blocks < 1_000.0 -> "%.0f m".format(blocks)
			blocks < 10_000.0 -> "%.1f km".format(blocks / 1_000.0)
			else -> "%.0f km".format(blocks / 1_000.0)
		}

		fun center(stance: Stance, yOffset: Double = GROUND_Y): Vec3d {
			val world = mc.world
			val support = world?.let {
				val pos = BlockPos(stance.x, stance.y - 1, stance.z)
				BlockPhysicsCapture.coarseVoxelOf(it.getBlockState(pos).getCollisionShape(it, pos))
			}
			return Vec3d(stance.x + 0.5, stance.y + (support?.surfaceOffset ?: 0.0) + yOffset, stance.z + 0.5)
		}

		internal fun Color.scaleAlpha(factor: Double): Color = setAlpha((alpha / 255.0) * factor.coerceIn(0.0, 1.0))

		internal fun Color.mix(other: Color, amount: Double): Color {
			val t = amount.coerceIn(0.0, 1.0)
			return Color(
				(red + (other.red - red) * t).toInt(), (green + (other.green - green) * t).toInt(),
				(blue + (other.blue - blue) * t).toInt(), alpha,
			)
		}

		internal fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
			val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
			return t * t * (3.0 - 2.0 * t)
		}

		const val GROUND_Y = 0.03
		const val RADIUS = 0.45
		const val SEGMENTS = 48
		private const val DISC_ALPHA = 0.18
		private const val DISC_RIM_ALPHA = 0.04
		private const val FACE_ALPHA = 0.12
		private const val GLOW_WIDTHS = 1.2f
		private const val RING_WIDTHS = 0.9
		private const val RIPPLE_REACH = 0.55
		private const val RIPPLE_ALPHA = 0.55
		private const val RIPPLE_WIDTHS = 0.5f
		private const val BEACON_HEIGHT = 6.0
		private const val BEACON_POINTS = 12
		private const val BEACON_WIDTHS = 0.8
		private const val BEACON_TAPER = 0.6
		private const val BEACON_PULSE_SECONDS = 1.6f
		private const val BEACON_PULSE_BLOCKS_PER_SECOND = 3.0
		private const val BLOOM_STRENGTH = 0.6
		private const val NEAR_BLOCKS = 1.5
		private const val FAR_BLOCKS = 4.0
		private const val GROW_FROM = 0.3
		private const val FLASH_WHITEN = 0.45
		private const val FLASH_WIDEN = 0.35
		private const val TETHER_ALPHA = 0.6
		private const val TETHER_PIXELS = 10
		private const val PIXEL = 0.00005f
		private val TETHER_DASHES = LineDashStyle(dashLength = 0.12f, gapLength = 0.12f)
		private const val LABEL_HEIGHT = 1.1
		private const val LABEL_SCALE = 0.06
		private const val LABEL_NEAREST_DEPTH = 0.3
		private const val LABEL_ALPHA = 0.9
	}
}
