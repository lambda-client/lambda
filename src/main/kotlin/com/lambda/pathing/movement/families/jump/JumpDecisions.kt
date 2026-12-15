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

package com.lambda.pathing.movement.families.jump

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.Via
import com.lambda.pathing.core.alongEdge
import com.lambda.pathing.core.center
import com.lambda.pathing.core.plus
import com.lambda.pathing.core.unitBetween
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.DecisionContext
import com.lambda.pathing.movement.TrajectoryDecision
import com.lambda.pathing.movement.control.LIP_LOOKAHEAD_MARGIN
import com.lambda.pathing.movement.launch.BODY_HALF_WIDTH
import com.lambda.pathing.movement.launch.BallisticProfile
import com.lambda.pathing.movement.launch.LaunchMode
import com.lambda.pathing.movement.launch.LaunchSolution
import com.lambda.pathing.movement.launch.LaunchSolver
import com.lambda.pathing.movement.launch.MAX_LAUNCH_FRAME
import com.lambda.pathing.movement.launch.closingSpeed
import com.lambda.pathing.movement.launch.nominalLaunchFrame
import com.lambda.pathing.movement.launch.reachableEntrySpeed
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.canStandAt
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

internal object JumpDecisions {

	private val ballistics = BallisticProfile.VANILLA

	fun solutionsFor(context: DecisionContext): List<LaunchSolution> {
		val onward = onwardEntryWindow(context)
		val launch = context.edge.launch?.takeUnless { it.mode.drops }
		val dodge = launch?.lateralOffset ?: 0.0
		val via = context.edge.via ?: run {
			val solutions = solve(context, onward, null, 0.0, launch)
			if (dodge == 0.0) return solutions
			return solutions.map { if (it.lateralOffset == 0.0) it.copy(lateralOffset = dodge) else it } + solutions.filter { it.lateralOffset == 0.0 }
		}
		val bent = solve(context, onward, via, dodge, launch)
		if (dodge == 0.0) return bent
		return bent + solve(context, onward, null, 0.0, null).map { it.copy(lateralOffset = dodge) }
	}

	private fun solve(
		context: DecisionContext,
		onward: ClosedFloatingPointRange<Double>?,
		via: Via?,
		landingShift: Double,
		fallback: LaunchSolution?,
	): List<LaunchSolution> {
		val modes = context.launchModes
		val aimed = fallback?.let { coarse ->
			solved(SolveKey(context.edge.from, context.edge.to, null, via, landingShift, context.headroom, null, modes)).firstOrNull() ?: coarse
		}
		val ideal = onward?.let { window ->
			solved(SolveKey(context.edge.from, context.edge.to, window, via, landingShift, context.headroom, null, modes)).firstOrNull()
		} ?: aimed ?: hopOver(context)
		val fromEdge = fallback?.takeIf { coarse ->
			coarse.edgeLaunch && solved(SolveKey(context.edge.from, context.edge.to, null, via, landingShift, context.headroom, null, modes, exact = true)).none { !it.edgeLaunch }
		}
		val asIs = LaunchSolver.solve(
			context.edge.from, context.edge.to,
			modes = modes,
			maxEntrySpeed = { context.body.speed },
			preferredEntrySpeed = { context.body.speed },
			exitSpeedWindow = onward,
			via = via,
			landingShift = landingShift,
			headroom = context.headroom,
			exact = false,
			touchdown = true,
		).firstOrNull()
		val slow = ideal != null && context.body.speed < ideal.speed - ideal.speedSlack
		val cruising = if (!slow) emptyList() else LaunchSolver.solve(
			context.edge.from, context.edge.to,
			modes = modes,
			maxEntrySpeed = { ballistics.cruiseSpeed(it.sprint) },
			preferredEntrySpeed = { ballistics.cruiseSpeed(it.sprint) },
			exitSpeedWindow = onward,
			via = via,
			landingShift = landingShift,
			headroom = context.headroom,
			exact = false,
			touchdown = true,
		)
		return listOfNotNull(ideal) + cruising + listOfNotNull(asIs, fromEdge)
	}

