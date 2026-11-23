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

package com.lambda.pathing.movement.families.bounce

import com.lambda.pathing.core.DEGENERATE_LENGTH
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.Via
import com.lambda.pathing.movement.CellPredicate
import com.lambda.pathing.movement.CompletionContext
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.MotionTemplate
import com.lambda.pathing.movement.Movement
import com.lambda.pathing.movement.MovementContext
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.StanceRules
import com.lambda.pathing.movement.TemplateSpec
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.movement.launch.BallisticProfile
import com.lambda.pathing.movement.launch.BounceSolution
import com.lambda.pathing.movement.launch.BounceSolver
import com.lambda.pathing.physics.Vanilla
import kotlin.math.abs
import kotlin.math.hypot

object SlimeBounceMovement : Movement {
	override val id = MovementId.BOUNCE

	override fun templates(context: MovementContext): List<TemplateSpec> = buildList {
		val options = context.options
		if (!options.allowSlimeBounces) return@buildList

		for (drop in MIN_DROP..minOf(options.maxBounceDrop, TEMPLATE_MAX_DROP)) {
			for (rise in -(drop - 1)..MAX_RISE) {
				val ledge = if (BounceSolver.reach(drop, rise) != null) 0.0 else LOWEST_LEDGE_DEPTH
				val window = BounceSolver.reach(drop, rise, ledgeDepth = ledge) ?: continue

				for ((dx, dz) in StanceRules.CARDINALS + StanceRules.DIAGONALS) {
					val perStep = hypot(dx.toDouble(), dz.toDouble())
					for (span in 1..MAX_SPAN) {
						val distance = span * perStep
						if (distance !in window) continue
						spec(span * dx, span * dz, drop, rise, context, ledgeDepth = ledge)?.let(::add)
					}
				}
			}
		}
		for (drop in MIN_DROP..minOf(options.maxBounceDrop, TEMPLATE_MAX_DROP)) {
			for (rise in -(drop - 1)..MAX_RISE) {
				val window = BounceSolver.reach(drop, rise, DOUBLE_BOUNCES) ?: continue
				for ((dx, dz) in StanceRules.CARDINALS + StanceRules.DIAGONALS) {
					val perStep = hypot(dx.toDouble(), dz.toDouble())
					for (span in 1..MAX_DOUBLE_SPAN) {
						if (span * perStep in window) spec(span * dx, span * dz, drop, rise, context, DOUBLE_BOUNCES)?.let(::add)
					}
				}
			}
		}
		if (!options.allowOffAxisJumps) return@buildList
		for (drop in MIN_DROP..minOf(options.maxBounceDrop, TEMPLATE_MAX_DROP)) {
			for (rise in -(drop - 1)..MAX_RISE) {
				val ledge = if (BounceSolver.reach(drop, rise) != null) 0.0 else LOWEST_LEDGE_DEPTH
				val window = BounceSolver.reach(drop, rise, ledgeDepth = ledge) ?: continue
				for (dx in -MAX_SPAN..MAX_SPAN) for (dz in -MAX_SPAN..MAX_SPAN) {
					if (dx == 0 || dz == 0 || abs(dx) == abs(dz)) continue
					if (hypot(dx.toDouble(), dz.toDouble()) !in window) continue
					spec(dx, dz, drop, rise, context, ledgeDepth = ledge)?.let(::add)
				}
			}
		}
	}

	private fun spec(
		dx: Int,
		dz: Int,
		drop: Int,
		rise: Int,
		context: MovementContext,
		bounces: Int = 1,
		ledgeDepth: Double = 0.0,
	): TemplateSpec? = TemplateSpec(
		dx = dx,
		dy = rise,
		dz = dz,
		movement = id,
		cost = context.costs.bounceCost(drop, rise, hypot(dx.toDouble(), dz.toDouble()), bounces, ledgeDepth) ?: return null,
		conditions = StanceRules.stanceConditions(dx, rise, dz),
		departure = CellPredicate.LAUNCHABLE,
		arc = MotionTemplate.ArcSpec(bounceDrop = drop, bounces = bounces),
	)

	override fun decisions(context: DecisionContext): List<TrajectoryDecision> {
		val solution = context.edge.bounce ?: return emptyList()
		if (!context.constraints.sprintModes.contains(solution.sprint)) return emptyList()
		val standing = BounceDecision(context.edge.to, solution)
		val variants = buildList {
			add(standing)
			for (late in LATE_LAUNCHES) for (bend in BENDS) {
				if (late == 0.0 && bend == 0.0) continue
				val via = solution.via?.let { bent(it, context.edge.to.x - context.edge.from.x, context.edge.to.z - context.edge.from.z, bend) }
				if (bend != 0.0 && via == null) continue
				add(BounceDecision(context.edge.to, solution.copy(launchOffset = solution.launchOffset + late, via = via ?: solution.via)))
			}
		}
		if (!solution.pressesWall) return variants
		val running = solution.copy(speed = BallisticProfile.VANILLA.momentumSpeed(solution.sprint), speedSlack = 0.0)
		return listOf(BounceDecision(context.edge.to, running)) + variants
	}

	private fun bent(via: Via, dx: Int, dz: Int, bend: Double): Via? {
		val length = hypot(via.x, via.z)
		if (length < DEGENERATE_LENGTH) return null
		val side = via.x * dz - via.z * dx
		if (abs(side) < DEGENERATE_LENGTH) return null
		val sign = if (side > 0) 1.0 else -1.0
		return Via(via.x - sign * via.z / length * bend, via.z + sign * via.x / length * bend)
	}

	override fun descentAllowance(decision: TrajectoryDecision): Double =
		(decision as BounceDecision).solution.contactDepth

	override fun transitionFrames(decision: TrajectoryDecision): Int =
		(decision as BounceDecision).solution.airTicks + TRANSITION_MARGIN_FRAMES

	override fun program(context: ProgramContext): ControlProgram =
		BounceProgram(context.decision as BounceDecision, context)

	override fun completed(context: CompletionContext): Boolean {
		if (!context.airborne || !context.observed.onGround) return false
		if (context.observed.velocity.y > Vanilla.SLIME_STEP_MAX_VERTICAL_SPEED) return false
		val step = context.decision.step

		return context.stance.y == step.y &&
				abs(context.stance.x - step.x) <= 1 &&
				abs(context.stance.z - step.z) <= 1
	}

	private const val TRANSITION_MARGIN_FRAMES = 20

	private val LATE_LAUNCHES = doubleArrayOf(0.0, 0.4, 0.7)

	private val BENDS = doubleArrayOf(0.0, 0.5)

	private const val MAX_SPAN = 12

	private const val MAX_DOUBLE_SPAN = 24

	internal const val DOUBLE_BOUNCES = 2

	internal const val MIN_DROP = 2

	const val TEMPLATE_MAX_DROP = 12

	private const val MAX_RISE = 0

	private const val LOWEST_LEDGE_DEPTH = 15.0 / 16.0
}

data class BounceDecision(
	override val step: Stance,
	val solution: BounceSolution,
	override val movement: MovementId = MovementId.BOUNCE,
) : TrajectoryDecision
