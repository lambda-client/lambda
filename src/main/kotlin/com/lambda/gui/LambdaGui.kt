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

package com.lambda.gui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import com.lambda.Lambda.LOG
import com.lambda.Lambda.mc
import com.lambda.config.ClientConfig
import com.lambda.config.settings.complex.KeybindSetting
import com.lambda.core.Loadable
import com.lambda.event.events.ClientEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.gui.clickgui.ClickGui
import com.lambda.gui.component.KeyboardFocus
import com.lambda.gui.component.TextFocus
import com.lambda.gui.core.GameClipboard
import com.lambda.gui.core.LocalObservations
import com.lambda.gui.core.LocalPresence
import com.lambda.gui.core.LocalShown
import com.lambda.gui.core.Observations
import com.lambda.gui.core.SceneHost
import com.lambda.gui.core.SceneInput
import com.lambda.gui.core.SkiaContext
import com.lambda.gui.core.observe
import com.lambda.gui.hud.Hud
import com.lambda.gui.hud.HudConfig
import com.lambda.gui.hud.HudEditor
import com.lambda.gui.hud.HudLayer
import com.lambda.gui.render.ComposeLayer
import com.lambda.gui.render.GameTarget
import com.lambda.gui.render.GuiCompositor
import com.lambda.gui.render.ItemAtlas
import com.lambda.gui.settings.PickerWarmUp
import com.lambda.gui.settings.SettingsList
import com.lambda.gui.theme.GuiInterrupt
import com.lambda.gui.theme.GuiTransition
import com.lambda.gui.theme.LambdaTheme
import com.lambda.gui.theme.Look
import com.lambda.gui.theme.Motion
import com.lambda.module.modules.client.AutoUpdater
import com.lambda.sound.LambdaSound
import com.lambda.sound.SoundHandler.play
import com.lambda.util.CommunicationUtils.warn
import com.mojang.blaze3d.textures.GpuTextureView
import kotlinx.coroutines.Job
import net.minecraft.client.gui.DrawContext
import net.minecraft.client.gui.cursor.Cursor
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.impl.Library
import kotlin.concurrent.thread
import kotlin.math.abs

object LambdaGui : Loadable {
	private const val REFERENCE_HEIGHT = 540f
	private const val MAX_FAILURES = 3
	private const val FAILURE_WINDOW_NANOS = 60_000_000_000L

	enum class Screen {
		ClickGui,
		HudEditor
	}

	var screen: Screen? by mutableStateOf(null)
		private set

	private var host: SceneHost? = null
	private var hudHost: SceneHost? = null
	private var failures = 0
	private var failedAt = 0L
	private var broken = false

	private val beneathHud = ComposeLayer.HUD_BENEATH.slot
	private val aboveHud = ComposeLayer.HUD_ABOVE.slot
	private val beneathGui = ComposeLayer.GUI_BENEATH.slot
	private val aboveGui = ComposeLayer.GUI_ABOVE.slot

	private var settled = true
	private var hudSettled = true
	private var hudPrepared = false
	private var warmingUp by mutableStateOf(false)
	private var warmedUp = false

	private var shownPresence by mutableFloatStateOf(0f)
	private var animation: Job? = null
	var leaving by mutableStateOf(false)
		private set
	internal var restarts by mutableIntStateOf(0)
		private set
	internal val presence
		get() =
			if (warmingUp) 1f
			else shownPresence
	internal val transitions: Collection<GuiTransition>
		get() =
			if (leaving) GuiConfig.closeStyle
			else GuiConfig.openStyle
	internal val unfoldsOpen
		get() = GuiConfig.animations &&
				GuiConfig.openAnimation &&
				GuiTransition.Unfold in GuiConfig.openStyle
	private val showsHudLayer
		get() = screen == null || (screen == Screen.ClickGui && HudConfig.showInClickGui)
	private val showsClickGui
		get() = screen == Screen.ClickGui || leaving
	internal val foldsClosed
		get() = leaving && GuiTransition.Unfold in GuiConfig.closeStyle

	private val observations = Observations()
	private val hudObservations = Observations()
	private val clickGuiObservations = Observations()

	internal val input: SceneInput? get() = host?.input
	internal val cursor: Cursor? get() = host?.platform?.cursor
	internal var onEscape: (() -> Boolean)? = null

	val isCapturingKeys get() = TextFocus.isTyping || KeybindSetting.isRecording

	init {
		listenUnsafe<ClientEvent.Shutdown> { shutDown() }
		listenUnsafe<TickEvent.Render.Pre> { ItemAtlas.beginFrame() }
	}

	override fun load(): String {
		thread(name = "Lambda GUI preload", isDaemon = true) {
			runCatching {
				prepareSkiko()
				Library.staticLoad()
				FontMgr.default
			}.onFailure { LOG.warn("Could not preload the GUI's native library", it) }
		}
		return "Loaded GUI"
	}

