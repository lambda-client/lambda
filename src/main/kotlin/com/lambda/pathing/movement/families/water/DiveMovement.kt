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

package com.lambda.pathing.movement.families.water

import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.CellCondition
import com.lambda.pathing.movement.CellPredicate
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.movement.CompletionContext
import com.lambda.pathing.movement.ControlProgram
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.Movement
import com.lambda.pathing.movement.MovementContext
import com.lambda.pathing.movement.ProgramContext
import com.lambda.pathing.movement.ProposalContext
import com.lambda.pathing.movement.SteeringField
import com.lambda.pathing.movement.TemplateSpec
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.WaterCells
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

object DiveMovement : Movement {
	override val id = MovementId.DIVE

	val SUBMERGED = object : CellPredicate {
		override fun matches(view: CoarseVoxelView, x: Int, y: Int, z: Int): Boolean = WaterCells.submerged(view, x, y, z)
		override val extraReads = listOf(VoxelPos(0, 1, 0))
	}

	override fun templates(context: MovementContext): List<TemplateSpec> {
		if (!context.options.allowSwimming || !context.options.allowDiving) return emptyList()
		return buildList {
			for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
				if (dx == 0 && dy == 0 && dz == 0) continue
				val target = if (dy > 0) CellPredicate.WATER else SUBMERGED
				val standing = !context.options.swimPose
				val passage = buildList {
					for (cx in minOf(0, dx)..maxOf(0, dx)) for (cy in minOf(0, dy)..maxOf(0, dy)) for (cz in minOf(0, dz)..maxOf(0, dz)) {
						if ((cx == 0 && cy == 0 && cz == 0) || (cx == dx && cy == dy && cz == dz)) continue
						add(CellCondition(cx, cy, cz, CellPredicate.SWIMMABLE))
						if (standing) add(CellCondition(cx, cy + 1, cz, CellPredicate.SWIMMABLE))
					}
					if (standing) add(CellCondition(dx, dy + 1, dz, CellPredicate.SWIMMABLE))
				}
				val cost = sqrt((dx * dx + dy * dy + dz * dz).toDouble()) * context.costs.swim * 1.0
				add(TemplateSpec(dx, dy, dz, id, cost, listOf(CellCondition(dx, dy, dz, target)) + passage, departure = CellPredicate.WATER))
			}
		}
	}

	override fun occupies(view: CoarseVoxelView, stance: Stance): Boolean =
		WaterCells.submerged(view, stance.x, stance.y, stance.z) && !WaterCells.openWater(view, stance.x, stance.y, stance.z) && WaterCells.breathableWithin(view, stance, WaterCells.AIR_REACH_BLOCKS)

	override fun decisions(context: DecisionContext): List<TrajectoryDecision> {
		val from = context.edge.from
		val to = context.edge.to
		val view = context.view
		val chain = context.steering.chain(from, to, AIM_NODES + 1)
		var aim = to
		for (index in 2 until chain.size) {
			val node = chain[index]
			val previous = chain[index - 1]
			if (node.x - previous.x != to.x - from.x || node.y - previous.y != to.y - from.y || node.z - previous.z != to.z - from.z) break
			if (!WaterCells.submerged(view, node.x, node.y, node.z)) break
			aim = node
		}
		val reach = maxOf(abs(to.x - from.x), abs(to.y - from.y), abs(to.z - from.z))
		return listOf(DiveDecision(to, surface = !WaterCells.submerged(view, to.x, to.y, to.z), aim = aim, reach = reach))
	}

	override fun proposals(context: ProposalContext): List<TrajectoryDecision> {
		val leading = context.steps.firstOrNull() ?: return emptyList()
		if (!context.body.state.touchingWater) return emptyList()
		val ahead = context.steering.chain(context.body.stance, leading.to, AIR_LOOKAHEAD_NODES).drop(1)
		return listOfNotNull(breath(context, leading, ahead), plunge(context, ahead))
	}

	private fun breath(context: ProposalContext, leading: CoarseEdge, ahead: List<Stance>): TrajectoryDecision? {
		val body = context.body
		val view = context.view
		if (body.state.air >= Vanilla.MAX_AIR) return null
		var holding = 0
		var previous = body.stance
		for (node in ahead) {
			if (!WaterCells.submerged(view, node.x, node.y, node.z) || view.bubbles(node.x, node.y, node.z)) break
			holding += maxOf(abs(node.x - previous.x), abs(node.y - previous.y), abs(node.z - previous.z), 1)
			previous = node
		}
		if (body.state.air >= context.constraints.airReserve + holding * AIR_TICKS_PER_NODE) return null
		val here = body.stance
		if (WaterCells.breathable(view, here.x, here.y, here.z)) {
			return if (leading.movement == id) DiveDecision(leading.to, breathe = true) else null
		}
		val pocket = nearbyAir(view, context.steering, here) ?: return null
		return DiveDecision(pocket, breathe = true, detour = true)
	}

	private fun plunge(context: ProposalContext, ahead: List<Stance>): TrajectoryDecision? {
		val view = context.view
		val here = context.body.stance
		var previous = here
		var shafted = false
		var target: Stance? = null
		for ((index, node) in ahead.withIndex()) {
			if (index >= PLUNGE_NODES || view.medium(node.x, node.y, node.z) != Medium.WATER) break
			if (node.x == previous.x && node.z == previous.z && abs(node.y - previous.y) > 1) shafted = true
			if (shafted && index > 0 && clearWater(view, context.body.state.position, node)) target = node
			previous = node
		}
		val chosen = target ?: return null
		val reach = maxOf(abs(chosen.x - here.x), abs(chosen.y - here.y), abs(chosen.z - here.z))
		return DiveDecision(chosen, surface = !WaterCells.submerged(view, chosen.x, chosen.y, chosen.z), aim = chosen, reach = reach)
	}

	private fun clearWater(view: CoarseVoxelView, from: Vec3d, to: Stance): Boolean {
		val startY = from.y + BODY_CENTER
		val endX = to.x + 0.5
		val endY = to.y + BODY_CENTER
		val endZ = to.z + 0.5
		val samples = ceil(maxOf(abs(endX - from.x), abs(endY - startY), abs(endZ - from.z)) / LINE_SAMPLE).toInt().coerceAtLeast(1)
		for (sample in 0..samples) {
			val t = sample.toDouble() / samples
			val x = from.x + (endX - from.x) * t
			val y = floor(startY + (endY - startY) * t).toInt()
			val z = from.z + (endZ - from.z) * t
			for (corner in BODY_CORNERS) {
				if (view.medium(floor(x + corner.first).toInt(), y, floor(z + corner.second).toInt()) != Medium.WATER) return false
			}
		}
		return true
	}

	private fun nearbyAir(view: CoarseVoxelView, steering: SteeringField, from: Stance): Stance? {
		val limit = steering.guide(from) + DETOUR_SLACK_TICKS
		if (!limit.isFinite()) return null
		val seen = LongOpenHashSet()
		var frontier = LongArrayFIFOQueue()
		frontier.enqueue(BlockPos.asLong(from.x, from.y, from.z))
		seen.add(BlockPos.asLong(from.x, from.y, from.z))
		repeat(DETOUR_REACH) {
			val next = LongArrayFIFOQueue()
			while (!frontier.isEmpty) {
				val cell = frontier.dequeueLong()
				val x = BlockPos.unpackLongX(cell)
				val y = BlockPos.unpackLongY(cell)
				val z = BlockPos.unpackLongZ(cell)
				for (side in 0 until 6) {
					val nx = x + SIDE_X[side]
					val ny = y + SIDE_Y[side]
					val nz = z + SIDE_Z[side]
					if (view.medium(nx, ny, nz) != Medium.WATER || !seen.add(BlockPos.asLong(nx, ny, nz))) continue
					val candidate = Stance(nx, ny, nz)
					if (WaterCells.breathable(view, nx, ny, nz) && steering.isMapped(candidate) && steering.guide(candidate) <= limit) return candidate
					next.enqueue(BlockPos.asLong(nx, ny, nz))
				}
			}
			frontier = next
		}
		return null
	}

	override fun transitionFrames(decision: TrajectoryDecision): Int {
		val dive = decision as? DiveDecision ?: return 0
		return when {
			dive.detour -> DETOUR_FRAMES
			dive.breathe -> BREATHE_FRAMES
			else -> dive.reach * SHAFT_FRAMES_PER_BLOCK
		}
	}

	override fun program(context: ProgramContext): ControlProgram =
		DiveProgram(context.decision as DiveDecision, context)

	override fun completed(context: CompletionContext): Boolean =
		context.stance != context.body.stance && refilled(context) &&
				(context.observed.touchingWater || context.observed.onGround && context.stance == context.decision.step) &&
				abs(context.stance.x - context.decision.step.x) <= 1 &&
				abs(context.stance.y - context.decision.step.y) <= 1 &&
				abs(context.stance.z - context.decision.step.z) <= 1

	private fun refilled(context: CompletionContext): Boolean {
		val dive = context.decision as? DiveDecision ?: return true
		if (dive.detour) return context.observed.air >= Vanilla.MAX_AIR
		return !dive.breathe || context.observed.air >= Vanilla.MAX_AIR - BREATHE_COMPLETION_SLACK
	}

	override val inMedium: Boolean get() = true

	override fun descentAllowance(decision: TrajectoryDecision): Double = DIVE_DESCENT_ALLOWANCE

	private const val DIVE_DESCENT_ALLOWANCE = 48.0

	private const val AIR_LOOKAHEAD_NODES = 48

	private const val AIM_NODES = 3

	private const val AIR_TICKS_PER_NODE = 8

	private const val BREATHE_FRAMES = 140

	private const val BREATHE_COMPLETION_SLACK = 20

	private const val DETOUR_FRAMES = 220

	private const val DETOUR_REACH = 6

	private const val DETOUR_SLACK_TICKS = 30.0

	private const val SHAFT_FRAMES_PER_BLOCK = 6

	private const val PLUNGE_NODES = 12

	private const val BODY_CENTER = 0.3

	private const val LINE_SAMPLE = 0.25

	private val BODY_CORNERS = listOf(-0.3 to -0.3, -0.3 to 0.3, 0.3 to -0.3, 0.3 to 0.3)

	private val SIDE_X = intArrayOf(1, -1, 0, 0, 0, 0)
	private val SIDE_Y = intArrayOf(0, 0, 1, -1, 0, 0)
	private val SIDE_Z = intArrayOf(0, 0, 0, 0, 1, -1)
}

data class DiveDecision(
	override val step: Stance,
	override val movement: MovementId = MovementId.DIVE,
	val breathe: Boolean = false,
	val detour: Boolean = false,
	val surface: Boolean = false,
	val aim: Stance = step,
	val reach: Int = 1,
) : TrajectoryDecision
