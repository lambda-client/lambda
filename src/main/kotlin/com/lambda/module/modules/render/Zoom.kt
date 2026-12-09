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

package com.lambda.module.modules.render

import com.lambda.config.entries.onValueChangeUnsafe
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.event.events.ButtonEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.util.NamedEnum
import java.lang.Math.clamp

object Zoom : Module(
	name = "Zoom",
	description = "Zooms the current view",
	tag = ModuleTag.RENDER,
) {
	private val modeSetting = enumSetting("Mode", ZoomMode.Toggle, "Whether the zoom keybind toggles zoom or requires holding the key")
	private var mode by modeSetting
	private var zoom by floatSetting("Zoom", 2f, 1f..10f, 0.1f)
	private val style by enumSetting("Style", ZoomStyle.EaseOut)
	private val animationDuration by intSetting("Animation Duration", 200, 40..1500, 20, unit = "ms") { style != ZoomStyle.Instant }
	private val disableDuration by intSetting("Disable Duration", 100, 0..1500, 20, unit = "ms") { style != ZoomStyle.Instant }
	private val scroll by boolSetting("Scroll", true)
	private val persistentScroll by boolSetting("Persistent Scroll", false) { scroll }
	private val sensitivity by floatSetting("Sensitivity", 0.2f, 0.1f..1f, 0.1f) { scroll }
	@JvmStatic val smoothMovement by boolSetting("Smooth Movement", false)

	private var extraZoom = 0f
		set(value) {
			field = value.coerceAtLeast(-zoom + 1)
		}
	@JvmStatic val targetZoom: Float
		get() = zoom + extraZoom
	private var currentZoom = 1f
	@JvmStatic var lerpedZoom = 1f; private set
	private var lastZoomTime = 1L
	private val zoomProgress
		get() = clamp((System.currentTimeMillis() - lastZoomTime) / (if (isEnabled) animationDuration else disableDuration).toDouble(), 0.0, 1.0).toFloat()

	init {
		modeSetting.onValueChangeUnsafe { _, to ->
			val hold = to == ZoomMode.Hold
			if (disableOnReleaseSetting.value != hold) {
				disableOnReleaseSetting.value = hold
			}
		}

		disableOnReleaseSetting.onValueChangeUnsafe { _, to ->
			val target = if (to) ZoomMode.Hold else ZoomMode.Toggle
			if (mode != target) {
				mode = target
			}
		}

		listen<ButtonEvent.Mouse.Scroll> { event ->
			val yDelta = event.delta.y.toFloat()
			val delta = (yDelta * sensitivity) + (((zoom + extraZoom) * sensitivity) * yDelta)
			if (persistentScroll) zoom += delta
			else extraZoom += delta
			updateZoomTime()
			event.cancel()
		}

		onEnable {
			updateZoomTime()
		}

		onDisable {
			extraZoom = 0f
			updateZoomTime()
		}
	}

	private fun updateZoomTime() {
		currentZoom = lerpedZoom
		lastZoomTime = System.currentTimeMillis()
	}

	@JvmStatic
	fun updateCurrentZoom() {
		val target = if (isEnabled) targetZoom else 1f
		lerpedZoom = style.apply(currentZoom, target, zoomProgress)
		if (lerpedZoom == targetZoom) lerpedZoom = targetZoom
	}

	@Suppress("unused")
	private enum class ZoomMode(override val displayName: String) : NamedEnum {
		Toggle("Toggle"),
		Hold("Hold")
	}

	@Suppress("unused")
	private enum class ZoomStyle(
		override val displayName: String,
		val apply: (Float, Float, Float) -> Float,
	) : NamedEnum {
		Instant("Instant", { _, v, _ -> v }),
		EaseOut("Ease Out", { start, end, progress -> start + ((end - start) * (1f - ((1f - progress) * (1f - progress) * (1f - progress)))) }),
		EaseIn("Ease In", { start, end, progress -> start + ((end - start) * (progress * progress * progress)) })
	}
}