	private fun onwardEntryWindow(context: DecisionContext): ClosedFloatingPointRange<Double>? {
		val onward = context.steering
			.chain(context.edge.to, null, ONWARD_LOOKAHEAD)
			.getOrNull(1)
			?: return null
		if (onward == context.edge.to) return null
		if (hypot((onward.x - context.edge.to.x).toDouble(), (onward.z - context.edge.to.z).toDouble()) <
			CoarseMoveRates.MIN_JUMP_DISTANCE
		) return null
		val modes = context.launchModes
		val solutions = solved(SolveKey(context.edge.to, onward, null, null, 0.0, Double.POSITIVE_INFINITY, null, modes))
		if (solutions.isEmpty()) return null
		val entry = solutions.minOf { it.speed - it.speedSlack }..
				solutions.maxOf { it.speed + it.speedSlack }

		return ballistics.groundReachable(entry, PAD_GROUND_TICKS, sprint = modes.any { it.sprint })
	}

	private fun hopOver(context: DecisionContext): LaunchSolution? {
		val edge = context.edge
		if (edge.to.y < edge.from.y) return null
		val reachable = reachableEntrySpeed(context)
		if (reachable > CRUISE_ENTRY_SPEED) {
			return LaunchSolver.solve(edge.from, edge.to, modes = context.launchModes, maxEntrySpeed = { reachable }, headroom = context.headroom, exact = false, touchdown = true).firstOrNull()
		}
		return solved(SolveKey(edge.from, edge.to, null, null, 0.0, context.headroom, reachable, context.launchModes)).firstOrNull()
	}

	private data class SolveKey(
		val from: Stance,
		val to: Stance,
		val exitSpeedWindow: ClosedFloatingPointRange<Double>?,
		val via: Via?,
		val landingShift: Double,
		val headroom: Double,
		val maxEntrySpeed: Double?,
		val modes: List<LaunchMode>,
		val exact: Boolean = false,
	)

	private val solutions = ConcurrentHashMap<SolveKey, List<LaunchSolution>>()

	private fun solved(key: SolveKey): List<LaunchSolution> {
		solutions[key]?.let { return it }
		if (solutions.size > SOLUTION_CACHE_LIMIT) solutions.clear()
		return solutions.computeIfAbsent(key) {
			val maxEntrySpeed = key.maxEntrySpeed
			if (maxEntrySpeed == null) {
				LaunchSolver.solve(key.from, key.to, modes = key.modes, exitSpeedWindow = key.exitSpeedWindow, via = key.via, landingShift = key.landingShift, headroom = key.headroom, exact = key.exact, touchdown = true)
			} else {
				LaunchSolver.solve(key.from, key.to, modes = key.modes, maxEntrySpeed = { maxEntrySpeed }, exitSpeedWindow = key.exitSpeedWindow, via = key.via, landingShift = key.landingShift, headroom = key.headroom, exact = key.exact, touchdown = true)
			}
		}
	}

	private val DecisionContext.headroom: Double get() = edge.launch?.headroom ?: Double.POSITIVE_INFINITY

	private val DecisionContext.launchModes: List<LaunchMode> get() = JumpTemplates.MODES.filter { it.sprint in constraints.sprintModes }

