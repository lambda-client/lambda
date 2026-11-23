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

package com.lambda.pathing.render

import com.lambda.Lambda.mc
import com.lambda.config.blocks.PathingRenderConfig
import com.lambda.core.Loadable
import com.lambda.graphics.mc.LineDashStyle
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.pathing.api.PathingService
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.debug.PlanningDebugChannel
import com.lambda.pathing.search.SearchNodeRole
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.search.plan.TrajectoryPlan
import com.lambda.pathing.session.PathingSession.State
import com.lambda.pathing.session.Telemetry
import com.lambda.pathing.world.block.BlockPhysicsCapture
import com.lambda.pathing.world.edit.DoorRules
import com.lambda.util.math.lerp
import com.lambda.util.math.setAlpha
import it.unimi.dsi.fastutil.ints.IntArrayList
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import java.awt.Color

object PathingRenderer : Loadable {
	private val config get() = PathingService.renderConfig

	private var telemetry: Telemetry = Telemetry.EMPTY
	private var status: State = State.Idle

	init {
		immediateRenderer("Pathing", depthTest = { PathingService.renderConfig.depthTest }) {
			PlanningDebugChannel.treeWanted = config.enabled && config.renderSearchTree
			PlanningDebugChannel.graphWanted = config.enabled && config.renderGraph
			if (!config.enabled) return@immediateRenderer
			telemetry = PathingService.telemetry
			status = PathingService.status

			if (config.renderGraph) renderSearchGraph()
			if (config.renderSearchTree) renderSearchTree()
			if (config.renderPlanning) renderLivePlanning()
			val path = telemetry.published
			if (config.renderCoarseRoute) (path?.route ?: PlanningDebugChannel.coarseRoute)?.let { renderCoarseRoute(it) }
			if (path != null) {
				if (config.renderPlanGraph) renderPlanGraph(path.plan)
				if (config.renderTrajectory) renderTrajectory(path)
			}
			if (config.renderImprovements) renderImprovement()
			if (config.renderTrail) renderLiveTrail()
			if (config.renderGoal) renderGoal(path)
		}
	}

	private fun RenderBuilder.renderCoarseRoute(route: CoarseRoutePlan) {
		val width = px(config.coarseWidth)
		val edges = route.edges
		val truncated = route.goal != telemetry.published?.finalGoal
		var index = 0
		while (index < edges.size) {
			val edge = edges[index]
			val color = config.movementColor(edge.movement)
			val previous = edges.getOrNull(index - 1)
			if (previous == null || previous.movement != edge.movement) diamond(edge.from.center(COARSE_Y), MOVEMENT_MARK, color)
			if (edge.movement == MovementId.SWIM) {
				var end = index
				while (end + 1 < edges.size && edges[end + 1].movement == MovementId.SWIM) end++
				val stroke = simplified((index..end + 1).map { (if (it <= end) edges[it].from else edges[end].to).center(COARSE_Y) })
				val tail = truncated && end == edges.lastIndex
				polyline(stroke, if (tail) color.scaleAlpha(0.7) else color, width, if (tail) TAIL_DOTS else SKELETON_DASHES)
				index = end + 1
				continue
			}
			val tail = truncated && index == edges.lastIndex
			line(edge.from.center(COARSE_Y), edge.to.center(COARSE_Y), if (tail) color.scaleAlpha(0.7) else color, width, if (tail) TAIL_DOTS else SKELETON_DASHES)
			index++
		}
	}

	private fun simplified(points: List<Vec3d>): List<Vec3d> {
		if (points.size <= 2) return points
		val first = points.first()
		val last = points.last()
		var farthest = 0
		var distance = 0.0
		for (i in 1 until points.lastIndex) {
			val offset = offsetFromChord(points[i], first, last)
			if (offset > distance) {
				distance = offset
				farthest = i
			}
		}
		if (distance <= SWIM_ROUTE_TOLERANCE) return listOf(first, last)
		return simplified(points.subList(0, farthest + 1)).dropLast(1) + simplified(points.subList(farthest, points.size))
	}

	private fun offsetFromChord(point: Vec3d, from: Vec3d, to: Vec3d): Double {
		val dx = to.x - from.x
		val dz = to.z - from.z
		val length = kotlin.math.hypot(dx, dz)
		if (length < 1e-9) return kotlin.math.hypot(point.x - from.x, point.z - from.z)
		return kotlin.math.abs((point.x - from.x) * dz - (point.z - from.z) * dx) / length
	}

