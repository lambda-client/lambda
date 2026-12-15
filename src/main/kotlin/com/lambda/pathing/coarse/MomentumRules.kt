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

package com.lambda.pathing.coarse

import com.lambda.pathing.coarse.edges.CoarseEdgeCache
import com.lambda.pathing.coarse.edges.EdgeVisitor
import com.lambda.pathing.coarse.edges.PendingFilter
import com.lambda.pathing.coarse.generators.ChainEdge
import com.lambda.pathing.coarse.generators.FallEdge
import com.lambda.pathing.coarse.graph.EdgeList
import com.lambda.pathing.coarse.graph.EdgeRelevance
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.movement.MeasuredMotion
import com.lambda.pathing.movement.MotionTemplate
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.Medium
import it.unimi.dsi.fastutil.doubles.DoubleArrayList
import it.unimi.dsi.fastutil.ints.IntArrayList
import java.util.function.LongToDoubleFunction

enum class SpeedClass {
	STOPPED, MOVING;

	companion object {

		private const val MOVING_THRESHOLD_BLOCKS_PER_TICK = 0.15

		fun of(speed: Double): SpeedClass =
			if (speed >= MOVING_THRESHOLD_BLOCKS_PER_TICK) MOVING else STOPPED
	}
}

internal class MomentumRules(private val templates: List<MotionTemplate>, sprint: Boolean = true) {

	private val departsStoppedOnly = BooleanArray(templates.size) { templates[it].movement in STOPPED_DEPARTURES }

	private val departsMovingOnly = BooleanArray(templates.size) { templates[it].momentumOnly }

	private val standingDepartures = PendingFilter { template -> !departsMovingOnly[template.id.value] }

	private val arrival = Array(templates.size) { if (templates[it].movement in STOPPED_ARRIVALS) SpeedClass.STOPPED else SpeedClass.MOVING }

	private val sharesNeighbor = templates.groupBy { listOf(it.dx, it.dy, it.dz, arrival[it.id.value].ordinal) }.values
		.filter { it.size > 1 }.flatten().let { shared -> BooleanArray(templates.size).also { flags -> shared.forEach { flags[it.id.value] = true } } }

	private val searchCaps = HeuristicCaps.of(templates)

	private val groundCaps = HeuristicCaps.of(templates.filter { it.bounceDrop == null })

	private val deferred = IntArrayList()

	private val deferredBounds = DoubleArrayList()

	fun progress(blocks: Double): Double = searchCaps.progress(blocks)

	fun heuristic(from: Long, to: Long, grounded: Boolean): Double = (if (grounded) groundCaps else searchCaps).estimate(
		PackedStance.unpackX(to) - PackedStance.unpackX(from),
		PackedStance.unpackY(to) - PackedStance.unpackY(from),
		PackedStance.unpackZ(to) - PackedStance.unpackZ(from),
	)

	private val startupLoss = MeasuredMotion.startupLossTicks(sprint)

	private val stopTicks = MeasuredMotion.stopTicks(sprint)

	private fun stoppedCost(template: Int, ticks: Double): Double =
		if (departsStoppedOnly[template]) ticks else ticks + startupLoss

