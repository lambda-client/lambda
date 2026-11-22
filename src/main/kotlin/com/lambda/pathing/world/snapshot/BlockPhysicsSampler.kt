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

package com.lambda.pathing.world.snapshot

import net.minecraft.util.math.BlockPos
import net.minecraft.world.BlockView

class BlockPhysicsSampler(private val view: BlockView, hazards: HazardRules = HazardRules.AVOID_ALL) {
	private val table = BlockPhysicsTable.of(hazards)
	private val mutablePos = BlockPos.Mutable()

	fun physicsAt(x: Int, y: Int, z: Int): SnapshotBlockPhysics {
		val pos = mutablePos.set(x, y, z)
		return table.physics(view.getBlockState(pos), view, pos)
	}
}