	private fun executedFrame(plan: TrajectoryPlan): Int = (status as? State.Executing)?.frame?.coerceIn(0, plan.frames.size) ?: 0

	private fun RenderBuilder.renderTrajectory(path: PublishedPath) {
		val plan = path.plan
		val frames = plan.frames
		if (frames.isEmpty()) return
		val cursor = executedFrame(plan)
		val outline = outlineOf(plan)
		fun at(index: Int): Vec3d = (if (index < 0) plan.initialState.position else frames[index].state.position).add(0.0, TAPE_Y, 0.0)
		val here = cursor - 1
		val from = (cursor - EXECUTED_TAIL_FRAMES).coerceAtLeast(0) - 1

		if (here > from) polyline(keptBetween(outline, from, here).map(::at), config.executedColor, px(config.trajectoryWidth / 2))

		val width = px(config.trajectoryWidth)
		val ahead = if (here < frames.lastIndex) keptBetween(outline, here, frames.lastIndex) else IntArray(0)
		val span = (frames.lastIndex - here).coerceAtLeast(1).toDouble()
		for (i in 0 until ahead.size - 1) {
			lineGradient(
				at(ahead[i]), config.trajectoryColor.fade((ahead[i] - here) / span),
				at(ahead[i + 1]), config.trajectoryColor.fade((ahead[i + 1] - here) / span),
				width,
			)
		}

		if (config.renderJumpMarkers) {
			for (index in cursor until frames.size) {
				if (plan.tape[index].jump) tick(frames[index].state.position.add(0.0, TAPE_Y, 0.0), JUMP_TICK_HEIGHT, config.jumpMarkerColor)
			}
		}

		if (config.renderUseMarkers) {
			for (index in cursor until frames.size) {
				val use = plan.tape[index].use ?: continue
				val eye = DoorRules.eye(if (index == 0) plan.initialState else frames[index - 1].state, plan.physicsProfile)
				lineGradient(eye, config.useMarkerColor.setAlpha(0.15), use.hit, config.useMarkerColor, px(RING_WIDTH * 2 / 3))
				diamond(use.hit, USE_MARK, config.useMarkerColor)
			}
			for (edit in plan.edits) {
				if (edit.frame < cursor) continue
				val cell = edit.cell
				for (box in cell.physics.rayShape.boundingBoxes) {
					box(box.offset(cell.x.toDouble(), cell.y.toDouble(), cell.z.toDouble())) {
						colors(config.useMarkerColor.setAlpha(USE_FILL_ALPHA), config.useMarkerColor)
						lineWidth = px(RING_WIDTH / 2)
					}
				}
			}
		}

		if (config.renderSplices) {
			path.spliceFrames.forEach { frame ->
				if (frame <= from) return@forEach
				frames.getOrNull(frame - 1)?.let { at ->
					diamond(at.state.position.add(0.0, TAPE_Y + 0.02, 0.0), SPLICE_MARK, config.spliceColor)
				}
			}
		}

		val end = at(frames.lastIndex)
		if (path.partial) {
			ring(end, 0.42, config.partialStopColor, px(RING_WIDTH), SKELETON_DASHES)
			ring(end, 0.26, config.partialStopColor.setAlpha(0.6), px(RING_WIDTH * 2 / 3))
		} else {
			ring(end, 0.38, config.stopColor, px(RING_WIDTH))
		}
	}

	private var outlinedPlan: TrajectoryPlan? = null
	private var outline = IntArray(0)

	private fun outlineOf(plan: TrajectoryPlan): IntArray {
		if (plan !== outlinedPlan) {
			outline = outline(plan.frames.size) { index -> if (index < 0) plan.initialState.position else plan.frames[index].state.position }
			outlinedPlan = plan
		}
		return outline
	}