	fun successors(edges: CoarseEdgeCache, node: Long, out: EdgeList, settledOnly: Boolean = false, value: LongToDoubleFunction? = null) {
		val speed = PackedStance.speed(node)
		if (speed == SpeedClass.MOVING) {
			out.add(PackedStance.withSpeed(node, SpeedClass.STOPPED), stopTicks)
		}
		val x = PackedStance.unpackX(node)
		val y = PackedStance.unpackY(node)
		val z = PackedStance.unpackZ(node)
		val slowdown = edges.floorSlowdown(x, y, z)
		val visitor = EdgeVisitor { template, ticks, standingStart ->
			val id = template.id.value
			if (speed == SpeedClass.MOVING && departsStoppedOnly[id]) return@EdgeVisitor
			if (speed == SpeedClass.STOPPED && !standingStart) return@EdgeVisitor
			val cost = when (speed) {
				SpeedClass.MOVING -> ticks * slowdown
				SpeedClass.STOPPED -> stoppedCost(id, ticks * slowdown)
			}
			val target = PackedStance.pack(x + template.dx, y + template.dy, z + template.dz, arrival[id])
			if (sharesNeighbor[id]) out.addMin(target, cost) else out.append(target, cost)
		}
		if (settledOnly) return edges.forEachSettledEdgeFrom(node, visitor)
		deferred.clear()
		deferredBounds.clear()
		val wanted = value?.let { values ->
			PendingFilter { template ->
				val id = template.id.value
				if (speed == SpeedClass.MOVING && departsStoppedOnly[id]) return@PendingFilter false
				if (speed == SpeedClass.STOPPED && departsMovingOnly[id]) return@PendingFilter false
				val target = values.applyAsDouble(PackedStance.pack(x + template.dx, y + template.dy, z + template.dz, arrival[id]))
				if (target < Double.POSITIVE_INFINITY) {
					val ticks = template.minimumTicks * slowdown
					deferred.add(id)
					deferredBounds.add(target + if (speed == SpeedClass.STOPPED) stoppedCost(id, ticks) else ticks)
				}
				false
			}
		}
		edges.forEachEdgeFrom(node, wanted ?: if (speed == SpeedClass.STOPPED) standingDepartures else null, visitor)
		edges.forEachFallFrom(node) { _, fall ->
			if (speed == SpeedClass.STOPPED && !fall.standingStart) return@forEachFallFrom
			val ticks = if (speed == SpeedClass.MOVING) fall.ticks else fall.ticks + startupLoss
			out.addMin(PackedStance.pack(x + fall.dx, y + fall.dy, z + fall.dz, fallArrival(fall)), fallCost(fall, ticks))
		}
		edges.forEachChainFrom(node) { _, chain ->
			val ticks = if (speed == SpeedClass.MOVING) chain.ticks else chain.ticks + startupLoss
			out.addMin(PackedStance.pack(x + chain.dx, y + chain.dy, z + chain.dz, SpeedClass.MOVING), chainCost(chain, ticks))
		}
		if (speed == SpeedClass.STOPPED) edges.forEachShaft(node) { dy, ticks ->
			out.addMin(PackedStance.pack(x, y + dy, z, SpeedClass.STOPPED), maxOf(ticks, groundCaps.estimate(0, dy, 0)))
		}
		if (value == null || deferred.isEmpty) return
		var best = Double.POSITIVE_INFINITY
		for (i in 0 until out.size) best = minOf(best, out.cost(i) + value.applyAsDouble(out.node(i)))
		for (i in 0 until deferred.size) if (deferredBounds.getDouble(i) < best) edges.settleFrom(node, deferred.getInt(i), visitor)
	}

	fun reachable(edges: CoarseEdgeCache, node: Long, out: EdgeList, settle: Boolean = false) {
		val speed = PackedStance.speed(node)
		if (speed == SpeedClass.MOVING) out.add(PackedStance.withSpeed(node, SpeedClass.STOPPED), 0.0)
		val x = PackedStance.unpackX(node)
		val y = PackedStance.unpackY(node)
		val z = PackedStance.unpackZ(node)
		fun departs(id: Int): Boolean = if (speed == SpeedClass.MOVING) !departsStoppedOnly[id] else !departsMovingOnly[id]
		val unsettled = PendingFilter { template ->
			val id = template.id.value
			if (departs(id)) out.addMin(PackedStance.pack(x + template.dx, y + template.dy, z + template.dz, arrival[id]), 0.0)
			false
		}
		edges.forEachEdgeFrom(node, if (settle) null else unsettled) { template, _, _ ->
			val id = template.id.value
			if (departs(id)) out.addMin(PackedStance.pack(x + template.dx, y + template.dy, z + template.dz, arrival[id]), 0.0)
		}
		edges.forEachFallFrom(node) { _, fall -> out.addMin(PackedStance.pack(x + fall.dx, y + fall.dy, z + fall.dz, fallArrival(fall)), 0.0) }
		edges.forEachChainFrom(node) { _, chain -> out.addMin(PackedStance.pack(x + chain.dx, y + chain.dy, z + chain.dz, SpeedClass.MOVING), 0.0) }
		if (speed == SpeedClass.STOPPED) edges.forEachShaft(node) { dy, _ -> out.addMin(PackedStance.pack(x, y + dy, z, SpeedClass.STOPPED), 0.0) }
	}

