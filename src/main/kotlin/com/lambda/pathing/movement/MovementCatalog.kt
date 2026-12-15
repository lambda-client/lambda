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

package com.lambda.pathing.movement

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.movement.families.bounce.SlimeBounceMovement
import com.lambda.pathing.movement.families.climb.ClimbMovement
import com.lambda.pathing.movement.families.climb.LadderCatchMovement
import com.lambda.pathing.movement.families.fall.DropMovement
import com.lambda.pathing.movement.families.fall.FallMovement
import com.lambda.pathing.movement.families.honey.HoneySlideMovement
import com.lambda.pathing.movement.families.jump.JumpMovement
import com.lambda.pathing.movement.families.neo.NeoMovement
import com.lambda.pathing.movement.families.walk.WalkMovement
import com.lambda.pathing.movement.families.water.DiveMovement
import com.lambda.pathing.movement.families.water.SwimMovement
import com.lambda.pathing.physics.Exhaustion
import kotlin.math.hypot
import kotlin.math.sqrt

class MovementCatalog private constructor(
	val movements: List<Movement>,
	val templates: List<MotionTemplate>,
	private val byId: Map<MovementId, Movement>,
	val options: SimpleMoveOptions,
) {
	operator fun get(id: MovementId): Movement? = byId[id]

	fun supports(id: MovementId): Boolean = id in byId

	companion object {

		val REGISTERED: List<Movement> = listOf(
			WalkMovement,
			JumpMovement,
			NeoMovement,
			DropMovement,
			ClimbMovement,
			LadderCatchMovement,
			SwimMovement,
			DiveMovement,
			SlimeBounceMovement,
			FallMovement,
			HoneySlideMovement,
		)

		fun build(
			costs: CoarseMoveCosts,
			options: SimpleMoveOptions,
			movements: List<Movement> = REGISTERED,
		): MovementCatalog {
			val context = MovementContext(options, costs)
			val owners = LinkedHashMap<MovementId, Movement>()
			val specs = ArrayList<TemplateSpec>()

			val active = movements.filter { movement ->
				val contributed = movement.templates(context)
				if (contributed.isEmpty() && !movement.scans) return@filter false
				owners[movement.id] = movement
				contributed.forEach { owners.putIfAbsent(it.movement, movement) }
				specs += contributed
				true
			}
			val templates = specs.mapNotNull { it.walking(options.allowSprint, options.sprintIfNeeded)?.priced(options) }.mapIndexed { index, spec -> spec.toTemplate(MotionTemplateId(index)) }
			return MovementCatalog(active, templates, owners, options)
		}
	}
}

private fun TemplateSpec.walking(sprints: Boolean, ifNeeded: Boolean): TemplateSpec? {
	val arc = arc ?: return this
	if (sprints) return this
	val modes = arc.modes.filterNot { it.sprint }
	val reserve = if (ifNeeded && movement in JUMPING && arc.bounceDrop == null) arc.modes.filter { it.sprint } else emptyList()
	return if (modes.isNotEmpty()) copy(arc = arc.copy(modes = modes, reserve = reserve)) else if (reserve.isNotEmpty()) this else null
}

private val JUMPING = setOf(MovementId.JUMP, MovementId.STEP_UP, MovementId.LADDER_CATCH, MovementId.NEO)

private val GROUND = setOf(MovementId.WALK, MovementId.STEP_UP, MovementId.WALK_OFF, MovementId.DROP)

private fun TemplateSpec.priced(options: SimpleMoveOptions): TemplateSpec {
	if (options.foodTicks <= 0.0) return this
	val sprinting = arc?.modes?.let { modes -> modes.isNotEmpty() && modes.all { it.sprint } } ?: options.allowSprint
	val ground = if (options.allowSprint && movement in GROUND || sprinting && !options.allowSprint) Exhaustion.SPRINT_PER_BLOCK * hypot(dx.toDouble(), dz.toDouble()) else 0.0
	val jumps = when {
		arc?.bounceDrop != null -> arc.bounces + if (arc.modes.all { it.jumps }) 1 else 0
		movement in JUMPING -> 1
		else -> 0
	}
	val water = if (movement in MovementId.AQUATIC) Exhaustion.WATER_PER_BLOCK * sqrt((dx * dx + dy * dy + dz * dz).toDouble()) else 0.0
	val spent = ground + jumps * Exhaustion.jump(sprinting) + water
	val reserveTicks = if (arc?.reserve?.isNotEmpty() == true) options.foodTicks * (Exhaustion.SPRINT_JUMP - Exhaustion.WALK_JUMP + Exhaustion.SPRINT_PER_BLOCK * hypot(dx.toDouble(), dz.toDouble())) else 0.0
	if (spent <= 0.0) return this
	val jumpFood = if (arc == null && movement == MovementId.STEP_UP) options.foodTicks * jumps * Exhaustion.jump(sprinting) else 0.0
	return copy(arc = arc?.copy(reserveTicks = reserveTicks), jumpFoodTicks = jumpFood, cost = cost + options.foodTicks * spent, strideCost = strideCost?.plus(options.foodTicks * (ground + water)), heuristicTicks = heuristicTicks ?: minOf(cost, strideCost ?: cost))
}
