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

package com.lambda.pathing.movement.families.fall

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CompletionContext
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.DecisionPrice
import com.lambda.pathing.movement.Movement
import com.lambda.pathing.movement.MovementContext
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.movement.TemplateSpec
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.movement.families.water.DiveDecision
import com.lambda.pathing.movement.families.water.SwimDecision
import com.lambda.pathing.movement.launch.FallReach
import com.lambda.pathing.movement.launch.LaunchMode
import com.lambda.pathing.movement.launch.LaunchSolution
import com.lambda.pathing.movement.launch.LaunchSolver
import com.lambda.pathing.movement.launch.landingRisk
import com.lambda.pathing.movement.launch.reachableEntrySpeed
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.WaterCells
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

object FallMovement : Movement {
	override val id = MovementId.FALL

	override fun templates(context: MovementContext): List<TemplateSpec> = emptyList()

	override val scans: Boolean get() = true

	override val inMedium: Boolean get() = true

	override fun decisions(context: DecisionContext): List<TrajectoryDecision> {
		val edge = context.edge
		val view = context.view
		val from = edge.from
		val to = edge.to
		if (view.medium(from.x, from.y, from.z) == Medium.WATER) {
			if (to.x != from.x || to.z != from.z) {
				val movement = if (view.medium(to.x, to.y, to.z) == Medium.WATER) MovementId.ENTER_WATER else MovementId.EXIT_WATER
				return context.constraints.waterSprintModes.map { SwimDecision(to, it, movement) }
			}
			return listOf(DiveDecision(to, surface = !WaterCells.submerged(view, to.x, to.y, to.z), aim = to, reach = from.y - to.y))
		}
		val water = view.medium(to.x, to.y, to.z) == Medium.WATER
		val launch = from.y + view.surfaceOffset(from.x, from.y - 1, from.z)
		val contact = water && WaterCells.sideEntry(view, from.y, to)
		val window = if (contact) centreWindow(from, to) ?: return emptyList() else null
		val landing = when {
			contact -> to.y - CONTACT_FEET
			water -> to.y + 1.0
			else -> to.y + view.surfaceOffset(to.x, to.y - 1, to.z)
		}
		val rise = landing - launch
		val cells = if (water) waterCells(context) else 0
		val modes = LaunchMode.entries.filter { it.sprint in context.constraints.sprintModes }
		val entry = reachableEntrySpeed(context)
		val swimOn = water && openWaterBeyond(context)
		val falls = LaunchSolver.solve(
			from, to,
			modes = modes,
			maxEntrySpeed = { entry },
			preferredEntrySpeed = { entry },
			rise = rise,
			landingRange = window,
			maxTicks = FallReach.MAX_FALL_TICKS,
			partialHold = true,
			exact = false,
		).map { solution ->
			val plunge = if (!water) null else FallReach.flight(solution.jumps, -rise)?.let { FallReach.plunge(it.impactSpeed, cells) }
			FallDecision(to, solution, water, plunge?.depth ?: 0.0, plunge?.ticks ?: 0, swimOn = swimOn, contact = contact)
		}
		if (!water || falls.isNotEmpty()) return falls
		return context.constraints.waterSprintModes.map { SwimDecision(to, it, MovementId.ENTER_WATER) }
	}

	private fun centreWindow(from: Stance, to: Stance): ClosedFloatingPointRange<Double>? {
		val spanX = (to.x - from.x).toDouble()
		val spanZ = (to.z - from.z).toDouble()
		val length = hypot(spanX, spanZ)
		if (length == 0.0) return null
		var near = Double.NEGATIVE_INFINITY
		var far = Double.POSITIVE_INFINITY
		for ((unit, cell) in listOf(spanX / length to spanX, spanZ / length to spanZ)) {
			if (abs(unit) < AXIS_EPSILON) {
				if (cell != 0.0) return null
				continue
			}
			val first = (cell - 0.5) / unit
			val second = (cell + 0.5) / unit
			near = maxOf(near, minOf(first, second))
			far = minOf(far, maxOf(first, second))
		}
		return if (far > near) near..far else null
	}

	private fun openWaterBeyond(context: DecisionContext): Boolean {
		val from = context.edge.from
		val to = context.edge.to
		val length = hypot((to.x - from.x).toDouble(), (to.z - from.z).toDouble())
		if (length == 0.0) return false
		val x = floor(to.x + 0.5 + (to.x - from.x) / length).toInt()
		val z = floor(to.z + 0.5 + (to.z - from.z) / length).toInt()
		return context.view.medium(x, to.y, z) == Medium.WATER
	}

	private fun waterCells(context: DecisionContext): Int {
		val to = context.edge.to
		var cells = 0
		while (cells < FallReach.MAX_WATER_CELLS && context.view.medium(to.x, to.y - cells, to.z) == Medium.WATER) cells++
		return cells
	}

	override fun price(decision: TrajectoryDecision, context: DecisionContext): DecisionPrice {
		val fall = decision as FallDecision
		return DecisionPrice(difficulty = if (fall.water) 0.0 else context.landingRisk(fall.solution))
	}

	override fun program(context: ProgramContext): ControlProgram =
		FallProgram(context.decision as FallDecision, context)

	override fun completed(context: CompletionContext): Boolean {
		if (!context.airborne) return false
		val fall = context.decision as FallDecision
		val step = fall.step
		if (abs(context.stance.x - step.x) > LANDING_SLACK || abs(context.stance.z - step.z) > LANDING_SLACK) return false
		if (!fall.water) return context.stance.y == step.y && context.observed.onGround
		if (fall.contact) return context.observed.touchingWater && context.stance.y == step.y && context.view?.medium(context.stance.x, context.stance.y, context.stance.z).let { it == null || it == Medium.WATER }
		return context.observed.touchingWater && context.stance.y <= step.y && context.stance.y >= step.y - ceil(fall.plunge).toInt()
	}

	override fun descentAllowance(decision: TrajectoryDecision): Double {
		val fall = decision as FallDecision
		return if (fall.water) fall.plunge + PLUNGE_MARGIN else 0.0
	}

	override fun transitionFrames(decision: TrajectoryDecision): Int {
		val fall = decision as FallDecision
		return fall.solution.airTicks + fall.plungeTicks + APPROACH_FRAMES
	}

	const val MIN_DROP = SimpleMoveOptions.FULL_WALK_OFF_DEPTH + 1

	private const val LANDING_SLACK = 1

	private const val PLUNGE_MARGIN = 1.0

	private const val APPROACH_FRAMES = 30

	private const val CONTACT_FEET = 0.9

	private const val AXIS_EPSILON = 1e-9
}

data class FallDecision(
	override val step: Stance,
	val solution: LaunchSolution,
	val water: Boolean,
	val plunge: Double,
	val plungeTicks: Int,
	override val movement: MovementId = MovementId.FALL,
	val swimOn: Boolean = false,
	val contact: Boolean = false,
) : TrajectoryDecision {
	override val leavesGround: Boolean get() = true

	override val entersWater: Boolean get() = water
}