	private fun outline(frames: Int, position: (Int) -> Vec3d): IntArray {
		val keep = BooleanArray(frames + 1)
		keep[0] = true
		keep[frames] = true
		val spans = IntArrayList()
		spans.add(-1)
		spans.add(frames - 1)
		while (!spans.isEmpty) {
			val to = spans.removeInt(spans.size - 1)
			val from = spans.removeInt(spans.size - 1)
			val start = position(from)
			val end = position(to)
			var farthest = from
			var distance = TAPE_OUTLINE_TOLERANCE
			for (index in from + 1 until to) {
				val offset = offsetFromSegment(position(index), start, end)
				if (offset > distance) {
					distance = offset
					farthest = index
				}
			}
			if (farthest == from) continue
			keep[farthest + 1] = true
			spans.add(from)
			spans.add(farthest)
			spans.add(farthest)
			spans.add(to)
		}
		return keep.indices.filter { keep[it] }.map { it - 1 }.toIntArray()
	}

	private fun keptBetween(outline: IntArray, from: Int, to: Int): IntArray {
		val first = outline.binarySearch(from).let { if (it >= 0) it + 1 else -it - 1 }
		val last = outline.binarySearch(to).let { if (it >= 0) it else -it - 1 }
		return intArrayOf(from) + outline.copyOfRange(first, last.coerceAtLeast(first)) + intArrayOf(to)
	}

	private fun offsetFromSegment(point: Vec3d, from: Vec3d, to: Vec3d): Double {
		val dx = to.x - from.x
		val dy = to.y - from.y
		val dz = to.z - from.z
		val lengthSquared = dx * dx + dy * dy + dz * dz
		val t = if (lengthSquared < 1e-12) 0.0 else
			(((point.x - from.x) * dx + (point.y - from.y) * dy + (point.z - from.z) * dz) / lengthSquared).coerceIn(0.0, 1.0)
		val ex = from.x + dx * t - point.x
		val ey = from.y + dy * t - point.y
		val ez = from.z + dz * t - point.z
		return kotlin.math.sqrt(ex * ex + ey * ey + ez * ez)
	}

	private fun RenderBuilder.renderImprovement() {
		val diffs = PlanningDebugChannel.improvements
		if (diffs.isEmpty()) return
		val width = px(config.trajectoryWidth + 2)
		diffs.forEachIndexed { index, diff ->
			val age = if (diffs.size > 1) 1.0 - index / (diffs.size - 1).toDouble() else 0.0
			val color = lerp(age, config.improvementRemovedColor, config.improvementOldestRemovedColor)
			diff.removed.forEach { polyline(it.map { point -> point.add(0.0, IMPROVEMENT_Y, 0.0) }, color, width) }
		}
		diffs.last().added.forEach { polyline(it.map { point -> point.add(0.0, IMPROVEMENT_Y, 0.0) }, config.improvementAddedColor, width) }
	}

	private fun RenderBuilder.renderLiveTrail() {
		val trail = telemetry.trail
		if (trail.size < 2) return
		val recent = trail.subList((trail.size - TRAIL_TAIL_POINTS).coerceAtLeast(0), trail.size)
		polyline(recent.map { it.add(0.0, TRAIL_Y, 0.0) }, config.trailColor, px(config.trailWidth))
	}


	private fun RenderBuilder.renderGoal(path: PublishedPath?) {
		val goal = path?.finalGoal ?: return
		val at = goal.center(GOAL_Y)
		ring(at, 0.5, config.goalColor, px(RING_WIDTH + 4))
		ring(at, 0.34, config.goalColor.setAlpha(0.45), px(RING_WIDTH * 2 / 3))
		lineGradient(at, config.goalColor, at.add(0.0, BEACON_HEIGHT, 0.0), config.goalColor.setAlpha(0.0), px(RING_WIDTH))
		if (path.route.goal != goal) {
			ring(path.route.goal.center(GOAL_Y), 0.3, config.partialStopColor.setAlpha(0.8), px(RING_WIDTH * 2 / 3), SKELETON_DASHES)
		}
	}

	private fun RenderBuilder.renderLivePlanning() {
		val refining = telemetry.published != null
		val width = px(maxOf(config.trajectoryWidth / 4, 1))
		PlanningDebugChannel.attempts.forEach { attempt ->
			if (attempt.points.size < 2) return@forEach
			val color = if (attempt.certified) config.attemptColor else config.rejectColor.setAlpha(0.3)
			polyline(attempt.points.map { it.add(0.0, ATTEMPT_Y, 0.0) }, if (refining) color.scaleAlpha(0.5) else color, width)
		}
		if (config.renderCandidates) {
			PlanningDebugChannel.candidateLines.forEach { candidate ->
				if (candidate.points.size < 2) return@forEach
				polyline(
					candidate.points.map { it.add(0.0, ATTEMPT_Y + 0.05, 0.0) },
					if (candidate.best) config.bestCandidateColor else config.candidateColor,
					px(if (candidate.best) maxOf(config.trajectoryWidth / 2, 1) else maxOf(config.trajectoryWidth / 5, 1)),
					if (candidate.best) null else OPTIMISTIC_DOTS,
				)
			}
		}
	}