	fun toggle() {
		if (isCapturingKeys) return
		if (screen == null) open(Screen.ClickGui)
		else close()
	}

	fun open(screen: Screen) {
		if (broken) {
			warn("Lambda's GUI stopped after repeated errors. Restart the game to bring it back.")
			return
		}
		if (this.screen == null) {
			if (!GuiScreen.canOpenOver(mc.currentScreen)) return
			if (leaving) attemptSkipTo(0f)
			else jumpTo(0f)
			if (ClientConfig.clientSounds) LambdaSound.ModuleOn.play()
			GuiScreen.show()
			AutoUpdater.onGuiOpened()
		}
		leaving = false
		this.screen = screen
	}

	fun close() {
		val animated = GuiConfig.animations && GuiConfig.closeAnimation && GuiConfig.closeStyle.isNotEmpty()
		if (screen == Screen.ClickGui && animated) {
			if (shownPresence < 1f) attemptSkipTo(1f)
			leaving = true
		}
		GuiScreen.close()
	}

	private fun attemptSkipTo(end: Float) {
		if (GuiConfig.interruptedAnimation != GuiInterrupt.Finish) return
		jumpTo(end)
		restarts++
	}

	private fun jumpTo(value: Float) {
		animation?.cancel()
		shownPresence = value
	}

	fun back() {
		if (screen == Screen.HudEditor) screen = Screen.ClickGui
		else close()
	}

	internal fun onScreenRemoved() {
		if (screen == null) return
		if (ClientConfig.clientSounds) LambdaSound.ModuleOff.play()
		screen = null
		if (!leaving) jumpTo(0f)
		settled = false
		TextFocus.clear()
		input?.release()
		host?.platform?.cursor = null
	}

	internal fun density(size: IntSize) = size.height / REFERENCE_HEIGHT * GuiConfig.scale

	internal fun screenFraction(width: Dp) = width.value / REFERENCE_HEIGHT * GuiConfig.scale

	fun renderHud(context: DrawContext) {
		if (mc.world == null) return
		val texture = prepareHud() ?: return
		context.createNewRootLayer()
		GuiCompositor.submit(context, texture)
	}

	fun render() {
		val overlaidHud =
			if (hudPrepared) null
			else prepareHud()
		hudPrepared = false
		val current = mc.currentScreen === GuiScreen
		if (screen != null && !current) onScreenRemoved()
		if (screen == null && current) {
			leaving = false
			screen = Screen.ClickGui
		}
		if (broken) return
		val size = IntSize(mc.window.framebufferWidth, mc.window.framebufferHeight)
		if (size.width <= 0 || size.height <= 0) return
		val density = density(size)

		val showsGui = screen != null || leaving
		beneathGui.collect(showsGui)
		aboveGui.collect(showsGui)
		try {
			overlaidHud?.let(GuiCompositor::blit)
			if (!showsGui && settled) {
				GameTarget.render()
				return
			}
			val gui = host ?: createHost()
			settled = true

			Look.refresh()
			observations.refresh()
			if (screen == Screen.ClickGui) clickGuiObservations.refresh()
			gui.advance(size, density)
			GameTarget.render()
			val guiRedrawn = gui.needsDraw
			if (guiRedrawn) gui.draw()

			if (showsGui) {
				GuiCompositor.composite(
					gui.texture ?: return,
					size.width,
					size.height,
					guiRedrawn,
					effects(density)
				)
			}
		} catch (e: Throwable) {
			if (e is OutOfMemoryError) throw e
			fail(e)
		}
	}

	private fun prepareHud(): GpuTextureView? {
		if (broken) return null
		val size = IntSize(mc.window.framebufferWidth, mc.window.framebufferHeight)
		if (size.width <= 0 || size.height <= 0) return null
		val density = density(size)

		if (!warmedUp) {
			warmedUp = true
			warmUp(size, density)
		}
		hudPrepared = true
		beneathHud.collect()
		aboveHud.collect()
		val showsHud = !beneathHud.isEmpty || !aboveHud.isEmpty || (showsHudLayer && Hud.shown.isNotEmpty())
		if (!showsHud && hudSettled) return null

		try {
			val hud = hudHost ?: createHudHost()
			hudSettled = !showsHud

			Look.refresh()
			hudObservations.refresh()
			hud.advance(size, density)
			GameTarget.render()
			if (hud.needsDraw) hud.draw()
			return hud.texture.takeIf { showsHud }
		} catch (e: Throwable) {
			if (e is OutOfMemoryError) throw e
			fail(e)
			return null
		}
	}

