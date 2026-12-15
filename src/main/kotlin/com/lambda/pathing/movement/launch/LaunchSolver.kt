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

package com.lambda.pathing.movement.launch

import com.lambda.pathing.core.DEGENERATE_LENGTH
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.Via
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class LaunchSolution(
	val mode: LaunchMode,
	val launchOffset: Double,
	val speed: Double,
	val speedSlack: Double,
	val landingSlack: Double,
	val speedReserve: Double,
	val lateralSlack: Double,
	val holdForward: Boolean,
	val arc: ArcSample,
	val lateralOffset: Double = 0.0,
	val holdTicks: Int = Int.MAX_VALUE,
	val via: Via? = null,
	val headroom: Double = Double.POSITIVE_INFINITY,
	val edgeLaunch: Boolean = false,
	val minSpeed: Double = speed - speedSlack,
	val maxSpeed: Double = speed + speedSlack,
) {
	val sprint: Boolean get() = mode.sprint
	val jumps: Boolean get() = mode.jumps
	val airTicks: Int get() = arc.airTicks
	val heldForwardTicks: Int get() = if (holdForward) holdTicks else 0
	val aimDistance: Double get() = launchOffset + arc.distance
	val supportAlong: Double get() = if (edgeLaunch) launchOffset - speed / BallisticProfile.VANILLA.groundFriction else launchOffset
	val groundRun: Double get() = if (edgeLaunch) launchOffset else 0.0

	fun fallDistance(rise: Double): Double = (arc.apex - rise).coerceAtLeast(0.0)

	val margin: Double
		get() =
			landingSlack + LATERAL_MARGIN_WEIGHT * lateralSlack +
					SPEED_RESERVE_WEIGHT * (if (jumps) speedReserve else -speedReserve)

	override fun equals(other: Any?): Boolean = this === other ||
			(other is LaunchSolution && mode == other.mode &&
					launchOffset == other.launchOffset && speed == other.speed &&
					aimDistance == other.aimDistance && airTicks == other.airTicks &&
					holdTicks == other.holdTicks && lateralOffset == other.lateralOffset && via == other.via)

	override fun hashCode(): Int {
		var result = mode.hashCode()
		result = 31 * result + launchOffset.hashCode()
		result = 31 * result + speed.hashCode()
		result = 31 * result + aimDistance.hashCode()
		result = 31 * result + airTicks
		result = 31 * result + holdTicks
		result = 31 * result + lateralOffset.hashCode()
		if (via != null) result = 31 * result + via.hashCode()
		return result
	}

	internal fun outranks(
		other: LaunchSolution,
		exitSpeedWindow: ClosedFloatingPointRange<Double>?,
	): Boolean {
		if (exitSpeedWindow != null) {
			val mine = arc.exitSpeed in exitSpeedWindow
			val theirs = other.arc.exitSpeed in exitSpeedWindow
			if (mine != theirs) return mine
		}
		return margin > other.margin
	}

	companion object {

		val BEST_FIRST: Comparator<LaunchSolution> =
			compareByDescending<LaunchSolution> { it.margin }.thenBy { it.sprint }

		private const val LATERAL_MARGIN_WEIGHT = 0.25
		private const val SPEED_RESERVE_WEIGHT = 0.1
	}
}

object LaunchSolver {
	private val ballistics = BallisticProfile.VANILLA