	fun launchDelays(context: DecisionContext, solution: LaunchSolution): List<Int> {
		val edge = context.edge
		val from = edge.from.center()
		val to = solution.via?.let { from + it } ?: edge.to.center()
		val (unitX, unitZ) = unitBetween(from, to) ?: return emptyList()

		val ballistics = BallisticProfile.VANILLA
		val acceleration = ballistics.groundAcceleration(solution.sprint)
		val friction = ballistics.groundFriction
		val body = context.body.state
		var velocityX = body.velocity.x
		var velocityZ = body.velocity.z
		var along = alongEdge(from, to, body.position.x, body.position.z)
		var lateral = (body.position.x - from.x) * -unitZ + (body.position.z - from.z) * unitX

		val bearing = Math.toDegrees(atan2(-(to.x - from.x), to.z - from.z))
		var yaw = body.rotation.yaw

		class Fit(val delay: Int, val cost: Double, val misplacement: Double, val speedError: Double)

		val halfExtent = 0.5 * (abs(unitX) + abs(unitZ))
		val standableAlong = halfExtent + FOOTPRINT_OVERHANG
		val landingPerSpeed = if (solution.speedSlack > 0.0) solution.landingSlack / solution.speedSlack else Double.POSITIVE_INFINITY
		val lateralCarry = 1.0 + friction * (1.0 - AIR_DRAG.pow((solution.airTicks - 1).coerceAtLeast(0))) / (1.0 - AIR_DRAG)

		val fitting = ArrayList<Fit>()
		var edgeDelay: Int? = null
		for (delay in 0..MAX_LAUNCH_FRAME) {
			if (along > standableAlong) {
				edgeDelay = delay
				break
			}
			val speed = velocityX * unitX + velocityZ * unitZ
			val compensated = speed + (along - solution.launchOffset) / landingPerSpeed
			val speedError = minOf(abs(speed - solution.speed), abs(compensated - solution.speed))
			val drift = lateral + (velocityX * -unitZ + velocityZ * unitX) * lateralCarry - solution.lateralOffset
			val landsBeside = solution.via == null && abs(drift) > halfExtent + BODY_HALF_WIDTH
			val window = solution.minSpeed..solution.maxSpeed
			if ((compensated in window || speed in window) && !landsBeside) {
				val misplacement = abs(along - solution.launchOffset)
				fitting += Fit(
					delay,
					delay + misplacement / ballistics.cruiseSpeed(solution.sprint),
					misplacement,
					speedError,
				)
			}

			val yawError = Rotation.wrap(bearing - yaw)
			yaw += yawError.coerceIn(-context.constraints.maxYawDegreesPerFrame, context.constraints.maxYawDegreesPerFrame)
			val radians = Math.toRadians(yaw)
			val forwardX = -sin(radians)
			val forwardZ = cos(radians)
			velocityX = (velocityX + acceleration * forwardX) * friction
			velocityZ = (velocityZ + acceleration * forwardZ) * friction
			along += (velocityX * unitX + velocityZ * unitZ) / friction
			lateral += (velocityX * -unitZ + velocityZ * unitX) / friction
		}

		val underCeiling = !context.view.voxel(edge.from.x, edge.from.y + 2, edge.from.z).fullyPassable
		val offEdge = if ((underCeiling || solution.edgeLaunch) && edgeDelay != null) listOf(edgeDelay, edgeDelay + 1) else emptyList()

		if (fitting.isEmpty()) {
			val nominal = nominalLaunchFrame(context, solution)
			val needed = solution.minSpeed..solution.maxSpeed
			return (LAUNCH_BRACKET.map { (nominal + it).coerceAtLeast(0) }
				.distinct()
				.filterNot { delay ->
					val reach = ballistics.groundSpeedReach(body.velocity.x, body.velocity.z, unitX, unitZ, delay, solution.sprint)
					reach.endInclusive < needed.start || reach.start > needed.endInclusive
				} + offEdge).distinct()
		}

		val cheapest = fitting.sortedBy { it.cost }.map { it.delay }
		val truest = fitting.sortedBy { it.misplacement }.map { it.delay }
		val fastest = fitting.sortedBy { it.speedError }.map { it.delay }
		return (cheapest.take(2) + truest.take(2) + fastest.take(2) + offEdge).distinct()
	}

