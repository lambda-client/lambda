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

package com.lambda.gui.render

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.skiaCanvas
import com.lambda.Lambda.LOG
import com.lambda.Lambda.mc
import net.minecraft.client.gui.DrawContext
import net.minecraft.client.gui.render.BookModelGuiElementRenderer
import net.minecraft.client.gui.render.EntityGuiElementRenderer
import net.minecraft.client.gui.render.GuiRenderer
import net.minecraft.client.gui.render.PlayerSkinGuiElementRenderer
import net.minecraft.client.gui.render.state.GuiRenderState
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

object GameCanvases {
	private const val ANIMATION_INTERVAL = 1_000_000_000L / 75
	private const val MAX_PIXELS = 4096
	private const val SCALE_SLACK = 0.05f

	class Canvas {
		var width = 0
		var height = 0
		var scale = 1
		var animated = false
		var draw: (DrawContext.() -> Unit)? = null
		var onImport = {}

		internal var dirty = true
		internal var failed = false
		internal var target: GameFramebuffer? = null
		internal var pendingImport = false
		internal var renderedAt = 0L
		internal var image: Image? by mutableStateOf(null, neverEqualPolicy())

		fun invalidate() {
			dirty = true
		}

		internal fun free() {
			image?.close()
			image = null
			target?.close()
			target = null
			pendingImport = false
			dirty = true
		}
	}

	private val canvases = ArrayList<Canvas>()

	private val state = GuiRenderState()
	private val context by lazy { DrawContext(mc, state, 0, 0) }
	private val renderer by lazy {
		val consumers = mc.bufferBuilders.entityVertexConsumers
		GuiRenderer(
			state,
			consumers,
			mc.gameRenderer.entityRenderCommandQueue,
			mc.gameRenderer.entityRenderDispatcher,
			listOf(
				EntityGuiElementRenderer(consumers, mc.entityRenderDispatcher),
				PlayerSkinGuiElementRenderer(consumers),
				BookModelGuiElementRenderer(consumers)
			)
		)
	}

	fun add(canvas: Canvas) {
		canvases += canvas
	}

	fun remove(canvas: Canvas) {
		canvases -= canvas
		canvas.free()
	}

	fun DrawScope.drawCanvas(canvas: Canvas, bleed: Float = 0f) =
		drawIntoCanvas {
			val skia = it.skiaCanvas
			val matrix = skia.localToDeviceAsMatrix33.mat
			val shownWidth = (size.width + (bleed * 2)) * hypot(matrix[0], matrix[3]).coerceAtLeast(1f)
			if (canvas.width > 0) {
				val largest = (MAX_PIXELS / max(canvas.width, canvas.height)).coerceAtLeast(1)
				canvas.scale = ceil((shownWidth / canvas.width) - SCALE_SLACK).toInt().coerceIn(1, largest)
			}
			val image = canvas.image ?: return@drawIntoCanvas
			skia.drawImageRect(
				image,
				Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
				Rect.makeLTRB(-bleed, -bleed, size.width + bleed, size.height + bleed),
				SamplingMode.LINEAR,
				null,
				true
			)
		}

	fun render(): Boolean {
		var changed = false
		val now = System.nanoTime()
		canvases.forEach { canvas ->
			if (canvas.failed) return@forEach
			val draw = canvas.draw ?: return@forEach
			val width = canvas.width * canvas.scale
			val height = canvas.height * canvas.scale
			if (width <= 0 || height <= 0) return@forEach
			val fits = canvas.target?.let { it.width == width && it.height == height } == true
			val due = canvas.dirty || !fits || (canvas.animated && now - canvas.renderedAt >= ANIMATION_INTERVAL)
			if (!due) return@forEach
			if (!fits) {
				canvas.target?.close()
				canvas.target = null
			}
			val target = canvas.target ?: GameFramebuffer("Lambda GUI canvas", width, height).also { canvas.target = it }

			state.clear()
			try {
				context.draw()
				GameTarget.draw(renderer, target.framebuffer, canvas.scale)
			} catch (e: Throwable) {
				if (e is OutOfMemoryError) throw e
				canvas.failed = true
				LOG.error("A game canvas failed to draw and was switched off", e)
				return@forEach
			} finally {
				state.clear()
			}

			canvas.dirty = false
			canvas.renderedAt = now
			canvas.pendingImport = true
			changed = true
		}
		return changed
	}

	fun import(skia: DirectContext) =
		canvases.forEach { canvas ->
			if (!canvas.pendingImport) return@forEach
			canvas.pendingImport = false
			val previous = canvas.image
			canvas.image = canvas.target?.snapshot(skia)
			previous?.close()
			canvas.onImport()
		}

	fun release() {
		canvases.forEach { it.free() }
		canvases.clear()
	}
}
