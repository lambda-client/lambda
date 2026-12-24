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

package com.lambda.config.blocks

import com.lambda.Lambda.mc
import net.minecraft.util.math.Vec3d
import java.awt.Color
import kotlin.math.pow

interface NametagConfig {
	val textSize: Float
	val itemSize: Float
	val yOffset: Double
	val textSpacing: Int
	val distanceScaling: Boolean
	val scalingAmount: Float
	val health: Boolean
	val healthDecimals: Int
	val ping: Boolean
	val gear: Boolean
	val mainItem: Boolean
	val offhandItem: Boolean
	val enchantments: Boolean
	val itemName: Boolean
	val itemNameScale: Float
	val armorOffset: Float
	val armorSpacing: Float
	val durabilityMode: DurabilityMode

	val friendTextConfig: TextConfig
	val otherTextConfig: TextConfig

	val background: Boolean
	val backgroundColor: Color
	val backgroundPadding: Float

	fun look() =
		NametagLook(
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
			enchantments,
			armorSpacing,
			armorOffset,
			durabilityMode,
			background,
			backgroundColor,
			backgroundPadding
		)

	fun scaleAt(pos: Vec3d) =
		if (distanceScaling) {
			mc.gameRenderer.camera.pos
				.distanceTo(pos)
				.coerceAtLeast(1.0)
				.pow(-scalingAmount.toDouble()).toFloat()
		} else 1f

	@Suppress("unused")
	enum class DurabilityMode(val text: Boolean, val bar: Boolean) {
		None(false, false),
		Text(true, false),
		Bar(false, true),
		Both(true, true)
	}
}

data class NametagLook(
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
	val enchantments: Boolean,
	val armorSpacing: Float,
	val armorOffset: Float,
	val durabilityMode: NametagConfig.DurabilityMode,
	val background: Boolean,
	val backgroundColor: Color,
	val backgroundPadding: Float
)