	fun runUpDecisions(context: DecisionContext, solutions: List<LaunchSolution>): List<TrajectoryDecision> {
		val edge = context.edge
		val closing = closingSpeed(context)
		val anyReachable = solutions.any { solution ->
			ballistics.runUpSpeed(closing, nominalLaunchFrame(context, solution), solution.sprint) >= minimumSpeed(solution)
		}
		if (anyReachable) return emptyList()

		val decisions = ArrayList<TrajectoryDecision>()
		for (solution in solutions) {
			val edgeAlong = if (solution.edgeLaunch) solution.supportAlong else null
			val groundNeeded = ballistics.runUpDistanceFor(solution.speed, solution.sprint)
			if (groundNeeded != null) {
				val retreatAlong = solution.launchOffset - (groundNeeded + RUN_UP_MARGIN_BLOCKS)
				if (clearBehind(context, -retreatAlong)) {
					decisions += RunUpLaunchDecision(edge.to, solution, retreatAlong, hopAlong = null, edgeAlong = edgeAlong)
				}
				continue
			}

			val mode = if (solution.sprint) LaunchMode.SPRINT_JUMP else LaunchMode.WALK_JUMP
			val cruise = ballistics.cruiseSpeed(solution.sprint)
			val hop = ballistics.fly(mode, cruise, 0.0) ?: continue
			if (hop.exitSpeed < minimumSpeed(solution) - HOP_EXIT_TOLERANCE) continue
			val groundToCruise = ballistics.runUpDistanceFor(cruise * CRUISE_FRACTION, solution.sprint)
				?: continue
			for (gap in HOP_LANDING_GAPS) {
				val hopAlong = solution.launchOffset - hop.distance - gap
				val retreatAlong = hopAlong - groundToCruise - RUN_UP_MARGIN_BLOCKS
				if (!clearBehind(context, -retreatAlong)) continue
				decisions += RunUpLaunchDecision(edge.to, solution, retreatAlong, hopAlong, edgeAlong = edgeAlong)
			}
		}
		return decisions.take(MAX_RUN_UP_VARIANTS)
	}

	fun edgeLaunchDecisions(context: DecisionContext, solutions: List<LaunchSolution>): List<TrajectoryDecision> {
		val edge = context.edge
		if (hypot((edge.to.x - edge.from.x).toDouble(), (edge.to.z - edge.from.z).toDouble()) < MIN_EDGE_LAUNCH_SPAN) return emptyList()
		val body = context.body.state
		if (!body.onGround || !bodyStandsAt(context.view, body.position.x, edge.from.y, body.position.z)) return emptyList()
		val from = edge.from.center()
		val decisions = ArrayList<RunUpLaunchDecision>()
		for (solution in solutions) {
			val (unitX, unitZ) = aimDirection(context, solution) ?: continue
			val at = (body.position.x - from.x) * unitX + (body.position.z - from.z) * unitZ
			val velocity = body.velocity.x * unitX + body.velocity.z * unitZ
			val furthest = at - supportedReach(context, body.position.x, body.position.z, -unitX, -unitZ) + RETREAT_MARGIN_BLOCKS
			val edgeAlong = at + supportedReach(context, body.position.x, body.position.z, unitX, unitZ)
			if (edgeAlong <= solution.launchOffset && !solution.edgeLaunch) continue
			val target = (edge.to.center().x - from.x) * unitX + (edge.to.center().z - from.z) * unitZ
			val rise = (edge.to.y - edge.from.y).toDouble()
			val still = ballistics.fly(solution.mode, 0.0, rise, solution.holdForward, holdTicks = solution.holdTicks)?.distance ?: continue
			val moving = ballistics.fly(solution.mode, 1.0, rise, solution.holdForward, holdTicks = solution.holdTicks)?.distance ?: continue
			val runs = ArrayList<Pair<RunUpLaunchDecision, Double>>()
			val hops = ArrayList<Pair<RunUpLaunchDecision, Double>>()
			for (retreatAlong in retreatThresholds(at, velocity, furthest)) {
				for (holdDelay in 0..MAX_HOP_HOLD_DELAY) {
					val hopAlong = if (holdDelay == 0) null else retreatAlong
					val (takeoff, speed) = predictRunUp(at, velocity, retreatAlong, hopAlong, holdDelay, edgeAlong, furthest, solution.sprint) ?: continue
					val miss = abs(takeoff + still + speed * (moving - still) - target)
					val decision = RunUpLaunchDecision(edge.to, solution, retreatAlong, hopAlong, holdDelay, edgeAlong)
					if (hopAlong == null) runs += decision to miss else hops += decision to miss
				}
			}
			runs.sortedBy { it.second }.take(EDGE_RUNS).forEach { decisions += it.first }
			hops.sortedBy { it.second }.distinctBy { it.first.hopHoldDelay }.take(MOMENTUM_HOPS).forEach { decisions += it.first }
		}
		return decisions
			.distinctBy { runUp ->
				val solution = runUp.solution
				listOf(solution.sprint, solution.holdForward, solution.lateralOffset, solution.launchOffset, runUp.retreatAlong, runUp.hopAlong, runUp.hopHoldDelay, runUp.edgeAlong)
			}
			.take(MAX_EDGE_LAUNCH_VARIANTS)
	}

