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

package com.lambda.pathing.search.plan

import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.coarse.field.CoarseValueField
import com.lambda.pathing.coarse.field.SwitchableValueField
import com.lambda.pathing.core.Stance
import com.lambda.pathing.search.refine.SpineStep

internal class PlanLeg(val route: CoarseRoutePlan, val field: CoarseValueField)

internal class Spine(val steps: List<SpineStep>, val legs: List<PlanLeg>)

internal class FixedLegs(private val legs: List<PlanLeg>, private var current: Int, private val field: SwitchableValueField) : LegSource {
	override fun hasNext(): Boolean = current + 1 < legs.size

	override fun handoff(touched: Stance): CoarseRoutePlan? {
		if (!hasNext()) return null
		current++
		field.current = legs[current].field
		return legs[current].route
	}

	override fun rewind(): CoarseRoutePlan {
		current--
		field.current = legs[current].field
		return legs[current].route
	}
}

interface LegSource {
	fun hasNext(): Boolean

	fun handoff(touched: Stance): CoarseRoutePlan?

	fun defers(touched: Stance): Boolean = false

	fun rewind(): CoarseRoutePlan

	val finalGoal: Stance? get() = null
}

data class LegTouch(val frame: Int, val waypoint: Stance)