	fun predecessors(edges: CoarseEdgeCache, node: Long, out: EdgeList, relevance: EdgeRelevance? = null) {
		val speed = PackedStance.speed(node)
		if (speed == SpeedClass.STOPPED) {
			out.add(PackedStance.withSpeed(node, SpeedClass.MOVING), stopTicks)
		}
		val x = PackedStance.unpackX(node)
		val y = PackedStance.unpackY(node)
		val z = PackedStance.unpackZ(node)
		val pending = PendingFilter { template ->
			val id = template.id.value
			if (arrival[id] != speed) return@PendingFilter false
			if (relevance == null) return@PendingFilter true
			val originX = x - template.dx
			val originY = y - template.dy
			val originZ = z - template.dz
			val ticks = template.minimumTicks
			!departsStoppedOnly[id] && relevance.relevant(PackedStance.pack(originX, originY, originZ, SpeedClass.MOVING), ticks) ||
					relevance.relevant(PackedStance.pack(originX, originY, originZ, SpeedClass.STOPPED), stoppedCost(id, ticks))
		}
		edges.forEachEdgeTo(node, pending) { template, ticks, standingStart ->
			val id = template.id.value
			if (arrival[id] != speed) return@forEachEdgeTo
			val originX = x - template.dx
			val originY = y - template.dy
			val originZ = z - template.dz
			val shared = sharesNeighbor[id]
			val slowed = ticks * edges.floorSlowdown(originX, originY, originZ)
			if (!departsStoppedOnly[id]) {
				val origin = PackedStance.pack(originX, originY, originZ, SpeedClass.MOVING)
				if (shared) out.addMin(origin, slowed) else out.append(origin, slowed)
			}
			if (standingStart) {
				val origin = PackedStance.pack(originX, originY, originZ, SpeedClass.STOPPED)
				if (shared) out.addMin(origin, stoppedCost(id, slowed)) else out.append(origin, stoppedCost(id, slowed))
			}
		}
		edges.forEachFallTo(node) { origin, fall ->
			if (fallArrival(fall) != speed) return@forEachFallTo
			out.addMin(PackedStance.pack(origin, SpeedClass.MOVING), fallCost(fall, fall.ticks))
			if (fall.standingStart) out.addMin(PackedStance.pack(origin, SpeedClass.STOPPED), fallCost(fall, fall.ticks + startupLoss))
		}
		if (speed == SpeedClass.MOVING) edges.forEachChainTo(node) { origin, chain ->
			out.addMin(PackedStance.pack(origin, SpeedClass.MOVING), chainCost(chain, chain.ticks))
			out.addMin(PackedStance.pack(origin, SpeedClass.STOPPED), chainCost(chain, chain.ticks + startupLoss))
		}
		if (speed == SpeedClass.STOPPED) edges.forEachShaft(node) { dy, ticks ->
			out.addMin(PackedStance.pack(x, y + dy, z, SpeedClass.STOPPED), maxOf(ticks, groundCaps.estimate(0, -dy, 0)))
		}
	}

	fun recordPredecessors(edges: CoarseEdgeCache, node: Long, tape: PredecessorTape) {
		tape.clear()
		val speed = PackedStance.speed(node)
		val x = PackedStance.unpackX(node)
		val y = PackedStance.unpackY(node)
		val z = PackedStance.unpackZ(node)
		edges.forEachEdgeTo(node, PendingFilter { arrival[it.id.value] == speed }) { template, ticks, standingStart ->
			val id = template.id.value
			if (arrival[id] != speed) return@forEachEdgeTo
			tape.template(id, ticks * edges.floorSlowdown(x - template.dx, y - template.dy, z - template.dz), standingStart)
		}
		edges.forEachFallTo(node) { origin, fall ->
			if (fallArrival(fall) != speed) return@forEachFallTo
			tape.other(PackedStance.pack(origin, SpeedClass.MOVING), fallCost(fall, fall.ticks))
			if (fall.standingStart) tape.other(PackedStance.pack(origin, SpeedClass.STOPPED), fallCost(fall, fall.ticks + startupLoss))
		}
		if (speed == SpeedClass.MOVING) edges.forEachChainTo(node) { origin, chain ->
			tape.other(PackedStance.pack(origin, SpeedClass.MOVING), chainCost(chain, chain.ticks))
			tape.other(PackedStance.pack(origin, SpeedClass.STOPPED), chainCost(chain, chain.ticks + startupLoss))
		}
		if (speed == SpeedClass.STOPPED) edges.forEachShaft(node) { dy, ticks ->
			tape.other(PackedStance.pack(x, y + dy, z, SpeedClass.STOPPED), maxOf(ticks, groundCaps.estimate(0, -dy, 0)))
		}
	}

