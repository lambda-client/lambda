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

package com.lambda.module.modules.client

import com.lambda.Lambda
import com.lambda.Lambda.LOG
import com.lambda.Lambda.mc
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.numeric.longSetting
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenOnceUnsafe
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runConcurrent
import com.lambda.threading.runSafe
import com.lambda.util.Nameable
import com.lambda.util.extension.dimensionName
import com.lambda.util.extension.fullHealth
import com.lambda.util.extension.worldName
import dev.cbyrne.kdiscordipc.KDiscordIPC
import dev.cbyrne.kdiscordipc.core.error.ConnectionError
import dev.cbyrne.kdiscordipc.core.event.impl.ReadyEvent
import dev.cbyrne.kdiscordipc.data.activity.button
import dev.cbyrne.kdiscordipc.data.activity.largeImage
import dev.cbyrne.kdiscordipc.data.activity.smallImage
import dev.cbyrne.kdiscordipc.data.activity.timestamps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds

private const val RECONNECT_DELAY = 15000L
private const val REQUEST_TIMEOUT = 5000L
private const val DISCORD_INVITE = "https://discord.gg/3y3ah5BtjB"

@Suppress("unused")
object Discord : Module(
	name = "Discord",
	description = "Discord Rich Presence configuration",
	tag = ModuleTag.CLIENT,
	enabledByDefault = true,
) {
	private val delay by longSetting("Update Delay", 5000L, 5000L..30000L, 100L, unit = "ms")
	private val showTime by boolSetting("Show Time", true, description = "Show how long you have been playing for.")
	private val showPlayerHead by boolSetting("Show Player Head", false, "Shows a small icon if your players head and the username if hovered")
	private val line1Left by enumSetting("Line 1 Left", LineInfo.World)
	private val line1Right by enumSetting("Line 1 Right", LineInfo.Version)
	private val line2Left by enumSetting("Line 2 Left", LineInfo.Fps)
	private val line2Right by enumSetting("Line 2 Right", LineInfo.None)

	private val startup = System.currentTimeMillis()
	private var session: Job? = null
	@Volatile private var rpc: KDiscordIPC? = null

	init {
		listenOnceUnsafe<TickEvent.Pre> {
			start()
			true
		}

		onEnableUnsafe { start() }
		onDisableUnsafe { stop() }
	}

	private fun start() {
		if (session?.isActive == true) return

		session =
			runConcurrent {
				while (isActive) {
					connect()
					delay(RECONNECT_DELAY.milliseconds)
				}
			}
	}

	private fun stop() {
		session?.cancel()
		session = null
		rpc?.disconnectIfConnected()
	}

	private suspend fun CoroutineScope.connect() {
		val connection = CoroutineScope(coroutineContext + Job(coroutineContext.job))
		val rpc = KDiscordIPC(Lambda.APP_ID, scope = connection).also { rpc = it }
		connection.launch(start = CoroutineStart.UNDISPATCHED) { handlePresence(rpc) }

		try {
			rpc.connect()
		} catch (e: ConnectionError) {
			LOG.debug("Could not connect to Discord: ${e.message}")
		} finally {
			rpc.disconnectIfConnected()
			connection.cancel()
		}
	}

	private fun KDiscordIPC.disconnectIfConnected() {
		if (connected) disconnect()
	}

	private suspend fun CoroutineScope.handlePresence(rpc: KDiscordIPC) {
		rpc.events.filterIsInstance<ReadyEvent>().first()

		while (isActive) {
			withTimeoutOrNull(REQUEST_TIMEOUT.milliseconds) { update(rpc) }
			delay(delay.milliseconds)
		}
	}

	private suspend fun update(rpc: KDiscordIPC) {
		rpc.activityManager.setActivity {
			details = line(line1Left, line1Right)
			state = line(line2Left, line2Right)

			largeImage("lambda", Lambda.VERSION)
			if (showPlayerHead) smallImage("https://mc-heads.net/avatar/${mc.gameProfile.id}/nohelm", mc.gameProfile.name)
			button("Join Discord", DISCORD_INVITE)

			if (showTime) timestamps(startup)
		}
	}

	private fun line(left: LineInfo, right: LineInfo) =
		listOf(left.value(), right.value())
			.filter { it.isNotBlank() }
			.joinToString(" | ")
			.take(128)
			.takeIf { it.length >= 2 }

	private enum class LineInfo(val value: () -> String) : Nameable {
		Version({ Lambda.VERSION }),
		World({ runSafe { worldName } ?: "Main Menu" }),
		Username({ mc.session.username }),
		Health({ runSafe { "${player.fullHealth} HP" }.orEmpty() }),
		Hunger({ runSafe { "${player.hungerManager.foodLevel} Hunger" }.orEmpty() }),
		Dimension({ runSafe { world.dimensionName }.orEmpty() }),
		Fps({ "${mc.currentFps} FPS" }),
		None({ "" })
	}
}