	private fun fail(error: Throwable) {
		val now = System.nanoTime()
		if (now - failedAt > FAILURE_WINDOW_NANOS) failures = 0
		failedAt = now
		broken = ++failures >= MAX_FAILURES
		LOG.error(
			if (broken) "Lambda's interface failed again and was switched off"
			else "Lambda's interface failed and is being rebuilt",
			error
		)

		val failed = listOfNotNull(host, hudHost)
		host = null
		hudHost = null
		GameTarget.release()
		ComposeLayer.releaseAll()
		failed.forEach { host ->
			runCatching { host.closeAndFree() }.onFailure {
				LOG.warn("Could not free the failed interface", it)
			}
		}
		runCatching { SkiaContext.close() }
		observations.active.clear()
		hudObservations.active.clear()
		clickGuiObservations.active.clear()
		if (screen != null) GuiScreen.close()
		warn(
			if (broken) "Lambda's interface stopped after repeated errors. Check the log, and restart the game to bring it back."
			else "Lambda's interface hit an error and was restarted. Check the log for what went wrong."
		)
	}

	private fun warmUp(size: IntSize, density: Float) {
		val start = System.nanoTime()
		try {
			val host = createHost()
			warmingUp = true
			host.advance(size, density)
			GameTarget.render()
			host.draw()
			warmingUp = false
			host.advance(size, density)
			LOG.info("Prepared the GUI in ${(System.nanoTime() - start) / 1_000_000} ms")
		} catch (e: Throwable) {
			LOG.warn("Could not prepare the GUI ahead of its first use", e)
			warmingUp = false
			val failed = host
			host = null
			GameTarget.release()
			ComposeLayer.releaseAll()
			runCatching { failed?.closeAndFree() }
			runCatching { SkiaContext.close() }
		}
	}

	private fun createHost(): SceneHost {
		prepareSkiko()
		return SceneHost(Motion) { Content() }.also { host = it }
	}

	private fun createHudHost() =
		SceneHost(Motion) { HudContent() }.also { hudHost = it }

	@Composable
	private fun Content() {
		CompositionLocalProvider(
			LocalObservations provides observations,
			LocalClipboard provides GameClipboard
		) {
			LambdaTheme {
				KeyboardFocus.Layer()
				Reveal.Expiry()
				Presence()

				beneathGui.Content()
				if (screen == Screen.HudEditor) HudEditor()
				Retained(showsClickGui || warmingUp) {
					CompositionLocalProvider(LocalPresence provides ::presence) { ClickGui() }
				}
				aboveGui.Content()
				if (warmingUp) WarmUp()
			}
		}
	}

	@Composable
	private fun HudContent() {
		CompositionLocalProvider(LocalObservations provides hudObservations) {
			LambdaTheme {
				beneathHud.Content()
				val hudShown by observe { showsHudLayer }
				if (hudShown) HudLayer()
				aboveHud.Content()
			}
		}
	}

	@Composable
	private fun Retained(
		shown: Boolean,
		content: @Composable () -> Unit
	) {
		CompositionLocalProvider(
			LocalShown provides shown,
			LocalObservations provides clickGuiObservations
		) {
			Box(
				Modifier.layout { measurable, constraints ->
					val placeable = measurable.measure(constraints)
					layout(placeable.width, placeable.height) {
						if (shown) placeable.place(0, 0)
					}
				}
			) { content() }
		}
	}

	@Composable
	private fun Presence() {
		val present = screen == Screen.ClickGui
		LaunchedEffect(present, leaving) {
			animation = coroutineContext[Job]
			val target =
				if (present) 1f
				else 0f
			val animated =
				if (present) GuiConfig.openAnimation && GuiConfig.openStyle.isNotEmpty()
				else leaving
			if (animated && shownPresence != target) {
				val spec = Motion.gui(abs(target - shownPresence))
				animate(shownPresence, target, animationSpec = spec) { value, _ ->
					shownPresence = value
				}
			} else shownPresence = target
			if (!present && leaving) {
				leaving = false
				settled = false
			}
		}
	}

	@Composable
	private fun WarmUp() {
		SettingsList(GuiConfig.settingLayers)
		PickerWarmUp()
	}

	private fun effects(density: Float): GuiCompositor.Effects {
		if (screen == null && !leaving) return GuiCompositor.Effects.NONE
		val strength =
			if (showsClickGui) presence
			else 1f
		return GuiCompositor.Effects(
			blur =
				if (GuiConfig.blur && showsClickGui) GuiConfig.blurRadius * density * strength
				else 0f,
			glow =
				if (GuiConfig.glow && showsClickGui) GuiConfig.glowRadius * density
				else 0f,
			glowIntensity = GuiConfig.glowIntensity * strength,
			glowColorA = GuiConfig.glowColorA,
			glowColorB = GuiConfig.glowColorB,
			dim =
				if (GuiConfig.dimBackground && showsClickGui) GuiConfig.dimStrength * presence
				else 0f,
		)
	}

	private fun shutDown() {
		host?.close()
		host = null
		hudHost?.close()
		hudHost = null
	}

	private fun prepareSkiko() {
		if (System.getProperty("skiko.renderApi") != null) return
		System.setProperty("skiko.renderApi", "OPENGL")
		System.setProperty("skiko.macos.opengl.enabled", "true")
	}
}
