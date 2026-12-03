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

package com.lambda.pathing.physics

import com.lambda.interaction.manager.managers.rotating.Rotation
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d

data class MovementSimulationInput(
	val forward: Double = 0.0,
	val strafe: Double = 0.0,
	val jump: Boolean = false,
	val sneak: Boolean = false,
	val sprint: Boolean = false,
	val useItemSlowdown: Boolean = false,
	val rotation: Rotation? = null,
	val use: BlockUse? = null,
	val steering: Rotation? = null,
) {
	override fun toString(): String =
		"MovementSimulationInput(forward=$forward, strafe=$strafe, jump=$jump, sneak=$sneak, sprint=$sprint, " +
				"useItemSlowdown=$useItemSlowdown, rotation=$rotation" + (use?.let { ", use=$it" } ?: "") + ")"
}

data class BlockUse(val pos: BlockPos, val side: Direction, val hit: Vec3d, val open: Boolean)
