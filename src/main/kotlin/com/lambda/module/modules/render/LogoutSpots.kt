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

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import com.lambda.config.Tab
import com.lambda.config.blocks.NametagLook
import com.lambda.config.blocks.NametagSettings
import com.lambda.config.blocks.WorldLineSettings
import com.lambda.config.forEachSetting
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.ComposeEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.gui.component.EntityNametagSubject
import com.lambda.gui.component.Nametag
import com.lambda.gui.component.NametagSubject
import com.lambda.gui.component.NametagText
import com.lambda.gui.component.nametagAnchor
import com.lambda.gui.core.observe
import com.lambda.gui.core.observeSafe
import com.lambda.gui.render.ComposeLayer
import com.lambda.interaction.handler.handlers.FriendHandler
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.math.setAlpha
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import java.awt.Color
import java.util.*
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import androidx.compose.foundation.layout.Box as Layout

@Suppress("unused")
object LogoutSpots : Module(
	name = "LogoutSpots",
	description = "Marks the places where players logged out",
	tag = ModuleTag.RENDER
) {
	private const val GENERAL_TAB = "General"
	private const val BOX_TAB = "Box"
	private const val SEEN_WINDOW = 10L

	@Tab(GENERAL_TAB) private val maxRenderDistance by intSetting("Max Render Distance", 500, 10..5000, 10, "Hides logout spots further away than this. They show again when you get closer", "blocks")
	@Tab(GENERAL_TAB) private val nametags by boolSetting("Nametags", true)
	@Tab(GENERAL_TAB) private val time by boolSetting("Time", true, "Time since the player logged out") { nametags }
	@Tab(GENERAL_TAB) private val distance by boolSetting("Distance", true) { nametags }

	@Tab(BOX_TAB) private val depthTest by boolSetting("Depth Test", false, "Hides the boxes behind blocks")
	@Tab(BOX_TAB) private val color by colorSetting("Box Color", Color(255, 90, 135))
	@Tab(BOX_TAB) private val fillAlpha by doubleSetting("Fill Alpha", 0.2, 0.0..1.0, 0.05)
	@Tab(BOX_TAB) private val lineConfig by configBlock(WorldLineSettings(this))
		.withEdits { hide(::color) }

	private val nametag by configBlock(NametagSettings(this))
		.withEdits { forEachSetting { visibility { old -> { old() && nametags } } } }

	private val seen = mutableMapOf<UUID, Seen>()
	private val spots = mutableMapOf<UUID, Spot>()
	private var ticks = 0L

	private val layer: @Composable () -> Unit = { Layer() }

	private data class Seen(
		val player: PlayerEntity,
		val latency: Int,
		val dimension: String,
		val tick: Long
	)

	private class Spot(
		val uuid: UUID,
		val box: Box,
		val dimension: String,
		val loggedOut: TimeMark,
		val subject: NametagSubject
	)

	private class LoggedSubject(
		private val uuid: UUID,
		logged: NametagSubject,
		override val latency: Int
	) : NametagSubject {
		override val name = logged.name
		override val friend get() = FriendHandler.isFriend(uuid)
		override val health = logged.health
		override val maxHealth = logged.maxHealth
		override val mainHand = logged.mainHand
		override val offHand = logged.offHand
		override val armor = logged.armor
	}

	init {
		listen<TickEvent.Pre> {
			ticks++
			val dimension = world.registryKey.value.toString()
			world.players.forEach { other ->
				if (other === player) return@forEach
				val entry = connection.getPlayerListEntry(other.uuid) ?: return@forEach
				seen[other.uuid] = Seen(other, entry.latency, dimension, ticks)
			}

			spots.keys.removeIf { connection.getPlayerListEntry(it) != null }

			val iterator = seen.entries.iterator()
			while (iterator.hasNext()) {
				val (uuid, last) = iterator.next()
				if (connection.getPlayerListEntry(uuid) != null) continue
				iterator.remove()
				if (ticks - last.tick > SEEN_WINDOW) continue
				val player = last.player
				val subject = LoggedSubject(uuid, EntityNametagSubject(last.player), last.latency)
				spots[uuid] = Spot(uuid, player.boundingBox, last.dimension, TimeSource.Monotonic.markNow(), subject)
			}
		}

		listenUnsafe<WorldEvent.Join> { clear() }

		listenUnsafe<WorldEvent.Leave> { clear() }

		listen<WorldEvent.Respawn> { seen.clear() }

		onDisableUnsafe { clear() }

		listenUnsafe<ComposeEvent> {
			if (it.layer == ComposeLayer.WORLD) it.content(layer)
		}

		immediateRenderer("LogoutSpots Renderer", depthTest = { depthTest }) {
			runSafe {
				visibleSpots().forEach { spot ->
					box(spot.box, lineConfig) {
						colors(color.setAlpha(fillAlpha), color)
					}
				}
			}
		}
	}

	@Composable
	private fun Layer() {
		val shown by
			observeSafe {
				if (!nametags) return@observeSafe emptyList()
				visibleSpots().sortedByDescending { it.box.center.squaredDistanceTo(mc.gameRenderer.camera.pos) }
			}
		val look by observe { nametag.look() }
		Layout(Modifier.fillMaxSize()) {
			shown.orEmpty().forEach { spot ->
				key(spot) { SpotNametag(spot, look) }
			}
		}
	}

	@Composable
	private fun SpotNametag(spot: Spot, look: NametagLook) {
		val details by observeSafe { details(spot) }
		Nametag(
			spot.subject,
			nametag,
			look,
			scale = { nametag.scaleAt(anchorPos(spot)) },
			below = { style ->
				details?.takeIf { it.isNotEmpty() }?.let { NametagText(it, style, look.textSize.sp) }
			}
		) { nametagAnchor(anchorPos(spot)) }
	}

	private fun anchorPos(spot: Spot): Vec3d {
		val center = spot.box.center
		return Vec3d(center.x, spot.box.maxY + nametag.yOffset, center.z)
	}

	private fun SafeContext.visibleSpots(): List<Spot> {
		val dimension = world.registryKey.value.toString()
		val camera = mc.gameRenderer.camera.pos
		return spots.values.filter {
			it.dimension == dimension &&
					it.box.center.isInRange(camera, maxRenderDistance.toDouble())
		}
	}

	private fun SafeContext.details(spot: Spot) =
		buildList {
			if (time) add("${spot.loggedOut.elapsedNow().inWholeSeconds.seconds} ago")
			if (distance) add("${player.pos.distanceTo(spot.box.center).toInt()}m")
		}.joinToString(" ")

	private fun clear() {
		seen.clear()
		spots.clear()
	}
}
