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

package com.lambda.pathing.goal

import com.lambda.context.SafeContext
import com.lambda.pathing.core.Stance
import com.lambda.pathing.find.AccessStances.liveView
import com.lambda.pathing.world.Footing
import net.minecraft.util.math.BlockPos
import kotlin.math.abs

internal object ColumnStances {
	fun SafeContext.loaded(x: Int, z: Int): Boolean = world.chunkManager.isChunkLoaded(x shr 4, z shr 4)

	fun SafeContext.heights(x: Int, z: Int): List<Int> {
		if (!loaded(x, z)) return emptyList()
		val bottom = world.bottomY
		val top = bottom + world.height - 1
		val middle = BlockPos(x, (bottom + top) / 2, z)
		val view = liveView(middle, COLUMN_REACH, middle.y - bottom, top - middle.y)
		return (bottom + 1..top).filter { Footing.standsAt(view, Stance(x, it, z)) }
	}

	fun SafeContext.nearest(x: Int, z: Int, preferY: Int): Stance? =
		heights(x, z).minByOrNull { abs(it - preferY) }?.let { Stance(x, it, z) }

	private const val COLUMN_REACH = 1
}
