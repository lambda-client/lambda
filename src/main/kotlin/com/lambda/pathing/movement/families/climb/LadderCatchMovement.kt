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

package com.lambda.pathing.movement.families.climb

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.movement.CellCondition
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.CellPredicate
import com.lambda.pathing.movement.CompletionContext
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.MotionTemplate
import com.lambda.pathing.movement.Movement
import com.lambda.pathing.movement.MovementContext
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.StanceRules
import com.lambda.pathing.movement.TemplateSpec
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.movement.control.SegmentFollowerProgram
import com.lambda.pathing.movement.families.jump.LaunchDecision
import com.lambda.pathing.movement.launch.AirPlan
import com.lambda.pathing.movement.launch.LaunchSolution
import com.lambda.pathing.movement.launch.LaunchSolver
import com.lambda.pathing.movement.launch.nominalLaunchFrame
import com.lambda.pathing.movement.launch.reachableEntrySpeed
import kotlin.math.abs
import kotlin.math.hypot

object LadderCatchMovement : Movement {
	override val id = MovementId.LADDER_CATCH

	override fun templates(context: MovementContext): List<TemplateSpec> = buildList {
		val options = context.options
		if (!options.allowClimbing) return@buildList
		val span = maxOf(options.maxJumpSpan, MIN_SPAN)
		for (dx in -span..span) {
			for (dz in -span..span) {
				if (dx == 0 && dz == 0) continue
				if (dx != 0 && dz != 0 && !options.allowDiagonal) continue
				if (abs(dx) != abs(dz) && dx != 0 && dz != 0 && !options.allowOffAxisJumps) continue
				val gap = hypot((abs(dx) - 1).toDouble(), (abs(dz) - 1).toDouble())
				for (rise in MIN_RISE..MAX_RISE) {
					if (maxOf(abs(dx), abs(dz)) < if (rise >= 1) MIN_RISING_SPAN else MIN_SPAN) continue
					if (gap > catchGap(rise, options.allowDeepDropJumps) + REACH_EPSILON) continue
					val cost = context.costs.jumpCandidateCost(maxOf(hypot(dx.toDouble(), dz.toDouble()), CoarseMoveRates.MIN_JUMP_DISTANCE), rise) ?: continue
					add(
						TemplateSpec(
							dx = dx,
							dy = rise,
							dz = dz,
							movement = id,
							cost = cost,
							conditions = listOf(
								CellCondition(dx, rise, dz, CellPredicate.CLIMBABLE),
								CellCondition(dx, rise + 1, dz, CellPredicate.CENTER_HEAD),
							) + StanceRules.targetCorner(dx, maxOf(0, rise), dz, hop = true),
							departure = CellPredicate.LAUNCHABLE,
							arc = MotionTemplate.ArcSpec(),
						)
					)
				}
			}
		}
	}

	override fun decisions(context: DecisionContext): List<TrajectoryDecision> {
		val edge = context.edge
		val reachable = reachableEntrySpeed(context)

		val catches = LaunchSolver.solve(
			edge.from, edge.to,
			maxEntrySpeed = { reachable },
			catch = true,
		)

		val solutions = (listOfNotNull(catches.firstOrNull(), edge.launch) + catches.drop(1))
			.distinctBy { it.mode to it.launchOffset }
			.filter { context.constraints.sprintModes.contains(it.sprint) }

		return solutions.flatMap { solution ->
			delays(context, solution).map { delay ->
				LaunchDecision(edge.to, delay, solution, movement = id)
			}
		}
	}

	private fun delays(context: DecisionContext, solution: LaunchSolution): List<Int> {
		val nominal = nominalLaunchFrame(context, solution)
		if (nominal == 0) return listOf(0, 1, 2)
		return listOf(nominal, nominal - 1, nominal + 1)
	}

	override fun program(context: ProgramContext): ControlProgram {
		val decision = context.decision as LaunchDecision
		val airPlan = AirPlan.toward(context.body.stance, decision.step, decision.solution, lateralOffset = 0.0)

		return SegmentFollowerProgram(
			nodes = context.nodes,
			sprint = decision.solution.sprint,
			lookAheadNodes = 1,
			launch = context.launch,
			turning = context.constraints.turning,
			easeTurns = context.body.speed <= MotionConstraints.STOPPED_SPEED,
			airPlan = airPlan,
			holdJumpInFlight = true,
		)
	}

	override fun completed(context: CompletionContext): Boolean =
		context.launch?.hasFired != false && context.stance == context.decision.step

	override val inMedium: Boolean get() = true

	override fun descentAllowance(decision: TrajectoryDecision): Double = 1.0

	private fun catchGap(rise: Int, deepDrops: Boolean): Double = when {
		rise >= 1 -> RISING_CATCH_GAP_BLOCKS
		rise < 0 && deepDrops -> DROPPING_CATCH_GAP_BLOCKS
		else -> LEVEL_CATCH_GAP_BLOCKS
	}

	private const val MIN_SPAN = 2

	private const val MIN_RISING_SPAN = 1

	private const val REACH_EPSILON = 1e-9

	private val RISING_CATCH_GAP_BLOCKS = hypot(2.0, 2.0)

	private val LEVEL_CATCH_GAP_BLOCKS = hypot(3.0, 1.0)

	private val DROPPING_CATCH_GAP_BLOCKS = hypot(3.0, 3.0)

	private const val MIN_RISE = -2

	private const val MAX_RISE = 1
}
