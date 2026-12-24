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

package com.lambda.gui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lambda.Lambda.mc
import com.lambda.config.blocks.NametagConfig
import com.lambda.config.blocks.NametagLook
import com.lambda.graphics.mc.builder.SDFStyle
import com.lambda.graphics.mc.renderer.RendererUtils.worldToScreenNormalized
import com.lambda.gui.core.observe
import com.lambda.gui.core.observeStacks
import com.lambda.gui.theme.Type
import com.lambda.interaction.handler.handlers.FriendHandler.isFriend
import com.lambda.util.FormattingUtils.format
import com.lambda.util.extension.fullHealth
import com.lambda.util.extension.maxFullHealth
import com.lambda.util.math.lerp
import com.lambda.util.math.toCompose
import net.minecraft.entity.Entity
import net.minecraft.entity.EquipmentSlot
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.item.ItemStack
import net.minecraft.registry.tag.EnchantmentTags
import net.minecraft.util.math.Vec3d
import java.awt.Color

private const val LINE_HEIGHT = 1.25f
private const val DURABILITY_SCALE = 0.6f
private const val ENCHANTMENT_SCALE = 0.5f
private const val SHORT_NAME_LENGTH = 4
private const val MAX_PING = 500.0
private const val SHADOW_REACH = 1.6f
private val SKIPPED_WORDS = setOf("of", "the")
private val VISIBLE = -0.25f..1.25f
private val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)

interface NametagSubject {
	val name: String
	val friend: Boolean
	val health: Double?
	val maxHealth: Double
	val latency: Int?
	val mainHand: ItemStack
	val offHand: ItemStack
	val armor: List<ItemStack>
}

class EntityNametagSubject(private val entity: Entity) : NametagSubject {
	override val name get() = entity.displayName?.string.orEmpty()
	override val friend get() = entity is PlayerEntity && entity.isFriend
	override val health get() = (entity as? LivingEntity)?.fullHealth
	override val maxHealth get() = (entity as? LivingEntity)?.maxFullHealth ?: 0.0
	override val latency get() = (entity as? PlayerEntity)?.let { mc.networkHandler?.getPlayerListEntry(it.uuid)?.latency }
	override val mainHand: ItemStack get() = (entity as? LivingEntity)?.mainHandStack ?: ItemStack.EMPTY
	override val offHand: ItemStack get() = (entity as? LivingEntity)?.offHandStack ?: ItemStack.EMPTY
	override val armor
		get() =
			(entity as? LivingEntity)
				?.let { living -> ARMOR_SLOTS.map { living.getEquippedStack(it) } }
				.orEmpty()
}

fun nametagAnchor(pos: Vec3d): Offset? {
	val normalized = worldToScreenNormalized(pos) ?: return null
	if (normalized.x !in VISIBLE || normalized.y !in VISIBLE) return null
	return Offset(normalized.x * mc.window.framebufferWidth, (1f - normalized.y) * mc.window.framebufferHeight)
}

@Composable
fun Nametag(
	subject: NametagSubject,
	config: NametagConfig,
	look: NametagLook,
	scale: () -> Float = { 1f },
	above: @Composable (SDFStyle) -> Unit = {},
	below: @Composable (SDFStyle) -> Unit = {},
	place: () -> Offset?
) {
	val anchor = observe(read = place)
	val factor = observe(read = scale)
	val name by observe { subject.name }
	val textLook by observe {
		val text =
			if (subject.friend) config.friendTextConfig
			else config.otherTextConfig
		text.getSDFStyle()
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
				scaleX = factor.value
				scaleY = factor.value
				translationX = (at?.x ?: 0f) - (this.size.width * 0.5f)
				translationY = (at?.y ?: 0f) - this.size.height
			},
		horizontalAlignment = Alignment.CenterHorizontally
	) {
		if (look.gear) Gear(subject, look, textLook)
		above(textLook)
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
				NametagText(name, textLook, size)
				if (look.health) Health(subject, look, textLook)
				if (look.ping) Ping(subject, textLook, size)
			}
			if (look.itemName) HeldName(subject, look, textLook)
			below(textLook)
		}
	}
}

@Composable
fun NametagItem(stack: ItemStack, look: NametagLook, textLook: SDFStyle) {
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
			NametagText(
				enchant.text,
				textLook,
				look.textSize.sp * ENCHANTMENT_SCALE,
				if (enchant.curse) Color.RED
				else textLook.color
			)
		}
		if (look.durabilityMode.text) {
			val shown = remaining
			NametagText(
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
fun NametagText(text: String, look: SDFStyle, size: TextUnit, color: Color = look.color) {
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

@Composable
private fun Health(subject: NametagSubject, look: NametagLook, textLook: SDFStyle) {
	val health by observe { subject.health }
	val maxHealth by observe { subject.maxHealth }
	val shown = health ?: return
	NametagText(shown.format(precision = look.healthDecimals), textLook, look.textSize.sp, lerp(shown / maxHealth, Color.RED, Color.GREEN).brighter())
}

@Composable
private fun Ping(subject: NametagSubject, textLook: SDFStyle, size: TextUnit) {
	val latency by observe { subject.latency }
	val shown = latency ?: return
	NametagText("[$shown]", textLook, size, lerp(shown / MAX_PING, Color.GREEN, Color.RED).brighter())
}

@Composable
private fun HeldName(subject: NametagSubject, look: NametagLook, textLook: SDFStyle) {
	val held by observe {
		subject.mainHand.takeUnless { it.isEmpty }?.name?.string
	}
	NametagText(held ?: return, textLook, look.textSize.sp * look.itemNameScale)
}

@Composable
private fun Gear(subject: NametagSubject, look: NametagLook, textLook: SDFStyle) {
	val stacks by
		observeStacks {
			buildList {
				if (look.mainItem) add(subject.mainHand)
				addAll(subject.armor)
				if (look.offhandItem) add(subject.offHand)
			}.filterNot { it.isEmpty }
		}
	if (stacks.isEmpty()) return
	Row(
		modifier = Modifier.offset(y = -look.armorOffset.dp),
		horizontalArrangement = Arrangement.spacedBy(look.armorSpacing.dp),
		verticalAlignment = Alignment.Bottom
	) {
		stacks.forEach { NametagItem(it, look, textLook) }
	}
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

private data class EnchantLabel(val text: String, val curse: Boolean)
