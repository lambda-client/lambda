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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lambda.Lambda.mc
import com.lambda.config.Tab
import com.lambda.config.blocks.EntitySelectionSettings
import com.lambda.config.blocks.NametagLook
import com.lambda.config.blocks.NametagSettings
import com.lambda.config.entries.disabled
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.withEdits
import com.lambda.event.events.ComposeEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.builder.SDFStyle
import com.lambda.graphics.util.DynamicAABB.Companion.interpolatedBox
import com.lambda.gui.LambdaGui
import com.lambda.gui.component.ENTITY_MODEL_OFFSET
import com.lambda.gui.component.ENTITY_MODEL_SIZE
import com.lambda.gui.component.EntityNametagSubject
import com.lambda.gui.component.Nametag
import com.lambda.gui.component.NametagItem
import com.lambda.gui.component.nametagAnchor
import com.lambda.gui.core.observe
import com.lambda.gui.core.observeSafe
import com.lambda.gui.core.observeStack
import com.lambda.gui.render.ComposeLayer
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.module.modules.hud.PlayerModel
import com.lambda.util.EntityUtils.miscEntityMap
import com.lambda.util.math.distSq
import net.minecraft.client.gui.screen.ingame.InventoryScreen
import net.minecraft.entity.Entity
import net.minecraft.entity.ItemEntity
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.util.math.Vec3d
import kotlin.math.atan
import kotlin.math.cos