	fun solve(
		from: Stance,
		to: Stance,
		modes: List<LaunchMode> = LaunchMode.entries,
		maxEntrySpeed: (LaunchMode) -> Double = { ballistics.momentumSpeed(it.sprint) },
		preferredEntrySpeed: (LaunchMode) -> Double = { ballistics.cruiseSpeed(it.sprint) },
		rise: Double = (to.y - from.y).toDouble(),
		exitSpeedWindow: ClosedFloatingPointRange<Double>? = null,
		catch: Boolean = false,
		via: Via? = null,
		landingShift: Double = 0.0,
		headroom: Double = Double.POSITIVE_INFINITY,
		landingRange: ClosedFloatingPointRange<Double>? = null,
		launchable: (Double) -> Boolean = { true },
		maxTicks: Int = BallisticProfile.MAX_ARC_TICKS,
		everyLaunch: Boolean = false,
		partialHold: Boolean = false,
		exact: Boolean = true,
		shift: Double = 0.0,
		touchdown: Boolean = exact,
	): List<LaunchSolution> {
		val spanX = (to.x - from.x).toDouble()
		val spanZ = (to.z - from.z).toDouble()
		val span = hypot(spanX, spanZ)
		if (span <= DEGENERATE_LENGTH) return emptyList()
		val dx = spanX - spanZ / span * shift
		val dz = spanZ + spanX / span * shift
		val length = hypot(dx, dz)
		val unitX = dx / length
		val unitZ = dz / length

		val lateral = max(lateralSlack(unitX, unitZ) - abs(shift), 0.0)
		val target = Stance(to.x - from.x, to.y - from.y, to.z - from.z)
		val landing = landingRange
			?: (if (via == null) landingWindow(0.5, 0.5, unitX, unitZ, target) else bentLandingWindow(ORIGIN, target, unitX, unitZ, via, landingShift))
			?: return emptyList()
		val window = if (catch) landing.start..Double.POSITIVE_INFINITY else landing
		val edge = if (!exact || catch) Double.NaN else if (via == null) edgeAlong(unitX, unitZ) else edgeAlong(via.x, via.z)

		return modes.filter { it.supports(rise) }.flatMap { mode ->
			val solve = ModeSolve(mode, rise, lateral, window, catch, maxEntrySpeed(mode), preferredEntrySpeed(mode), exitSpeedWindow, headroom, launchable, maxTicks, partialHold, edge, touchdown && !catch)
			val solutions = if (everyLaunch) solve.every(catch) else solve.solve(catch)
			solutions.map { if (via != null) it.copy(via = via, lateralOffset = landingShift) else if (shift != 0.0) it.copy(lateralOffset = shift) else it }
		}.sortedWith(LaunchSolution.BEST_FIRST)
	}

