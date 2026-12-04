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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.IntSize
import com.lambda.Lambda.LOG
import com.lambda.Lambda.mc
import com.lambda.event.events.ComposeEvent
import com.lambda.gui.LambdaGui
import com.lambda.gui.core.ComposeSlot
import com.lambda.gui.core.LocalObservations
import com.lambda.gui.core.Observations
import com.lambda.gui.core.SceneHost
import com.lambda.gui.theme.LambdaTheme
import com.lambda.gui.theme.Motion
import com.mojang.blaze3d.textures.GpuTextureView
import net.minecraft.client.gui.DrawContext
import java.util.concurrent.CopyOnWriteArrayList

class ComposeLayer private constructor(val name: String, private val embedded: Boolean) {
	internal val slot = ComposeSlot { ComposeEvent(this) }
	private val observations = Observations()
	private var host: SceneHost? = null
	private var shown = false
	private var broken = false

	constructor(name: String) : this(name, false)

	init {
		if (!embedded) LAYERS += this
	}

	fun render() {
		prepare()?.let(GuiCompositor::blit)
	}

	fun render(context: DrawContext) {
		prepare()?.let { GuiCompositor.submit(context, it) }
	}

	private fun prepare(): GpuTextureView? {
		if (embedded || broken) return null
		slot.collect()
		if (slot.isEmpty && !shown) return null
		val size = IntSize(mc.window.framebufferWidth, mc.window.framebufferHeight)
		if (size.width <= 0 || size.height <= 0) return null

		try {
			val host = host ?: SceneHost(Motion) { Content() }.also { host = it }
			observations.refresh()
			val sceneChanged = host.advance(size, LambdaGui.density(size))
			shown = !slot.isEmpty
			if (!shown) return null
			if (sceneChanged) host.draw()
			return host.texture
		} catch (e: Throwable) {
			if (e is OutOfMemoryError) throw e
			broken = true
			LOG.error("Lambda's $name layer failed and was switched off", e)
			runCatching { release() }
			return null
		}
	}

	private fun release() {
		val released = host ?: return
		host = null
		shown = false
		observations.active.clear()
		released.closeAndFree()
	}

	@Composable
	private fun Content() =
		CompositionLocalProvider(LocalObservations provides observations) {
			LambdaTheme { slot.Content() }
		}

	companion object {
		private val LAYERS = CopyOnWriteArrayList<ComposeLayer>()

		val WORLD = ComposeLayer("world")
		@JvmField val HAND = ComposeLayer("hand")
		@JvmField val CONTAINER = ComposeLayer("container")
		val HUD_BENEATH = ComposeLayer("beneath hud", true)
		val HUD_ABOVE = ComposeLayer("above hud", true)
		val GUI_BENEATH = ComposeLayer("beneath gui", true)
		val GUI_ABOVE = ComposeLayer("above gui", true)

		fun releaseAll() = LAYERS.forEach { layer -> runCatching { layer.release() } }
	}
}
