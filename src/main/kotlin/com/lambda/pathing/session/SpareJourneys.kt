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

package com.lambda.pathing.session

import com.lambda.pathing.core.Stance
import com.lambda.pathing.planning.PlanningJourney
import net.minecraft.util.math.BlockPos
import net.minecraft.world.chunk.ChunkSection

internal class SpareJourneys {
	private var parked: PlanningJourney? = null
	private var parkedAt = 0L
	private var warm: PlanningJourney? = null

	val warmGoal: Stance? get() = warm?.goal

	fun park(journey: PlanningJourney) {
		parked?.cancel()
		parked = journey
		parkedAt = System.currentTimeMillis()
	}

	fun takeParked(): PlanningJourney? {
		expire()
		return parked.also { parked = null }
	}

	fun warm(journey: PlanningJourney) {
		warm?.cancel()
		warm = journey
	}

	fun takeWarm(goal: Stance): PlanningJourney? = warm?.takeIf { it.goal == goal }?.also { warm = null }

	fun dropWarm() {
		warm?.cancel()
		warm = null
	}

	fun dropParked() {
		parked?.cancel()
		parked = null
	}

	fun expire() {
		if (parked != null && System.currentTimeMillis() - parkedAt > PARKED_MILLIS) dropParked()
	}

	fun advanceWarm() {
		warm?.world?.advance()
	}

	fun onBlockChanged(pos: BlockPos) {
		parked?.world?.onBlockChanged(pos)
		warm?.world?.onBlockChanged(pos)
	}

	fun onChunkLoaded(x: Int, z: Int) {
		parked?.world?.onChunkLoaded(x, z)
		warm?.world?.onChunkLoaded(x, z)
	}

	fun onChunkUnloaded(x: Int, z: Int, sections: Array<ChunkSection>?) {
		parked?.world?.onChunkUnloaded(x, z, sections)
		warm?.world?.onChunkUnloaded(x, z, sections)
	}

	private companion object {
		const val PARKED_MILLIS = 30_000L
	}
}