	private class ModeSolve(
		private val mode: LaunchMode,
		private val rise: Double,
		private val lateral: Double,
		private val window: ClosedFloatingPointRange<Double>,
		private val catch: Boolean,
		private val maxEntrySpeed: Double,
		private val preferredEntrySpeed: Double,
		private val exitSpeedWindow: ClosedFloatingPointRange<Double>?,
		private val headroom: Double,
		private val launchable: (Double) -> Boolean,
		private val maxTicks: Int,
		private val partialHold: Boolean,
		private val edge: Double,
		private val touchdown: Boolean,
	) {
		private val nearEdge = window.start + if (!touchdown && rise > 0.0) RISING_NEAR_EDGE_INSET else 0.0

		fun solve(catch: Boolean): List<LaunchSolution> {
			var standing: LaunchSolution? = null
			var fromEdge: LaunchSolution? = null
			forEachCandidate(catch) { candidate ->
				val current = if (candidate.edgeLaunch) fromEdge else standing
				if (current == null || candidate.outranks(current, exitSpeedWindow)) {
					if (candidate.edgeLaunch) fromEdge = candidate else standing = candidate
				}
			}
			return listOfNotNull(standing, fromEdge).map { released(it) }
		}

		fun every(catch: Boolean): List<LaunchSolution> = buildList { forEachCandidate(catch) { add(released(it)) } }

		private inline fun forEachCandidate(catch: Boolean, visit: (LaunchSolution) -> Unit) {
			val policies = if (mode.drops || exitSpeedWindow != null) listOf(true, false) else listOf(true)
			var found = false
			for (holdForward in policies) {
				val line = speedLine(mode, rise, holdForward, Int.MAX_VALUE, headroom, maxTicks, touchdown) ?: continue
				for (offset in launchOffsets(mode)) {
					if (!launchable(offset)) continue
					candidate(line, holdForward, Int.MAX_VALUE, offset, catch)?.let {
						found = true
						visit(it)
					}
				}
				if (mode.jumps && !edge.isNaN() && launchable(edge)) {
					candidate(line, holdForward, Int.MAX_VALUE, edge, catch, fromEdge = true)?.let {
						found = true
						visit(it)
					}
				}
			}
			if (found || !partialHold) return
			for (offset in launchOffsets(mode)) {
				if (launchable(offset)) partlyHeld(offset, catch)?.let(visit)
			}
		}

		private fun partlyHeld(offset: Double, catch: Boolean): LaunchSolution? {
			val held = speedLine(mode, rise, true, Int.MAX_VALUE, headroom, maxTicks, touchdown) ?: return null
			if (held.highest(window.endInclusive, offset) >= 0.0) return null
			var low = 0
			var high = ballistics.fly(mode, 0.0, rise, true, holdTicks = Int.MAX_VALUE, headroom = headroom, maxTicks = maxTicks)?.airTicks ?: return null
			while (low <= high) {
				val hold = (low + high) ushr 1
				val line = speedLine(mode, rise, true, hold, headroom, maxTicks, touchdown) ?: return null
				if (line.lowest(nearEdge, offset) > maxEntrySpeed) low = hold + 1
				else if (line.highest(window.endInclusive, offset) < 0.0) high = hold - 1
				else return candidate(line, true, hold, offset, catch)
			}
			return null
		}

		private fun candidate(
			straight: SpeedLine,
			holdForward: Boolean,
			holdTicks: Int,
			offset: Double,
			catch: Boolean,
			fromEdge: Boolean = false,
		): LaunchSolution? {
			val carry = if (fromEdge) 1.0 / ballistics.groundFriction else 0.0
			val line = straight.carried(carry)
			val low = max(line.lowest(nearEdge, offset), 0.0)
			val overshoot = line.highest(window.endInclusive, offset)
			val face = line.belowLip(window.start, offset)
			val high = minOf(overshoot, face, maxEntrySpeed)
			if (high < low) return null
			val settled = max(line.highest(nearEdge, offset), 0.0)
			val aimed = preferredSpeed(preferredEntrySpeed, min(settled, high), high, line.endSlope)
			val speed = when {
				catch -> high
				aimed in low..high -> aimed
				else -> preferredSpeed(preferredEntrySpeed, low, high, line.touchdownSlope)
			}
			val arc = ballistics.fly(mode, speed, rise, holdForward, holdTicks = holdTicks, headroom = headroom, maxTicks = maxTicks) ?: return null
			return LaunchSolution(
				mode = mode,
				launchOffset = offset + carry * speed,
				speed = speed,
				speedSlack = min(speed - low, high - speed),
				landingSlack = min((speed - low) * line.touchdownSlope, (high - speed) * if (face < overshoot) line.faceSlope else line.endSlope),
				speedReserve = if (maxEntrySpeed > 0.0) (maxEntrySpeed - speed) / maxEntrySpeed else 0.0,
				lateralSlack = lateral,
				holdForward = holdForward,
				arc = arc,
				holdTicks = holdTicks,
				headroom = headroom,
				edgeLaunch = fromEdge,
				minSpeed = low,
				maxSpeed = high,
			)
		}

		private fun released(solution: LaunchSolution): LaunchSolution {
			if (exitSpeedWindow == null) return solution
			if (solution.arc.exitSpeed <= exitSpeedWindow.endInclusive) return solution

			fun solveAt(hold: Int): LaunchSolution? {
				val line = speedLine(mode, rise, solution.holdForward, hold, headroom, maxTicks, touchdown) ?: return null
				val offset = if (solution.edgeLaunch) edge else solution.launchOffset
				return candidate(line, solution.holdForward, hold, offset, catch = false, fromEdge = solution.edgeLaunch)
					?.copy(speedReserve = solution.speedReserve)
			}

			var low = 0
			var high = solution.airTicks + 1
			var best: LaunchSolution? = null
			while (low <= high) {
				val mid = (low + high) / 2
				val candidate = solveAt(mid)
				if (candidate == null || candidate.arc.exitSpeed > exitSpeedWindow.endInclusive) {
					high = mid - 1
				} else {
					best = candidate
					low = mid + 1
				}
			}
			return best ?: solution
		}
	}

	private class SpeedLine(
		private val touchdownBase: Double,
		val touchdownSlope: Double,
		private val endBase: Double,
		val endSlope: Double,
		private val faceBase: Double,
		val faceSlope: Double,
	) {
		fun carried(carry: Double): SpeedLine =
			if (carry == 0.0) this else SpeedLine(touchdownBase, touchdownSlope + carry, endBase, endSlope + carry, faceBase, faceSlope + carry)

		fun lowest(near: Double, offset: Double): Double = (near - offset - touchdownBase) / touchdownSlope

		fun highest(far: Double, offset: Double): Double = (far - offset - endBase) / endSlope

		fun belowLip(near: Double, offset: Double): Double = if (faceBase.isNaN()) Double.POSITIVE_INFINITY else (near - offset - faceBase) / faceSlope
	}

