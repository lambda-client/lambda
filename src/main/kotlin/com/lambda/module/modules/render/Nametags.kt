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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lambda.Lambda.mc
import com.lambda.config.Group
import com.lambda.config.Tab
import com.lambda.config.blocks.EntitySelectionSettings
import com.lambda.config.blocks.ScreenTextSettings
import com.lambda.config.editSetting
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.event.events.ComposeEvent
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.builder.SDFStyle
import com.lambda.graphics.mc.renderer.RendererUtils.worldToScreenNormalized
import com.lambda.graphics.util.DynamicAABB.Companion.interpolatedBox
import com.lambda.gui.LambdaGui
import com.lambda.gui.component.ENTITY_MODEL_OFFSET
import com.lambda.gui.component.ENTITY_MODEL_SIZE
import com.lambda.gui.component.ItemIcon
import com.lambda.gui.component.Text
import com.lambda.gui.core.observe
import com.lambda.gui.core.observeSafe
import com.lambda.gui.core.observeStack
import com.lambda.gui.core.observeStacks
import com.lambda.gui.render.ComposeLayer
import com.lambda.gui.theme.Type
import com.lambda.interaction.handler.handlers.FriendHandler.isFriend
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.module.modules.hud.PlayerModel
import com.lambda.util.EntityUtils.miscEntityMap
import com.lambda.util.FormattingUtils.format
import com.lambda.util.extension.fullHealth
import com.lambda.util.extension.maxFullHealth
import com.lambda.util.math.distSq
import com.lambda.util.math.lerp
import com.lambda.util.math.toCompose
import net.minecraft.client.gui.screen.ingame.InventoryScreen
import net.minecraft.entity.Entity
import net.minecraft.entity.EquipmentSlot
import net.minecraft.entity.ItemEntity
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.item.ItemStack
import net.minecraft.registry.tag.EnchantmentTags
import net.minecraft.util.math.Vec3d
import java.awt.Color
import kotlin.math.atan
import kotlin.math.cos

