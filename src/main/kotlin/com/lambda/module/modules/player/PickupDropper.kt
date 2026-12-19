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

package com.lambda.module.modules.player

import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.context.SafeContext
import com.lambda.event.events.InventoryEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.graphics.util.DynamicAABB.Companion.interpolatedBox
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.task.Task
import com.lambda.task.start
import com.lambda.task.tasks.MergeHandling
import com.lambda.task.tasks.purgePickups
import com.lambda.threading.runSafe
import com.lambda.util.world.fastEntitySearch
import net.minecraft.entity.ItemEntity
import net.minecraft.world.RaycastContext
import org.lwjgl.glfw.GLFW
import java.awt.Color
import java.util.*

@Suppress("unused")
object PickupDropper : Module(
	name = "PickupDropper",
	description = "Automatically drops new pickups from your inventory",
	tag = ModuleTag.PLAYER,
	modulePriority = 2
) {
	private val mergeHandling by enumSetting("Merge Handling", MergeHandling.Ignore, "How stack merges should be handled")
	private val keepBind: Bind by bindSetting("Keep Bind", Bind(0, 0, GLFW.GLFW_MOUSE_BUTTON_MIDDLE), "Press while looking at a dropped item to toggle keeping it when picked up")
		.onPress { event ->
			val drop = lookedAtDrop() ?: return@onPress
			if (kept.remove(drop.uuid) == null) kept[drop.uuid] = 0
			event.cancel()
		}
	private val keepRange by doubleSetting("Keep Range", 6.0, 1.0..16.0, 0.5, "How far away a dropped item can be marked", " blocks")
	private val keepFillColor by colorSetting("Keep Fill Color", Color(85, 255, 85, 40))
	private val keepOutlineColor by colorSetting("Keep Outline Color", Color(85, 255, 85, 200))

	private const val AIM_MARGIN = 0.15
	private const val FORGET_TICKS = 60

	private val kept = mutableMapOf<UUID, Int>()
	private var task: Task<*>? = null

	init {
		listen<TickEvent.Pre> {
			forgetGoneDrops()
			if (task?.isActive == true) return@listen
			task =
				purgePickups(
					mergeHandling = mergeHandling,
					sourceFilter = { it.uuid !in kept }
				).start()
		}

		listen<InventoryEvent.PickupMerged> { event ->
			if (event.source.uuid in kept) kept[event.target.uuid] = 0
		}

		listenUnsafe<WorldEvent.Leave>(alwaysListen = true) { kept.clear() }

		immediateRenderer("PickupDropper Immediate Renderer", depthTest = { true }) {
			runSafe {
				if (kept.isEmpty()) return@runSafe
				world.entities.forEach { entity ->
					if (entity !is ItemEntity || entity.uuid !in kept) return@forEach
					box(entity.interpolatedBox.offset(0.0, 0.1, 0.0)) {
						colors(keepFillColor, keepOutlineColor)
					}
				}
			}
		}

		onDisable {
			task?.cancel()
			task = null
		}
	}

	private fun SafeContext.forgetGoneDrops() {
		if (kept.isEmpty()) return
		kept.replaceAll { _, unseen -> unseen + 1 }
		world.entities.forEach { entity ->
			if (entity is ItemEntity && entity.uuid in kept) kept[entity.uuid] = 0
		}
		kept.values.removeIf { it > FORGET_TICKS }
	}

	private fun SafeContext.lookedAtDrop(): ItemEntity? {
		val eye = player.getCameraPosVec(1f)
		val end = eye.add(player.getRotationVec(1f).multiply(keepRange))
		val blockDistance = world
			.raycast(
				RaycastContext(
					eye,
					end,
					RaycastContext.ShapeType.OUTLINE,
					RaycastContext.FluidHandling.NONE,
					player
				)
			)
			.pos.squaredDistanceTo(eye)

		return fastEntitySearch<ItemEntity>(keepRange + 1) { !it.isRemoved }
			.mapNotNull { drop ->
				val hit = drop.boundingBox
					.expand(AIM_MARGIN)
					.raycast(eye, end)
					.orElse(null)
					?: return@mapNotNull null
				drop to hit.squaredDistanceTo(eye)
			}
			.filter { it.second <= blockDistance }
			.minByOrNull { it.second }
			?.first
	}
}