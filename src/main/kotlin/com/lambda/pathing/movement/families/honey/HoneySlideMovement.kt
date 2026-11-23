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

package com.lambda.pathing.movement.families.honey

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.CellCondition
import com.lambda.pathing.movement.CellPredicate
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.CompletionContext
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.Movement
import com.lambda.pathing.movement.MovementContext
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.StanceRules
import com.lambda.pathing.movement.TemplateSpec
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.world.CoarseVoxelView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sign

object HoneySlideMovement : Movement {
	override val id = MovementId.HONEY_SLIDE

	override fun templates(context: MovementContext): List<TemplateSpec> = buildList {
		if (!context.options.allowJumpCandidates) return@buildList
		for ((ux, uz) in StanceRules.CARDINALS) {
			for (span in MIN_SPAN..MAX_SPAN) for (rise in -MAX_DROP..0) {
				val corridor = (1 until span).flatMap { k -> (rise..CORRIDOR_TOP).map { h -> CellCondition(ux * k, h, uz * k, CellPredicate.CENTER_HEAD) } }
				add(
					TemplateSpec(
						dx = ux * span,
						dy = rise,
						dz = uz * span,
						movement = id,
						cost = span / CoarseMoveRates.SPRINT_JUMP_BLOCKS_PER_TICK,
						conditions = listOf(CellCondition(0, 0, 0, HoneyWall(ux, uz, span, rise))) +
								StanceRules.stanceConditions(ux * span, rise, uz * span) + corridor,
						departure = CellPredicate.LAUNCHABLE,
					)
				)
			}
		}
	}

	override fun decisions(context: DecisionContext): List<TrajectoryDecision> {
		val edge = context.edge
		val ux = (edge.to.x - edge.from.x).sign
		val uz = (edge.to.z - edge.from.z).sign
		val span = abs(edge.to.x - edge.from.x) + abs(edge.to.z - edge.from.z)
		val yaw = Math.toDegrees(atan2(-ux.toDouble(), uz.toDouble()))
		return buildList {
			for (strafe in listOf(1.0, -1.0)) {
				val (sx, sz) = leftOf(ux, uz).let { (lx, lz) -> (lx * strafe.toInt()) to (lz * strafe.toInt()) }
				if (wallCells(context.view, edge.from.x, edge.from.y, edge.from.z, ux, uz, sx, sz, span, edge.to.y - edge.from.y) < MIN_WALL_CELLS) continue
				for (jumpAlong in JUMP_ALONG) for (strafeDelay in STRAFE_DELAYS) {
					add(HoneySlideDecision(edge.to, yaw, jumpAlong, strafe, strafeDelay))
				}
			}
		}
	}

	override fun program(context: ProgramContext): ControlProgram =
		HoneySlideProgram(context.decision as HoneySlideDecision, context)

	override fun completed(context: CompletionContext): Boolean = context.observed.onGround && context.stance == context.decision.step

	override val inMedium: Boolean get() = true

	override fun transitionFrames(decision: TrajectoryDecision): Int = SLIDE_FRAMES

	private fun leftOf(ux: Int, uz: Int): Pair<Int, Int> = uz to -ux

	private fun wallCells(view: CoarseVoxelView, x: Int, y: Int, z: Int, ux: Int, uz: Int, sx: Int, sz: Int, span: Int, rise: Int): Int {
		var cells = 0
		for (k in 1 until span) for (h in rise..WALL_TOP) {
			if (view.honey(x + ux * k + sx, y + h, z + uz * k + sz)) cells++
		}
		return cells
	}

	private class HoneyWall(private val ux: Int, private val uz: Int, private val span: Int, private val rise: Int) : CellPredicate {
		private val sides = listOf(leftOf(ux, uz), leftOf(ux, uz).let { (lx, lz) -> -lx to -lz })

		override fun matches(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean {
			val far = span - 1
			return view.mayContainHoney(x + minOf(0, ux * far) - 1, y + rise, z + minOf(0, uz * far) - 1, x + maxOf(0, ux * far) + 1, y + WALL_TOP, z + maxOf(0, uz * far) + 1) && sides.any { (sx, sz) -> wallCells(view, x, y, z, ux, uz, sx, sz, span, rise) >= MIN_WALL_CELLS }
		}

		override val neighborReads: List<VoxelPos> = sides.flatMap { (sx, sz) ->
			(1 until span).flatMap { k -> (rise..WALL_TOP).map { h -> VoxelPos(ux * k + sx, h, uz * k + sz) } }
		}
	}

	private const val MIN_SPAN = 3

	private const val MAX_SPAN = 8

	private const val MAX_DROP = 4

	private const val CORRIDOR_TOP = 2

	private const val WALL_TOP = 1

	private const val MIN_WALL_CELLS = 2

	private const val SLIDE_FRAMES = 80

	private val JUMP_ALONG = listOf(0.3, 0.55, 0.8)

	private val STRAFE_DELAYS = listOf(0, 3, 6)
}

data class HoneySlideDecision(
	override val step: Stance,
	val yaw: Double,
	val jumpAlong: Double,
	val strafe: Double,
	val strafeDelay: Int,
	override val movement: MovementId = MovementId.HONEY_SLIDE,
) : TrajectoryDecision {
	override val leavesGround: Boolean get() = true
}