object Nametags : Module(
	name = "Nametags",
	description = "Displays information about entities above them",
	tag = ModuleTag.RENDER
) {
	private const val GENERAL_TAB = "General"
	private const val ENTITY_TAB = "Entities"
	private const val MODEL_BASE_SCALE = 1.3f
	private const val INVENTORY_MODEL_X = 50.5f
	private const val INVENTORY_MODEL_Y = 43f
	private const val INVENTORY_MODEL_SIZE = 30f
	private const val INVENTORY_MODEL_OFFSET = 0.0625f
	private const val INVENTORY_TILT_DISTANCE = 40f
	private const val INVENTORY_TILT_RADIANS = 0.34906587f

	@Tab(GENERAL_TAB) private val droppedItemStack by boolSetting("Dropped Item Stack", true, "Shows the item stack above dropped item nametags. Only available if items are selected in Misc Entities under the Entities tab").disabled { !droppedItemsSelected }
	@Tab(GENERAL_TAB) private val inventoryModel by boolSetting("Inventory Model", true, "Shows your own nametag above the player model in the inventory")
	@Tab(GENERAL_TAB) private val inventoryScale by floatSetting("Inventory Scale", 0.65f, 0.1f..1.0f, 0.01f) { inventoryModel }
	@Tab(GENERAL_TAB) private val hudModel by boolSetting("HUD Model", false, "Shows your own nametag above the PlayerModel HUD element") { PlayerModel.isEnabled }
	@Tab(GENERAL_TAB) private val hudModelScale by floatSetting("HUD Model Scale", 0.65f, 0.1f..1.0f, 0.01f) { PlayerModel.isEnabled && hudModel }

	@Tab(ENTITY_TAB) private val entitySelectionSettings by configBlock(EntitySelectionSettings(this))
		.withEdits { hide(::blockEntities, ::enableBlockEntities) }

	private val nametag by configBlock(NametagSettings(this))

	val showsOnHudModel get() = isEnabled && hudModel

	private val droppedItemsSelected
		get() = entitySelectionSettings.enableMiscEntities &&
				miscEntityMap[ItemEntity::class.simpleName] in entitySelectionSettings.miscEntities

	private val layer: @Composable () -> Unit = { Layer() }
	private val inventoryLayer: @Composable () -> Unit = { InventoryLayer() }

	init {
		listenUnsafe<ComposeEvent> {
			if (it.layer == ComposeLayer.WORLD) it.content(layer)
			if (it.layer == ComposeLayer.CONTAINER && inventoryModel && mc.currentScreen is InventoryScreen) it.content(inventoryLayer)
		}
	}

	@Composable
	private fun Layer() {
		val entities by
			observeSafe {
				world.entities
					.filter(::shouldRenderNametag)
					.sortedByDescending { it distSq mc.gameRenderer.camera.pos }
			}
		val look by observe { nametag.look() }
		Box(Modifier.fillMaxSize()) {
			entities.orEmpty().forEach { entity ->
				key(entity.id) {
					EntityNametag(entity, look, { nametag.scaleAt(anchorPos(entity)) }) { nametagAnchor(anchorPos(entity)) }
				}
			}
		}
	}

	@Composable
	private fun InventoryLayer() {
		val player by observe({ a, b -> a === b }) { mc.player }
		val look by observe { nametag.look() }
		val shown = player ?: return
		Box(Modifier.fillMaxSize()) {
			EntityNametag(shown, look, ::inventoryModelScale) { inventoryAnchor(shown) }
		}
	}

	@Composable
	fun ModelNametag(entity: LivingEntity, width: Dp, height: Dp) {
		val look by observe { nametag.look() }
		val density = LocalDensity.current
		val block = with(density) { (height * ENTITY_MODEL_SIZE).toPx() }
		val center = with(density) { Offset(width.toPx() * 0.5f, height.toPx() * 0.5f) }
		val units = (height.value * ENTITY_MODEL_SIZE) / INVENTORY_MODEL_SIZE
		EntityNametag(entity, look, { hudModelScale * MODEL_BASE_SCALE * units }) {
			val head = ((entity.height / entity.scale) * 0.5f) - ENTITY_MODEL_OFFSET + nametag.yOffset.toFloat()
			Offset(center.x, center.y - (head * block))
		}
	}

	@Composable
	private fun EntityNametag(
		entity: Entity,
		look: NametagLook,
		scale: () -> Float = { 1f },
		place: () -> Offset?
	) {
		val subject = remember(entity) { EntityNametagSubject(entity) }
		val showStack by observe { droppedItemStack }
		Nametag(
			subject,
			nametag,
			look,
			scale,
			above = { if (entity is ItemEntity && showStack) DroppedStack(entity, look, it) },
			place = place
		)
	}

	@Composable
	private fun DroppedStack(entity: ItemEntity, look: NametagLook, textLook: SDFStyle) {
		val stack by observeStack { entity.stack }
		if (stack.isEmpty) return
		Box(Modifier.offset(y = -look.armorOffset.dp)) {
			NametagItem(stack, look, textLook)
		}
	}

	private fun anchorPos(entity: Entity): Vec3d {
		val box = entity.interpolatedBox
		val center = box.center
		return Vec3d(center.x, box.maxY + nametag.yOffset, center.z)
	}

	private fun inventoryAnchor(player: PlayerEntity): Offset? {
		val screen = mc.currentScreen as? InventoryScreen ?: return null
		val scale = mc.window.scaleFactor
		val center = screen.y + INVENTORY_MODEL_Y
		val height = player.height / player.scale
		val tilt = atan((center - mc.mouse.getScaledY(mc.window).toFloat()) / INVENTORY_TILT_DISTANCE) * INVENTORY_TILT_RADIANS
		val feet = (height * 0.5f) + INVENTORY_MODEL_OFFSET
		val head = (height + nametag.yOffset.toFloat()) * cos(tilt)
		return Offset(
			(screen.x + INVENTORY_MODEL_X) * scale,
			(center + ((feet - head) * INVENTORY_MODEL_SIZE)) * scale
		)
	}

	private fun inventoryModelScale() =
		(inventoryScale * MODEL_BASE_SCALE * mc.window.scaleFactor) / LambdaGui.density(IntSize(mc.window.framebufferWidth, mc.window.framebufferHeight))

	@JvmStatic
	fun shouldRenderNametag(entity: Entity) =
		(entity !== mc.player || mc.gameRenderer.camera.isThirdPerson) &&
				entitySelectionSettings.isSelected(entity) && (entity !is LivingEntity || entity.isAlive)
}