	private fun RenderBuilder.renderPlanGraph(plan: TrajectoryPlan) {
		if (plan.segments.isEmpty()) return
		val width = px(maxOf(config.trajectoryWidth * 2 / 3, 1))
		val from = (executedFrame(plan) - EXECUTED_TAIL_FRAMES).coerceAtLeast(0)
		val shown = plan.segments.filter { it.endFrame > from }

		if (config.renderPlanGraphPace) {
			shown.forEach { segment ->
				val points = ArrayList<Vec3d>(segment.frameCount + 1)
				points += segment.entry.position.add(0.0, PLAN_GRAPH_Y, 0.0)
				for (frame in segment.startFrame until segment.endFrame) {
					plan.frames.getOrNull(frame)?.let { points += it.state.position.add(0.0, PLAN_GRAPH_Y, 0.0) }
				}
				if (points.size < 2) return@forEach
				val blocks = segment.entry.position.distanceTo(segment.exit.position)
				val perBlock = if (blocks > 0.05) segment.frameCount / blocks else FRAMES_PER_BLOCK_WORST
				val heat = ((perBlock - FRAMES_PER_BLOCK_IDEAL) / (FRAMES_PER_BLOCK_WORST - FRAMES_PER_BLOCK_IDEAL)).coerceIn(0.0, 1.0)
				polyline(points, lerp(heat, config.segmentFastColor, config.segmentSlowColor), width)
			}
		}

		if (from == 0) junction(plan.initialState.position, settled = true)
		shown.forEach { junction(it.exit.position, it.settledExit) }
	}

	private fun RenderBuilder.junction(position: Vec3d, settled: Boolean) {
		val color = if (settled) config.junctionColor else config.unsettledJunctionColor
		val size = if (settled) config.junctionSize else config.junctionSize * 0.7
		diamond(position.add(0.0, PLAN_GRAPH_Y, 0.0), size, color)
	}

	private fun roleColor(role: SearchNodeRole): Color = when (role) {
		SearchNodeRole.SPINE -> config.spineColor
		SearchNodeRole.BEST -> config.treeBestColor
		SearchNodeRole.OPEN -> config.treeOpenColor
		SearchNodeRole.PARKED -> config.treeParkedColor
		SearchNodeRole.SPENT -> config.treeSpentColor
		SearchNodeRole.INTERIOR -> config.treeInteriorColor
	}

	private fun RenderBuilder.renderSearchTree() {
		val tree = PlanningDebugChannel.tree ?: return
		val base = maxOf(config.searchTreeWidth, 1)
		fun width(role: SearchNodeRole) = px(
			when (role) {
				SearchNodeRole.SPINE -> base * 2
				SearchNodeRole.BEST -> base * 3 / 2
				SearchNodeRole.OPEN -> base
				SearchNodeRole.PARKED -> maxOf(base * 2 / 3, 1)
				else -> maxOf(base / 2, 1)
			},
		)

		fun dash(role: SearchNodeRole): LineDashStyle? = when (role) {
			SearchNodeRole.BEST -> RIVAL_DASHES
			SearchNodeRole.PARKED -> OPTIMISTIC_DOTS
			else -> null
		}
		TREE_DRAW_ORDER.forEach { role ->
			if (role == SearchNodeRole.SPINE && config.renderTrajectory) return@forEach
			val color = roleColor(role)
			tree.edges.forEach { edge ->
				if (edge.role != role) return@forEach
				if (edge.trace.isEmpty()) {
					if (edge.from.distanceTo(edge.to) <= MAX_CHORD_BLOCKS) {
						line(edge.from.add(0.0, TREE_Y, 0.0), edge.to.add(0.0, TREE_Y, 0.0), color.scaleAlpha(0.5), width(role), dash(role))
					}
					return@forEach
				}
				val points = ArrayList<Vec3d>(edge.trace.size + 2)
				points += edge.from.add(0.0, TREE_Y, 0.0)
				edge.trace.forEach { points += it.add(0.0, TREE_Y, 0.0) }
				points += edge.to.add(0.0, TREE_Y, 0.0)
				polyline(points, color, width(role), dash(role))
			}
		}
		if (config.renderSearchTreeNodes) {
			tree.nodes.forEach { node ->
				when (node.role) {
					SearchNodeRole.OPEN, SearchNodeRole.BEST -> diamond(node.position.add(0.0, TREE_Y, 0.0), config.searchTreeNodeSize, roleColor(node.role))
					SearchNodeRole.PARKED -> diamond(node.position.add(0.0, TREE_Y, 0.0), config.searchTreeNodeSize * 0.7, roleColor(node.role))
					else -> Unit
				}
			}
		}
	}