	private fun minimumSpeed(solution: LaunchSolution) = solution.speed - solution.speedSlack * REQUIRED_SLACK_FRACTION

	private fun clearBehind(context: DecisionContext, distance: Double): Boolean {
		if (distance <= 0.0) return true
		val edge = context.edge
		val from = edge.from.center()
		val to = edge.to.center()
		val (unitX, unitZ) = unitBetween(from, to) ?: return false
		val view = context.view
		var sampled = 1.0
		while (sampled <= distance + 1.0) {
			val x = floor(from.x - unitX * sampled).toInt()
			val z = floor(from.z - unitZ * sampled).toInt()
			if (!view.canStandAt(x, edge.from.y, z)) return false
			sampled += 1.0
		}
		return true
	}

	private fun aimDirection(context: DecisionContext, solution: LaunchSolution): Pair<Double, Double>? {
		val from = context.edge.from.center()
		val to = context.edge.to.center()
		val (unitX, unitZ) = unitBetween(from, to) ?: return null
		val offset = solution.lateralOffset
		return unitBetween(from, to.copy(x = to.x - unitZ * offset, z = to.z + unitX * offset))
	}

	private fun supportedReach(context: DecisionContext, x: Double, z: Double, unitX: Double, unitZ: Double): Double {
		val y = context.edge.from.y
		fun stands(distance: Double) = bodyStandsAt(context.view, x + unitX * distance, y, z + unitZ * distance)
		var reach = 0.0
		while (reach < MAX_RETREAT_BLOCKS && stands(reach + RETREAT_STEP_BLOCKS)) reach += RETREAT_STEP_BLOCKS
		if (reach >= MAX_RETREAT_BLOCKS) return reach
		var beyond = reach + RETREAT_STEP_BLOCKS
		repeat(EDGE_BISECTIONS) {
			val middle = 0.5 * (reach + beyond)
			if (stands(middle)) reach = middle else beyond = middle
		}
		return reach
	}

	private fun retreatThresholds(at: Double, velocity: Double, furthest: Double): List<Double> {
		val thresholds = arrayListOf(at)
		var along = at
		var speed = velocity
		repeat(MAX_RETREAT_TICKS) {
			val step = speed - ballistics.groundAcceleration(sprint = false)
			val next = along + step
			speed = step * ballistics.groundFriction
			if (next < furthest) return thresholds
			if (next < along && next < at) thresholds += 0.5 * (along + next)
			along = next
		}
		return thresholds
	}

	private fun predictRunUp(
		at: Double,
		velocity: Double,
		retreatAlong: Double,
		hopAlong: Double?,
		holdDelay: Int,
		edgeAlong: Double,
		furthest: Double,
		sprint: Boolean,
	): Pair<Double, Double>? {
		var along = at
		var speed = velocity
		var retreating = true
		var hopPending = hopAlong != null
		var hopTick = -1
		var airborne = 0
		for (tick in 0 until MAX_RUN_UP_TICKS) {
			val grounded = airborne == 0
			if (grounded && retreating && along > retreatAlong) {
				val step = speed - ballistics.groundAcceleration(sprint = false)
				along += step
				speed = step * ballistics.groundFriction
				if (along < furthest) return null
				continue
			}
			retreating = false
			var jump = false
			if (grounded) {
				if (hopPending && along > edgeAlong) return null
				if (hopPending) {
					if (speed >= 0.0 && hopAlong!! - along <= speed + LIP_LOOKAHEAD_MARGIN) {
						jump = true
						hopPending = false
						hopTick = tick
					}
				} else if (along > edgeAlong) {
					return along to speed
				}
			}
			val holding = hopTick < 0 || tick - hopTick >= holdDelay
			if (grounded) {
				val step = speed + if (holding) ballistics.groundAcceleration(sprint) else 0.0
				along += step
				speed = step * ballistics.groundFriction
				if (jump) airborne = HOP_AIR_TICKS
			} else {
				val before = along
				val step = speed + if (holding) airAcceleration(sprint) else 0.0
				along += step
				speed = step * BallisticProfile.HORIZONTAL_DRAG
				airborne--
				if (airborne == 0 && before > edgeAlong) return null
			}
		}
		return null
	}

