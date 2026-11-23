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

package com.lambda.pathing.coarse.field

import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.movement.SteeringField
import com.lambda.pathing.world.CoarseVoxelView

interface ValueField : SteeringField {
	val view: CoarseVoxelView

	fun invalidate()
	fun lowerBound(stance: Stance): Double
	override fun guide(stance: Stance): Double
	fun guide(stance: Stance, speed: SpeedClass): Double
	override fun isMapped(stance: Stance): Boolean
	fun isStance(stance: Stance): Boolean
	fun steps(stance: Stance, count: Int, marginTicks: Double = Double.MAX_VALUE): List<CoarseEdge>

	fun reachesGoal(chain: List<Stance>): Boolean

	fun edge(from: Stance, to: Stance): CoarseEdge? = null

	fun replanned(edge: CoarseEdge, view: CoarseVoxelView, touched: Set<VoxelPos>): CoarseEdge? = edge

	fun sweep(edge: CoarseEdge): List<VoxelPos> = emptyList()

	fun obstruct(cells: LongArray) {}
}

class SwitchableValueField(initial: CoarseValueField) : ValueField {
	private var obstacles: LongArray? = null

	@Volatile
	var current: CoarseValueField = initial
		set(value) {
			field = value
			obstacles?.let(value::obstruct)
		}

	override val view: CoarseVoxelView get() = current.view

	override fun invalidate() = current.invalidate()
	override fun lowerBound(stance: Stance): Double = current.lowerBound(stance)
	override fun guide(stance: Stance): Double = current.guide(stance)
	override fun guide(stance: Stance, speed: SpeedClass): Double = current.guide(stance, speed)
	override fun isMapped(stance: Stance): Boolean = current.isMapped(stance)
	override fun isStance(stance: Stance): Boolean = current.isStance(stance)
	override fun steps(stance: Stance, count: Int, marginTicks: Double): List<CoarseEdge> =
		current.steps(stance, count, marginTicks)

	override fun chain(stance: Stance, firstStep: Stance?, length: Int): List<Stance> =
		current.chain(stance, firstStep, length)

	override fun reachesGoal(chain: List<Stance>): Boolean = current.reachesGoal(chain)

	override fun edge(from: Stance, to: Stance): CoarseEdge? = current.edge(from, to)

	override fun replanned(edge: CoarseEdge, view: CoarseVoxelView, touched: Set<VoxelPos>): CoarseEdge? = current.replanned(edge, view, touched)

	override fun sweep(edge: CoarseEdge): List<VoxelPos> = current.sweep(edge)

	override fun obstruct(cells: LongArray) {
		obstacles = cells
		current.obstruct(cells)
	}
}