	private fun RenderBuilder.renderSearchGraph() {
		val sample = PlanningDebugChannel.graph ?: return
		if (sample.nodes.isEmpty()) return
		val span = sample.dearest - sample.cheapest
		fun shade(cost: Double): Color = when {
			!cost.isFinite() -> config.graphUnreachableColor
			span <= 0.0 -> config.graphNearColor
			else -> lerp((cost - sample.cheapest) / span, config.graphNearColor, config.graphFarColor)
		}

		val size = config.graphNodeSize
		if (config.renderGraphCells) {
			sample.nodes.forEach { node ->
				tile(node.pos.add(0.0, GRAPH_Y, 0.0), size, shade(node.cost), if (node.cost.isFinite()) TILE_ALPHA else TILE_ALPHA * 0.6)
			}
		}

		if (config.renderGraphEdges) {
			val base = maxOf(config.graphEdgeWidth, 1)
			val faint = px(maxOf(base / 2, 1))
			val bright = px(base)

			sample.edges.forEach { edge ->
				if (edge.policy) return@forEach
				val color = edge.movement?.let { config.movementColor(it) } ?: config.unknownMovementColor
				line(
					edge.from.add(0.0, GRAPH_EDGE_Y, 0.0), edge.to.add(0.0, GRAPH_EDGE_Y, 0.0),
					color.setAlpha(EXPLORED_EDGE_ALPHA), faint,
				)
			}
			sample.edges.forEach { edge ->
				if (!edge.policy) return@forEach
				val color = edge.movement?.let { config.movementColor(it) } ?: config.unknownMovementColor
				lineGradient(
					edge.from.add(0.0, GRAPH_EDGE_Y + 0.01, 0.0), color.setAlpha(0.35),
					edge.to.add(0.0, GRAPH_EDGE_Y + 0.01, 0.0), color,
					bright,
				)
			}
		}

		sample.nodes.forEach { node ->
			val at = node.pos.add(0.0, GRAPH_EDGE_Y + 0.02, 0.0)
			when {
				node.anchor -> {
					diamond(at, size * 0.7, config.graphAnchorColor)
					lineGradient(at, config.graphAnchorColor, at.add(0.0, ANCHOR_BEACON_HEIGHT, 0.0), config.graphAnchorColor.setAlpha(0.0), px(RING_WIDTH * 2 / 3))
				}
				node.frontier && config.renderGraphFrontier -> ring(at, size * 0.35, config.graphFrontierColor, px(RING_WIDTH / 2))
			}
		}
	}

	private fun RenderBuilder.tile(pos: Vec3d, size: Double, color: Color, alpha: Double) {
		val h = size * 0.5
		filledQuad(
			Vec3d(pos.x - h, pos.y, pos.z - h), Vec3d(pos.x - h, pos.y, pos.z + h),
			Vec3d(pos.x + h, pos.y, pos.z + h), Vec3d(pos.x + h, pos.y, pos.z - h),
			color.setAlpha(alpha),
		)
	}

	private fun RenderBuilder.diamond(pos: Vec3d, size: Double, color: Color) {
		val h = size * 0.5
		filledQuad(
			Vec3d(pos.x, pos.y, pos.z - h), Vec3d(pos.x - h, pos.y, pos.z),
			Vec3d(pos.x, pos.y, pos.z + h), Vec3d(pos.x + h, pos.y, pos.z),
			color.setAlpha(0.6),
		)
		polyline(
			listOf(
				Vec3d(pos.x, pos.y, pos.z - h), Vec3d(pos.x - h, pos.y, pos.z),
				Vec3d(pos.x, pos.y, pos.z + h), Vec3d(pos.x + h, pos.y, pos.z), Vec3d(pos.x, pos.y, pos.z - h),
			),
			color, px(RING_WIDTH / 2),
		)
	}