	private fun airAcceleration(sprint: Boolean) = if (sprint) BallisticProfile.SPRINT_AIR_ACCELERATION else BallisticProfile.WALK_AIR_ACCELERATION

	private fun bodyStandsAt(view: CoarseVoxelView, x: Double, y: Int, z: Double): Boolean {
		val clearance = BODY_HALF_WIDTH + WALL_CLEARANCE_BLOCKS
		for (cellX in floor(x - clearance).toInt()..floor(x + clearance).toInt()) {
			for (cellZ in floor(z - clearance).toInt()..floor(z + clearance).toInt()) {
				if (!view.voxel(cellX, y, cellZ).fullyPassable || !view.voxel(cellX, y + 1, cellZ).fullyPassable) return false
			}
		}
		for (cellX in floor(x - BODY_HALF_WIDTH).toInt()..floor(x + BODY_HALF_WIDTH).toInt()) {
			for (cellZ in floor(z - BODY_HALF_WIDTH).toInt()..floor(z + BODY_HALF_WIDTH).toInt()) {
				if (view.standingSurface(cellX, y - 1, cellZ) != null) return true
			}
		}
		return false
	}

	private const val RUN_UP_MARGIN_BLOCKS = 0.75

	private const val REQUIRED_SLACK_FRACTION = 0.5

	private const val CRUISE_FRACTION = 0.97

	private const val HOP_EXIT_TOLERANCE = 0.02

	private val HOP_LANDING_GAPS = listOf(-0.35, -0.1, 0.2)

	private const val MAX_RUN_UP_VARIANTS = 4

	private const val MAX_EDGE_LAUNCH_VARIANTS = 6

	private const val MIN_EDGE_LAUNCH_SPAN = 4.0

	private const val RETREAT_STEP_BLOCKS = 0.1

	private const val EDGE_BISECTIONS = 4

	private const val MAX_RETREAT_BLOCKS = 3.0

	private const val MAX_HOP_HOLD_DELAY = 8

	private const val RETREAT_MARGIN_BLOCKS = 0.03

	private const val WALL_CLEARANCE_BLOCKS = 0.02

	private const val EDGE_RUNS = 2

	private const val MOMENTUM_HOPS = 2

	private const val MAX_RETREAT_TICKS = 8

	private const val MAX_RUN_UP_TICKS = 80

	private val HOP_AIR_TICKS = BallisticProfile.VANILLA.fly(LaunchMode.WALK_JUMP, 0.0, 0.0, holdForward = false)!!.airTicks

	private const val ONWARD_LOOKAHEAD = 2

	private const val PAD_GROUND_TICKS = 3

	private val LAUNCH_BRACKET = listOf(0, -1, 1)

	private const val FOOTPRINT_OVERHANG = 0.3

	private const val SOLUTION_CACHE_LIMIT = 1 shl 15

	private val CRUISE_ENTRY_SPEED = BallisticProfile.VANILLA.cruiseSpeed(sprint = true)

	private const val AIR_DRAG = BallisticProfile.HORIZONTAL_DRAG
}

data class LaunchDecision(
	override val step: Stance,
	override val delayFrames: Int,
	val solution: LaunchSolution,
	override val movement: MovementId = MovementId.JUMP,
) : TrajectoryDecision

data class RunUpLaunchDecision(
	override val step: Stance,
	val solution: LaunchSolution,
	val retreatAlong: Double,
	val hopAlong: Double?,
	val hopHoldDelay: Int = 0,
	val edgeAlong: Double? = null,
	override val movement: MovementId = MovementId.JUMP,
) : TrajectoryDecision