object Nametags : Module(
	name = "Nametags",
	description = "Displays information about entities above them",
	tag = ModuleTag.RENDER
) {
	private const val GENERAL_TAB = "General"
	private const val ENTITY_TAB = "Entities"
	private const val BACKGROUND_TAB = "Background"
	private const val TEXT_TAB = "Text"
	private const val LINE_HEIGHT = 1.25f
	private const val DURABILITY_SCALE = 0.6f
	private const val ENCHANTMENT_SCALE = 0.5f
	private const val SHORT_NAME_LENGTH = 4
	private val SKIPPED_WORDS = setOf("of", "the")
	private const val MAX_PING = 500.0
	private const val SHADOW_REACH = 1.6f
	private const val MODEL_BASE_SCALE = 1.3f
	private const val INVENTORY_MODEL_X = 50.5f
	private const val INVENTORY_MODEL_Y = 43f
	private const val INVENTORY_MODEL_SIZE = 30f
	private const val INVENTORY_MODEL_OFFSET = 0.0625f
	private const val INVENTORY_TILT_DISTANCE = 40f
	private const val INVENTORY_TILT_RADIANS = 0.34906587f
	private val VISIBLE = -0.25f..1.25f
	private val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

	@Tab(GENERAL_TAB) private val textSize by floatSetting("Text Size", 10f, 3f..24f, 0.5f)
	@Tab(GENERAL_TAB) private val itemSize by floatSetting("Item Size", 16f, 4f..32f, 0.5f)
	@Tab(GENERAL_TAB) private val yOffset by doubleSetting("Y Offset", 0.2, 0.0..1.0, 0.01)
	@Tab(GENERAL_TAB) private val textSpacing by intSetting("Text Spacing", 3, 0..10, 1)
	@Tab(GENERAL_TAB) private val health by boolSetting("Health", true)
	@Tab(GENERAL_TAB) private val healthDecimals by intSetting("Health Decimals", 1, 0..3, 1) { health }
	@Tab(GENERAL_TAB) private val ping by boolSetting("Ping", true)
	@Tab(GENERAL_TAB) private val gear by boolSetting("Gear", true)
	@Tab(GENERAL_TAB) private val mainItem by boolSetting("Main Item", true) { gear }
	@Tab(GENERAL_TAB) private val offhandItem by boolSetting("Offhand Item", true) { gear }
	@Tab(GENERAL_TAB) private val enchantments by boolSetting("Enchantments", true) { gear }
	@Tab(GENERAL_TAB) private val itemName by boolSetting("Item Name", true)
	@Tab(GENERAL_TAB) private val itemNameScale by floatSetting("Item Name Scale", 0.7f, 0.1f..1.0f, 0.01f) { itemName }
	@Tab(GENERAL_TAB) private val droppedItemStack by boolSetting("Dropped Item Stack", true, "Shows the item stack above dropped item nametags") { droppedItemsSelected }
	@Tab(GENERAL_TAB) private val armorOffset by floatSetting("Armor Offset", 0f, -4f..8f, 0.5f) { gear }
	@Tab(GENERAL_TAB) private val armorSpacing by floatSetting("Armor Spacing", 0f, 0f..8f, 0.5f) { gear }
	@Tab(GENERAL_TAB) private val durabilityMode by enumSetting("Durability Mode", DurabilityMode.Bar) { gear }
	@Tab(GENERAL_TAB) private val inventoryModel by boolSetting("Inventory Model", true, "Shows your own nametag above the player model in the inventory")
	@Tab(GENERAL_TAB) private val inventoryScale by floatSetting("Inventory Scale", 0.65f, 0.1f..1.0f, 0.01f) { inventoryModel }
	@Tab(GENERAL_TAB) private val hudModel by boolSetting("HUD Model", false, "Shows your own nametag above the PlayerModel HUD element") { PlayerModel.isEnabled }
	@Tab(GENERAL_TAB) private val hudModelScale by floatSetting("HUD Model Scale", 0.65f, 0.1f..1.0f, 0.01f) { PlayerModel.isEnabled && hudModel }

	@Tab(ENTITY_TAB) private val entitySelectionSettings by configBlock(EntitySelectionSettings(this))
		.withEdits { hide(::blockEntities, ::enableBlockEntities) }

	private const val FRIEND_GROUP = "Friends"
	private const val OTHER_GROUP = "Others"

	@Tab(TEXT_TAB) @Group(FRIEND_GROUP) private val friendTextConfig by configBlock(ScreenTextSettings(this))
		.withEdits {
			hide(::sizeSetting, ::outlineEnabled, ::outlineColor, ::outlineWidth, ::glowEnabled, ::glowColor, ::glowRadius)
			::textColor.editSetting { defaultValue(Color(0, 255, 255, 255)) }
		}
	@Tab(TEXT_TAB) @Group(OTHER_GROUP) private val otherTextConfig by configBlock(ScreenTextSettings(this))
		.withEdits { hide(::sizeSetting, ::outlineEnabled, ::outlineColor, ::outlineWidth, ::glowEnabled, ::glowColor, ::glowRadius) }

	@Tab(BACKGROUND_TAB) private val background by boolSetting("Background", true)
	@Tab(BACKGROUND_TAB) private val backgroundColor by colorSetting("Background Color", Color(0, 0, 0, 60)) { background }
	@Tab(BACKGROUND_TAB) private val backgroundPadding by floatSetting("Background Padding", 1f, 0f..8f, 0.5f) { background }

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
		val look by observe { look() }
		Box(Modifier.fillMaxSize()) {
			entities.orEmpty().forEach { entity ->
				key(entity.id) {
					Nametag(entity, look) { anchor(entity) }
				}
			}
		}
	}

	@Composable
	private fun InventoryLayer() {
		val player by observe({ a, b -> a === b }) { mc.player }
		val look by observe { look() }
		val shown = player ?: return
		Box(Modifier.fillMaxSize()) {
			Nametag(shown, look, ::inventoryModelScale) { inventoryAnchor(shown) }
		}
	}

	@Composable
	fun ModelNametag(entity: LivingEntity, width: Dp, height: Dp) {
		val look by observe { look() }
		val density = LocalDensity.current
		val block = with(density) { (height * ENTITY_MODEL_SIZE).toPx() }
		val center = with(density) { Offset(width.toPx() * 0.5f, height.toPx() * 0.5f) }
		val units = (height.value * ENTITY_MODEL_SIZE) / INVENTORY_MODEL_SIZE
		Nametag(entity, look, { hudModelScale * MODEL_BASE_SCALE * units }) {
			val head = ((entity.height / entity.scale) * 0.5f) - ENTITY_MODEL_OFFSET + yOffset.toFloat()
			Offset(center.x, center.y - (head * block))
		}
	}

	@Composable
	private fun Nametag(
		entity: Entity,
		look: Look,
		scale: () -> Float = { 1f },
		place: () -> Offset?
	) {
		val anchor = observe(read = place)
		val name by observe { entity.displayName?.string.orEmpty() }
		val textLook by observe {
			val config =
				if (entity is PlayerEntity && entity.isFriend) friendTextConfig
				else otherTextConfig
			config.getSDFStyle()
		}
		val size = look.textSize.sp
		val gap = Arrangement.spacedBy(look.textSpacing.dp)

		Column(
			modifier = Modifier
				.wrapContentSize(Alignment.TopStart, unbounded = true)
				.graphicsLayer {
					val at = anchor.value
					alpha =
						if (at == null) 0f
						else 1f
					transformOrigin = TransformOrigin(0.5f, 1f)
					scaleX = scale()
					scaleY = scale()
					translationX = (at?.x ?: 0f) - (this.size.width * 0.5f)
					translationY = (at?.y ?: 0f) - this.size.height
				},
			horizontalAlignment = Alignment.CenterHorizontally
		) {
			if (entity is LivingEntity && look.gear) Gear(entity, look, textLook)
			if (entity is ItemEntity && look.droppedItemStack) DroppedStack(entity, look, textLook)
			Column(
				modifier = Modifier
					.background(
						if (look.background) look.backgroundColor.toCompose()
						else androidx.compose.ui.graphics.Color.Transparent
					)
					.padding(look.backgroundPadding.dp),
				horizontalAlignment = Alignment.CenterHorizontally
			) {
				Row(horizontalArrangement = gap) {
					TagText(name, textLook, size)
					if (entity is LivingEntity && look.health) Health(entity, look, textLook)
					if (entity is PlayerEntity && look.ping) Ping(entity, textLook, size)
				}
				if (entity is LivingEntity && look.itemName) HeldName(entity, look, textLook)
			}
		}
	}

	@Composable
	private fun Health(entity: LivingEntity, look: Look, textLook: SDFStyle) {
		val text by observe { entity.fullHealth.format(precision = look.healthDecimals) }
		val color by observe { lerp(entity.fullHealth / entity.maxFullHealth, Color.RED, Color.GREEN).brighter() }
		TagText(text, textLook, look.textSize.sp, color)
	}

	@Composable
	private fun Ping(entity: PlayerEntity, textLook: SDFStyle, size: TextUnit) {
		val latency by observeSafe { connection.getPlayerListEntry(entity.uuid)?.latency }
		val shown = latency ?: return
		TagText("[$shown]", textLook, size, lerp(shown / MAX_PING, Color.GREEN, Color.RED).brighter())
	}

	@Composable
	private fun DroppedStack(entity: ItemEntity, look: Look, textLook: SDFStyle) {
		val stack by observeStack { entity.stack }
		if (stack.isEmpty) return
		Box(Modifier.offset(y = -look.armorOffset.dp)) {
			GearItem(stack, look, textLook)
		}
	}

	@Composable
	private fun HeldName(entity: LivingEntity, look: Look, textLook: SDFStyle) {
		val held by observe {
			entity.mainHandStack.takeUnless { it.isEmpty }?.name?.string
		}
		TagText(held ?: return, textLook, look.textSize.sp * look.itemNameScale)
	}

	@Composable
	private fun Gear(entity: LivingEntity, look: Look, textLook: SDFStyle) {
		val stacks by
			observeStacks {
				buildList {
					if (look.mainItem) add(entity.mainHandStack)
					ARMOR_SLOTS.forEach { add(entity.getEquippedStack(it)) }
					if (look.offhandItem) add(entity.offHandStack)
				}.filterNot { it.isEmpty }
			}
		if (stacks.isEmpty()) return
		Row(
			modifier = Modifier.offset(y = -look.armorOffset.dp),
			horizontalArrangement = Arrangement.spacedBy(look.armorSpacing.dp),
			verticalAlignment = Alignment.Bottom
		) {
			stacks.forEach { GearItem(it, look, textLook) }
		}
	}

	@Composable
	private fun GearItem(stack: ItemStack, look: Look, textLook: SDFStyle) {
		val remaining =
			remember(stack, look.durabilityMode) {
				if (look.durabilityMode.text && stack.isDamageable) 1 - (stack.damage / stack.maxDamage.toDouble())
				else null
			}
		val enchants =
			remember(stack, look.enchantments) {
				if (look.enchantments) enchantLabels(stack)
				else emptyList()
			}
		Column(horizontalAlignment = Alignment.CenterHorizontally) {
			enchants.forEach { enchant ->
				TagText(
					enchant.text,
					textLook,
					look.textSize.sp * ENCHANTMENT_SCALE,
					if (enchant.curse) Color.RED
					else textLook.color
				)
			}
			if (look.durabilityMode.text) {
				val shown = remaining
				TagText(
					shown?.let { "${(it * 100).toInt()}%" }.orEmpty(),
					textLook,
					look.textSize.sp * DURABILITY_SCALE,
					shown?.let { lerp(it, Color.RED, Color.GREEN).brighter() } ?: textLook.color
				)
			}
			ItemIcon(stack, look.itemSize.dp, snapped = false, damageBar = look.durabilityMode.bar)
		}
	}

	@Composable
	private fun TagText(text: String, look: SDFStyle, size: TextUnit, color: Color = look.color) {
		val em = with(LocalDensity.current) { size.toPx() }
		val style = Type.body.copy(fontSize = size, lineHeight = size * LINE_HEIGHT)
		val reach = em * SHADOW_REACH
		Text(
			text,
			color = color.toCompose(),
			style = style.copy(
				shadow = look.shadow?.let {
					Shadow(it.color.toCompose(), Offset(it.offsetX * reach, it.offsetY * reach), it.softness * em)
				}
			)
		)
	}

	private fun enchantLabels(stack: ItemStack) =
		stack.enchantments.enchantmentEntries.map { entry ->
			val enchantment = entry.key.value()
			val level =
				if (enchantment.maxLevel > 1) entry.intValue.toString()
				else ""
			EnchantLabel(shortName(enchantment.description().string) + level, entry.key.isIn(EnchantmentTags.CURSE))
		}

	private fun shortName(name: String): String {
		val words = name.split(' ').filter { it.isNotEmpty() && it.lowercase() !in SKIPPED_WORDS }
		if (words.size < 2) return name.take(SHORT_NAME_LENGTH)
		return words.take(2).joinToString("") { it.take(SHORT_NAME_LENGTH / 2) }
	}

	private fun anchor(entity: Entity): Offset? {
		val box = entity.interpolatedBox
		val center = box.center
		val normalized = worldToScreenNormalized(Vec3d(center.x, box.maxY + yOffset, center.z)) ?: return null
		if (normalized.x !in VISIBLE || normalized.y !in VISIBLE) return null
		return Offset(normalized.x * mc.window.framebufferWidth, (1f - normalized.y) * mc.window.framebufferHeight)
	}

	private fun inventoryAnchor(player: PlayerEntity): Offset? {
		val screen = mc.currentScreen as? InventoryScreen ?: return null
		val scale = mc.window.scaleFactor
		val center = screen.y + INVENTORY_MODEL_Y
		val height = player.height / player.scale
		val tilt = atan((center - mc.mouse.getScaledY(mc.window).toFloat()) / INVENTORY_TILT_DISTANCE) * INVENTORY_TILT_RADIANS
		val feet = (height * 0.5f) + INVENTORY_MODEL_OFFSET
		val head = (height + yOffset.toFloat()) * cos(tilt)
		return Offset(
			(screen.x + INVENTORY_MODEL_X) * scale,
			(center + ((feet - head) * INVENTORY_MODEL_SIZE)) * scale
		)
	}

	private fun inventoryModelScale() =
		(inventoryScale * MODEL_BASE_SCALE * mc.window.scaleFactor) / LambdaGui.density(IntSize(mc.window.framebufferWidth, mc.window.framebufferHeight))

	private fun look() =
		Look(
			textSize,
			itemSize,
			textSpacing,
			health,
			healthDecimals,
			ping,
			gear,
			mainItem,
			offhandItem,
			itemName,
			itemNameScale,
			droppedItemStack,
			enchantments,
			armorSpacing,
			armorOffset,
			durabilityMode,
			background,
			backgroundColor,
			backgroundPadding
		)

	@JvmStatic
	fun shouldRenderNametag(entity: Entity) =
		(entity !== mc.player || mc.gameRenderer.camera.isThirdPerson) &&
				entitySelectionSettings.isSelected(entity) && (entity !is LivingEntity || entity.isAlive)

	@Suppress("unused")
	private enum class DurabilityMode(val text: Boolean, val bar: Boolean) {
		None(false, false),
		Text(true, false),
		Bar(false, true),
		Both(true, true)
	}

	private data class EnchantLabel(val text: String, val curse: Boolean)

	private data class Look(
		val textSize: Float,
		val itemSize: Float,
		val textSpacing: Int,
		val health: Boolean,
		val healthDecimals: Int,
		val ping: Boolean,
		val gear: Boolean,
		val mainItem: Boolean,
		val offhandItem: Boolean,
		val itemName: Boolean,
		val itemNameScale: Float,
		val droppedItemStack: Boolean,
		val enchantments: Boolean,
		val armorSpacing: Float,
		val armorOffset: Float,
		val durabilityMode: DurabilityMode,
		val background: Boolean,
		val backgroundColor: Color,
		val backgroundPadding: Float
	)
}