	private fun RenderBuilder.ring(pos: Vec3d, radius: Double, color: Color, width: Float, dash: LineDashStyle? = null) =
		circleLine(pos, radius, color, width, segments = 28, dashStyle = dash)

	private fun RenderBuilder.tick(pos: Vec3d, height: Double, color: Color) =
		lineGradient(pos, color, pos.add(0.0, height, 0.0), color.setAlpha(0.15), px(RING_WIDTH * 2 / 3))

	private fun px(pixels: Int): Float = -pixels * 0.00005f

	private fun Color.fade(t: Double): Color = setAlpha((alpha / 255.0) * (1.0 - AHEAD_FADE * t.coerceIn(0.0, 1.0)))

	private fun Color.scaleAlpha(factor: Double): Color = setAlpha((alpha / 255.0) * factor)

	private fun Stance.center(yOffset: Double): Vec3d {
		val world = mc.world
		val support = world?.let {
			val pos = BlockPos(x, y - 1, z)
			BlockPhysicsCapture.coarseVoxelOf(it.getBlockState(pos).getCollisionShape(it, pos))
		}
		return Vec3d(x + 0.5, y + (support?.surfaceOffset ?: 0.0) + yOffset, z + 0.5)
	}

	private val TREE_DRAW_ORDER = listOf(
		SearchNodeRole.INTERIOR, SearchNodeRole.SPENT, SearchNodeRole.PARKED,
		SearchNodeRole.OPEN, SearchNodeRole.BEST, SearchNodeRole.SPINE,
	)

	private val SKELETON_DASHES = LineDashStyle(dashLength = 0.45f, gapLength = 0.2f)
	private val TAIL_DOTS = LineDashStyle(dashLength = 0.15f, gapLength = 0.2f)
	private val OPTIMISTIC_DOTS = LineDashStyle(dashLength = 0.2f, gapLength = 0.2f)
	private val RIVAL_DASHES = LineDashStyle(dashLength = 0.3f, gapLength = 0.15f)

	private const val EXECUTED_TAIL_FRAMES = 400
	private const val TRAIL_TAIL_POINTS = 400
	private const val SWIM_ROUTE_TOLERANCE = 1.5
	private const val TAPE_OUTLINE_TOLERANCE = 0.02

	private const val FRAMES_PER_BLOCK_IDEAL = 3.6
	private const val FRAMES_PER_BLOCK_WORST = 14.0

	private const val AHEAD_FADE = 0.5

	private const val TILE_ALPHA = 0.34
	private const val EXPLORED_EDGE_ALPHA = 0.28

	private const val MAX_CHORD_BLOCKS = 3.0

	private const val RING_WIDTH = 14
	private const val MOVEMENT_MARK = 0.2
	private const val SPLICE_MARK = 0.12
	private const val USE_MARK = 0.16
	private const val USE_FILL_ALPHA = 0.18
	private const val JUMP_TICK_HEIGHT = 0.4
	private const val BEACON_HEIGHT = 6.0
	private const val ANCHOR_BEACON_HEIGHT = 1.5

	private const val GRAPH_Y = 0.02
	private const val GRAPH_EDGE_Y = 0.04
	private const val TREE_Y = 0.06
	private const val ATTEMPT_Y = 0.08
	private const val COARSE_Y = 0.07
	private const val PLAN_GRAPH_Y = 0.16
	private const val TAPE_Y = 0.11
	private const val TRAIL_Y = 0.13
	private const val IMPROVEMENT_Y = 0.12
	private const val GOAL_Y = 0.03
}

internal fun PathingRenderConfig.movementColor(movement: MovementId): Color = when (movement) {
	MovementId.WALK -> walkColor
	MovementId.STEP_UP -> stepUpColor
	MovementId.WALK_OFF -> walkOffColor
	MovementId.DROP -> dropColor
	MovementId.JUMP, MovementId.NEO -> jumpColor
	MovementId.BOUNCE -> bounceColor
	MovementId.CLIMB, MovementId.LADDER_CATCH -> climbColor
	MovementId.SWIM, MovementId.ENTER_WATER, MovementId.EXIT_WATER -> swimColor
	else -> unknownMovementColor
}