	fun replayPredecessors(tape: PredecessorTape, node: Long, out: EdgeList, relevance: EdgeRelevance? = null) {
		val speed = PackedStance.speed(node)
		if (speed == SpeedClass.STOPPED) {
			out.add(PackedStance.withSpeed(node, SpeedClass.MOVING), stopTicks)
		}
		val x = PackedStance.unpackX(node)
		val y = PackedStance.unpackY(node)
		val z = PackedStance.unpackZ(node)
		for (index in 0 until tape.templateCount) {
			val id = tape.templateAt(index)
			val template = templates[id]
			val originX = x - template.dx
			val originY = y - template.dy
			val originZ = z - template.dz
			if (relevance != null) {
				val ticks = template.minimumTicks
				val wanted = !departsStoppedOnly[id] && relevance.relevant(PackedStance.pack(originX, originY, originZ, SpeedClass.MOVING), ticks) ||
						relevance.relevant(PackedStance.pack(originX, originY, originZ, SpeedClass.STOPPED), stoppedCost(id, ticks))
				if (!wanted) continue
			}
			val shared = sharesNeighbor[id]
			val slowed = tape.ticksAt(index)
			if (!departsStoppedOnly[id]) {
				val origin = PackedStance.pack(originX, originY, originZ, SpeedClass.MOVING)
				if (shared) out.addMin(origin, slowed) else out.append(origin, slowed)
			}
			if (tape.standingAt(index)) {
				val origin = PackedStance.pack(originX, originY, originZ, SpeedClass.STOPPED)
				if (shared) out.addMin(origin, stoppedCost(id, slowed)) else out.append(origin, stoppedCost(id, slowed))
			}
		}
		for (index in 0 until tape.otherCount) out.addMin(tape.otherNode(index), tape.otherCost(index))
	}

	private fun fallArrival(fall: FallEdge): SpeedClass = if (fall.water) SpeedClass.STOPPED else SpeedClass.MOVING

	private fun fallCost(fall: FallEdge, ticks: Double): Double = maxOf(ticks, groundCaps.estimate(fall.dx, fall.dy, fall.dz))

	private fun chainCost(chain: ChainEdge, ticks: Double): Double = maxOf(ticks, groundCaps.estimate(chain.dx, chain.dy, chain.dz))

	companion object {

		private val STOPPED_DEPARTURES = setOf(MovementId.CLIMB, MovementId.SWIM, MovementId.EXIT_WATER, MovementId.DIVE)

		private val STOPPED_ARRIVALS = STOPPED_DEPARTURES + setOf(MovementId.STEP_UP, MovementId.LADDER_CATCH, MovementId.ENTER_WATER)

		fun departs(edge: CoarseEdge, speed: SpeedClass): Boolean = when (speed) {
			SpeedClass.MOVING -> edge.movement !in STOPPED_DEPARTURES
			SpeedClass.STOPPED -> edge.standingStart
		}

		fun price(edge: CoarseEdge, speed: SpeedClass): Double =
			if (speed == SpeedClass.MOVING || edge.movement in STOPPED_DEPARTURES) edge.lowerBoundTicks else edge.lowerBoundTicks + MeasuredMotion.startupLossTicks

		fun arrival(edge: CoarseEdge, view: CoarseVoxelView): SpeedClass = when {
			edge.movement in STOPPED_ARRIVALS -> SpeedClass.STOPPED
			edge.movement == MovementId.FALL && view.medium(edge.to.x, edge.to.y, edge.to.z) == Medium.WATER -> SpeedClass.STOPPED
			else -> SpeedClass.MOVING
		}
	}
}
