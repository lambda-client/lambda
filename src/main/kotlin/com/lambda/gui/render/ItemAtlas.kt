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
import com.lambda.Lambda.mc
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.gui.DrawContext
import net.minecraft.client.gui.render.GuiRenderer
import net.minecraft.client.gui.render.state.GuiRenderState
import net.minecraft.item.ItemStack
import org.jetbrains.skia.DirectContext
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import kotlin.math.ceil
import kotlin.math.sqrt

object ItemAtlas {
	class Slot {
		var stack: ItemStack = ItemStack.EMPTY
		var size = 0
		var damageBar = true
		var onImport = {}

		internal var rendered: ItemStack = ItemStack.EMPTY
		internal var renderedDamageBar = true
		internal var renderedIndex = -1
	}

	var scale = 1
		private set

	private val slots = ArrayList<Slot>()
	private var columns = 1
	private var strip: GameFramebuffer? = null
	private var pendingImport = false
	private var rearranged = false

	private val state = GuiRenderState()
	private val context by lazy { DrawContext(mc, state, 0, 0) }
	private val renderer by lazy {
		GuiRenderer(
			state,
			mc.bufferBuilders.entityVertexConsumers,
			mc.gameRenderer.entityRenderCommandQueue,
			mc.gameRenderer.entityRenderDispatcher,
			emptyList()
		)
	}

	private var renderedModels = emptyList<Any>()
	private var renderedAt = 0L

	private var image: Image? by mutableStateOf(null, neverEqualPolicy())

	fun add(slot: Slot) {
		slots += slot
		rearranged = true
	}

	fun remove(slot: Slot) {
		slots -= slot
		rearranged = true
	}

	fun DrawScope.drawItem(slot: Slot) {
		val strip = image ?: return
		val index = slot.renderedIndex
		val cell = CELL * scale
		val column = index % columns
		val row = index / columns
		if (index < 0 || slot.rendered.isEmpty || (column + 1) * cell > strip.width || (row + 1) * cell > strip.height) return
		drawIntoCanvas { canvas ->
			canvas.skiaCanvas.drawImageRect(
				strip,
				Rect.makeXYWH(column * cell.toFloat(), row * cell.toFloat(), cell.toFloat(), cell.toFloat()),
				Rect.makeWH(size.width * CELL / ITEM, size.height * CELL / ITEM),
				SamplingMode.LINEAR,
				null,
				true
			)
		}
	}

	fun render(): Boolean {
		if (slots.isEmpty()) {
			if (strip == null) return false
			strip?.close()
			strip = null
			pendingImport = true
			return true
		}
		val columns = ceil(sqrt(slots.size.toFloat())).toInt()
		val rows = ceil(slots.size / columns.toFloat()).toInt()
		val largest = RenderSystem.getDevice().maxTextureSize / (columns * CELL)
		val scale = ceil(slots.maxOf { it.size } / ITEM.toFloat()).toInt().coerceAtMost(largest)
		if (scale <= 0) return false

		slots.forEachIndexed { index, slot ->
			val x = (index % columns) * CELL
			val y = (index / columns) * CELL
			context.drawItem(slot.stack, x, y)
			if (slot.damageBar || !slot.stack.isDamaged) context.drawStackOverlay(mc.textRenderer, slot.stack, x, y)
		}
		val models = ArrayList<Any>()
		var moving =
			slots.any {
				it.stack.hasGlint() || mc.player?.itemCooldownManager?.isCoolingDown(it.stack) == true
			}
		state.forEachItemElement {
			models += it.state().modelKey
			moving = moving || it.state().isAnimated
		}
		val changed =
			rearranged || scale != this.scale || models != renderedModels ||
					slots.any { !ItemStack.areEqual(it.stack, it.rendered) || it.damageBar != it.renderedDamageBar }
		val now = System.nanoTime()
		if (!changed && !(moving && now - renderedAt >= ANIMATION_INTERVAL)) {
			state.clear()
			return false
		}
		renderedAt = now

		val width = columns * CELL * scale
		val height = rows * CELL * scale
		val strip = strip?.takeIf { it.width == width && it.height == height }
			?: run {
				val previous = strip
				strip = null
				previous?.close()
				GameFramebuffer("Lambda GUI items", width, height).also { strip = it }
			}
		this.scale = scale
		this.columns = columns
		rearranged = false
		renderedModels = models
		slots.forEachIndexed { index, slot ->
			slot.rendered = slot.stack.copy()
			slot.renderedDamageBar = slot.damageBar
			slot.renderedIndex = index
		}
		GameTarget.draw(renderer, strip.framebuffer, scale)
		pendingImport = true
		return true
	}

	fun release() {
		slots.clear()
		image?.close()
		image = null
		val released = strip
		strip = null
		released?.close()
		pendingImport = false
		renderedModels = emptyList()
	}
	fun import(skia: DirectContext) {
		if (!pendingImport) return
		pendingImport = false
		val previous = image
		image = strip?.snapshot(skia)
		previous?.close()
		slots.forEach { it.onImport() }
	}

	private const val ANIMATION_INTERVAL = 1_000_000_000L / 75

	const val ITEM = 16

	private const val CELL = 18
}