	private fun speedLine(mode: LaunchMode, rise: Double, holdForward: Boolean, holdTicks: Int, headroom: Double, maxTicks: Int, touchdown: Boolean): SpeedLine? {
		val base = ballistics.fly(mode, 0.0, rise, holdForward, holdTicks = holdTicks, headroom = headroom, maxTicks = maxTicks) ?: return null
		val unit = ballistics.fly(mode, 1.0, rise, holdForward, holdTicks = holdTicks, headroom = headroom, maxTicks = maxTicks) ?: return null
		val endSlope = unit.distance - base.distance
		val touchdownBase = if (touchdown) base.touchdownDistance else base.distance
		val touchdownSlope = if (touchdown) unit.touchdownDistance - base.touchdownDistance else endSlope
		if (endSlope <= MIN_SPEED_SLOPE || touchdownSlope <= MIN_SPEED_SLOPE) return null
		val lastBelowLip = if (!touchdown) -1 else (base.heights.size - 2 downTo 0).firstOrNull { base.heights[it] < rise } ?: -1
		val faceBase = if (lastBelowLip < 0) Double.NaN else base.distances[lastBelowLip]
		val faceSlope = if (lastBelowLip < 0) 1.0 else unit.distances[lastBelowLip] - faceBase
		return SpeedLine(touchdownBase, touchdownSlope, base.distance, endSlope, faceBase, faceSlope)
	}

	private fun preferredSpeed(preferred: Double, low: Double, high: Double, slope: Double): Double {
		val halfWidth = (high - low) * 0.5
		val safety = LANDING_AIM_INSET / slope

		if (safety >= halfWidth) return low + halfWidth
		return preferred.coerceIn(low + safety, high - safety)
	}

	private fun bentLandingWindow(
		from: Stance,
		to: Stance,
		unitX: Double,
		unitZ: Double,
		via: Via,
		landingShift: Double,
	): ClosedFloatingPointRange<Double>? {
		val legX = to.x - from.x - unitZ * landingShift - via.x
		val legZ = to.z - from.z + unitX * landingShift - via.z
		val leg = hypot(legX, legZ)
		if (leg <= DEGENERATE_LENGTH) return null
		val bend = hypot(via.x, via.z)
		val window = landingWindow(from.x + 0.5 + via.x, from.z + 0.5 + via.z, legX / leg, legZ / leg, to) ?: return null
		val near = max(window.start, 0.0)
		return if (window.endInclusive > near) (near + bend)..(window.endInclusive + bend) else null
	}

	private fun landingWindow(
		originX: Double,
		originZ: Double,
		unitX: Double,
		unitZ: Double,
		to: Stance,
	): ClosedFloatingPointRange<Double>? {
		var near = Double.NEGATIVE_INFINITY
		var far = Double.POSITIVE_INFINITY

		for ((origin, unit, minimum) in listOf(
			Triple(originX, unitX, to.x.toDouble()),
			Triple(originZ, unitZ, to.z.toDouble()),
		)) {
			if (abs(unit) < AXIS_EPSILON) {
				if (origin < minimum - BODY_HALF_WIDTH || origin > minimum + 1.0 + BODY_HALF_WIDTH) return null
				continue
			}
			val first = (minimum - BODY_HALF_WIDTH - origin) / unit
			val second = (minimum + 1.0 + BODY_HALF_WIDTH - origin) / unit
			near = max(near, min(first, second))
			far = min(far, max(first, second))
		}

		return if (far - near > 0.0) near..far else null
	}

	private fun edgeAlong(directionX: Double, directionZ: Double): Double =
		(0.5 + BODY_HALF_WIDTH) * hypot(directionX, directionZ) / max(abs(directionX), abs(directionZ))

	private fun lateralSlack(unitX: Double, unitZ: Double): Double {
		val halfExtent = (abs(unitZ) + abs(unitX)) * 0.5
		return halfExtent - BODY_HALF_WIDTH
	}

	private fun launchOffsets(mode: LaunchMode): List<Double> =
		if (mode.drops) DROP_OFFSETS else LAUNCH_OFFSETS

	internal val LAUNCH_OFFSETS = listOf(0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.5 + BODY_HALF_WIDTH)

	private val DROP_OFFSETS = listOf(0.5 + BODY_HALF_WIDTH)

	internal const val LANDING_SAFETY_BLOCKS = 0.2

	private val ORIGIN = Stance(0, 0, 0)

	private const val RISING_NEAR_EDGE_INSET = 0.15

	private const val LANDING_AIM_INSET = LANDING_SAFETY_BLOCKS + BODY_HALF_WIDTH

	private const val AXIS_EPSILON = 1e-9

	private const val MIN_SPEED_SLOPE = 1e-9
}

