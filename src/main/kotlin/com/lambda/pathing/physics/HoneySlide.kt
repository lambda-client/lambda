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

import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.MathHelper
import kotlin.math.abs

fun SimulationEnvironment.besideHoney(state: MovementSimulationState): Boolean {
	if (state.onGround) return false
	val box = state.boundingBox.contract(Vanilla.BUBBLE_CONTRACTION.toDouble())
	val x0 = MathHelper.floor(box.minX)
	val y0 = MathHelper.floor(box.minY)
	val z0 = MathHelper.floor(box.minZ)
	val x1 = MathHelper.floor(box.maxX)
	val y1 = MathHelper.floor(box.maxY)
	val z1 = MathHelper.floor(box.maxZ)
	if (!mayContainHoney(x0, y0, z0, x1, y1, z1)) return false
	val reach = Vanilla.HONEY_SIDE_REACH + (box.lengthX + 2 * Vanilla.BUBBLE_CONTRACTION) / 2.0
	val cell = BlockPos.Mutable()
	for (y in y0..y1) for (x in x0..x1) for (z in z0..z1) {
		if (state.position.y > y + Vanilla.HONEY_SLIDE_TOP - Vanilla.HONEY_SLIDE_EPSILON) continue
		if (abs(x + 0.5 - state.position.x) + Vanilla.HONEY_SLIDE_EPSILON <= reach && abs(z + 0.5 - state.position.z) + Vanilla.HONEY_SLIDE_EPSILON <= reach) continue
		if (honey(cell.set(x, y, z))) return true
	}
	return false
}
