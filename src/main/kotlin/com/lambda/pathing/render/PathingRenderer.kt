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

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sqrt
import com.lambda.pathing.debug.GraphEdge
import com.lambda.pathing.debug.GraphNode
import com.lambda.pathing.debug.GraphSample
import com.lambda.util.extension.tickDelta
import com.lambda.graphics.mc.renderer.BloomRenderer.Companion.bloomRenderer
import com.lambda.graphics.mc.CachedTubes
import com.lambda.graphics.mc.TubeKind
import com.lambda.graphics.mc.TubeMotion
import com.lambda.graphics.mc.TubeTrack
import com.lambda.graphics.mc.renderer.TubeRenderer.Companion.tubeRenderer
import kotlin.math.ceil
import kotlin.math.acos
import com.lambda.graphics.mc.LineStyle
import com.lambda.pathing.physics.Vanilla
import net.minecraft.client.MinecraftClient
import kotlin.math.abs
import com.lambda.Lambda.mc
import com.lambda.config.blocks.PathingRenderConfig
import com.lambda.core.Loadable
import com.lambda.graphics.mc.LineDashStyle
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.builder.filledQuad
import com.lambda.graphics.mc.builder.line
import com.lambda.graphics.mc.builder.lineGradient
import com.lambda.graphics.mc.builder.polyline
import com.lambda.graphics.mc.builder.tubePolyline
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.pathing.api.PathingService
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.goal.GoalScene
import com.lambda.pathing.goal.StanceGoal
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
			if (!config.enabled) return@immediateRenderer
			telemetry = PathingService.telemetry
			status = PathingService.status
			tapePath = null
			tapeMotion = TubeMotion.STILL
			strokes.clear()
			bloomStrokes.clear()
			tapeEndTime = null

			if (config.renderFlow) renderField()
			if (config.renderGraph) renderSearchGraph()
			if (config.renderSearchTree) renderSearchTree()
			if (config.renderPlanning || config.renderCandidates) renderLivePlanning()
			val path = telemetry.published
			if (config.renderCoarseRoute) (path?.route ?: PathingService.diagnostics?.coarseRoute)?.let { renderCoarseRoute(it) }
			if (path != null) {
				if (config.renderPlanGraph) renderPlanGraph(path.plan)
				if (config.renderTrajectory) renderTrajectory(path)
			}
			if (config.renderImprovements) renderImprovement()
			if (config.renderTrail) renderLiveTrail()
			if (config.renderGoal) renderGoal(path)
			if (config.renderEntities) renderEntities()
			if (config.renderEvents) renderEvents()
			tapeMotion = tapeMotion.copy(fades = optionFades)
		}
		tubeRenderer(
			"Pathing Tape", depthTest = { config.depthTest }, motion = { tapeMotion },
			cached = listOf(CachedTubes(::fieldRevision) { cachedRivers() }, CachedTubes(::tapeRevision) { cachedTape() }, CachedTubes(::optionsRevision) { cachedOptions() }),
		) {
			if (!config.enabled) return@tubeRenderer
			for (stroke in strokes) {
				tubePolyline(
					stroke.points, { stroke.colors[it] }, stroke.width, style = stroke.style ?: LineStyle(),
					widthAt = stroke.widths?.let { widths -> { widths[it] } }, time = stroke.times?.let { times -> { times[it] } },
				)
			}
		}
		bloomRenderer(
			"Pathing Bloom", depthTest = { config.depthTest }, radius = { config.bloomRadius * MinecraftClient.getInstance().window.framebufferHeight / BLOOM_REFERENCE_HEIGHT },
			motion = { tapeMotion }, cached = listOf(CachedTubes(::tapeRevision) { cachedBloom() }),
		) {
			if (!config.enabled || !config.glow || !config.bloom) return@bloomRenderer
			for (stroke in bloomStrokes) tubePolyline(stroke.points, { stroke.colors[it] }, stroke.width, style = stroke.style ?: LineStyle())
		}
		immediateRenderer("Pathing Occluded") {
			if (!config.enabled || !config.depthTest || !config.renderOccluded) return@immediateRenderer
			val path = PathingService.telemetry.published ?: return@immediateRenderer
			if (config.renderTrajectory) renderOccludedTrajectory(path, PathingService.status)
			if (config.renderGoal) ring(path.finalGoal.center(GOAL_Y), GOAL_RADIUS, config.goalColor.scaleAlpha(OCCLUDED_ALPHA), px(RING_WIDTH))
		}
	}

	private class Ghost(val points: List<Vec3d>, val startedNanos: Long)

	private class Stroke(
		val points: List<Vec3d>,
		val colors: List<Color>,
		val width: Float,
		val style: LineStyle?,
		val widths: List<Float>?,
		val times: List<Double>?,
	)

	private val strokes = ArrayList<Stroke>()

	private val bloomStrokes = ArrayList<Stroke>()

	private fun stroke(
		points: List<Vec3d>,
		color: (Int) -> Color,
		width: Float,
		style: LineStyle?,
		widthAt: ((Int) -> Float)? = null,
		time: ((Int) -> Double)? = null,
	) {
		if (points.size < 2) return
		strokes += Stroke(points, points.indices.map(color), width, style, widthAt?.let { points.indices.map(it) }, time?.let { points.indices.map(it) })
	}

	private var shownPath: PublishedPath? = null
	private var shownCursor = 0

	private var motionPlan: TrajectoryPlan? = null
	private var motionBase = 0
	private var offsets = DoubleArray(0)
	private var drifts = DoubleArray(0)
	private var changedAt = LongArray(0)
	private var moving = false
	private var motionNanos = 0L
	private var widestOffset = 0.0
	private var widestDrift = 0.0
	private var springHeld = 1.0
	private var springDrift = 0.0
	private var springSlowing = 1.0
	private var springPull = 0.0
	private var ghost: Ghost? = null
	private var front = Double.MAX_VALUE
	private var frontSpeed = 0.0
	private var frontNanos = 0L

	private fun planned(plan: TrajectoryPlan, index: Int): Vec3d = if (index < 0) plan.initialState.position else plan.frames[index].state.position

	private fun springing(plan: TrajectoryPlan, slot: Int): Boolean = moving && plan === motionPlan && slot in changedAt.indices

	private fun shown(plan: TrajectoryPlan, index: Int): Vec3d {
		val slot = index - motionBase
		val target = planned(plan, index)
		if (!springing(plan, slot)) return target
		return Vec3d(
			target.x + offsets[slot * 3] * springHeld + drifts[slot * 3] * springDrift,
			target.y + offsets[slot * 3 + 1] * springHeld + drifts[slot * 3 + 1] * springDrift,
			target.z + offsets[slot * 3 + 2] * springHeld + drifts[slot * 3 + 2] * springDrift,
		)
	}

	private fun velocity(slot: Int, axis: Int): Double =
		drifts[slot * 3 + axis] * springSlowing + offsets[slot * 3 + axis] * springPull

	private fun advanceSpring(now: Long) {
		val t = ((now - motionNanos) / 1.0e9).coerceAtLeast(0.0)
		val omega = 2.0 / MORPH_SECONDS
		val decay = exp(-omega * t)
		springHeld = (1.0 + omega * t) * decay
		springDrift = t * decay
		springSlowing = (1.0 - omega * t) * decay
		springPull = -omega * omega * t * decay
	}

	private fun regrow(plan: TrajectoryPlan, from: Int, now: Long) {
		front = minOf(front, from.toDouble())
		frontSpeed = maxOf(MIN_FRONT_FRAMES_PER_SECOND, (plan.frames.size - from) / REGROW_SECONDS)
		frontNanos = now
	}

	private fun appear(plan: TrajectoryPlan, cursor: Int, now: Long) {
		val base = (cursor - 1).coerceAtLeast(0)
		val count = (plan.frames.size - base).coerceAtLeast(0)
		motionPlan = plan
		motionBase = base
		offsets = DoubleArray(count * 3)
		drifts = DoubleArray(count * 3)
		changedAt = LongArray(count) { now }
		moving = false
		motionNanos = now
		advanceSpring(now)
		front = Double.MAX_VALUE
		regrow(plan, base, now)
	}

	private fun retarget(old: TrajectoryPlan, plan: TrajectoryPlan, cursor: Int, now: Long) {
		if (moving) advanceSpring(now)
		val shift = if (cursor >= shownCursor && cursor - shownCursor <= TIMELINE_SLACK_FRAMES) 0 else shownCursor - cursor
		val base = (cursor - 1).coerceAtLeast(0)
		val count = (plan.frames.size - base).coerceAtLeast(0)
		var fork = -1
		var furthest = 0.0
		for (slot in 0 until count) {
			val oldIndex = base + slot + shift
			if (oldIndex !in old.frames.indices) continue
			val moved = shown(old, oldIndex).distanceTo(plan.frames[base + slot].state.position)
			if (moved > SAME_BLOCKS && fork < 0) fork = base + slot
			furthest = maxOf(furthest, moved)
		}
		val regrown = fork >= 0 && furthest > SLIDE_BLOCKS
		val nextOffsets = DoubleArray(count * 3)
		val nextDrifts = DoubleArray(count * 3)
		val nextChanged = LongArray(count)
		val dropped = ArrayList<Vec3d>()
		var busy = false
		var widest = 0.0
		var fastest = 0.0
		for (slot in 0 until count) {
			val index = base + slot
			val target = plan.frames[index].state.position
			val oldIndex = index + shift
			if (oldIndex !in old.frames.indices) {
				nextChanged[slot] = now
				continue
			}
			val was = shown(old, oldIndex)
			val oldSlot = oldIndex - motionBase
			val tracked = old === motionPlan && oldSlot in changedAt.indices
			if (regrown && index >= fork) {
				dropped += was.add(0.0, TAPE_Y, 0.0)
				nextChanged[slot] = now
				continue
			}
			nextOffsets[slot * 3] = was.x - target.x
			nextOffsets[slot * 3 + 1] = was.y - target.y
			nextOffsets[slot * 3 + 2] = was.z - target.z
			if (tracked && moving) for (axis in 0..2) nextDrifts[slot * 3 + axis] = velocity(oldSlot, axis)
			for (axis in 0..2) {
				widest = maxOf(widest, abs(nextOffsets[slot * 3 + axis]))
				fastest = maxOf(fastest, abs(nextDrifts[slot * 3 + axis]))
			}
			nextChanged[slot] = if (was.distanceTo(target) > FIRM_KEEP_BLOCKS) now else if (tracked) changedAt[oldSlot] else 0L
			if (was != target || tracked && moving) busy = true
		}
		if (front != Double.MAX_VALUE) front -= shift
		if (regrown) {
			if (dropped.size >= 2) ghost = Ghost(dropped, now)
			regrow(plan, fork, now)
		}
		motionPlan = plan
		motionBase = base
		offsets = nextOffsets
		drifts = nextDrifts
		changedAt = nextChanged
		widestOffset = widest
		widestDrift = fastest
		moving = busy
		motionNanos = now
		advanceSpring(now)
	}

	private fun settle(plan: TrajectoryPlan, now: Long) {
		if (plan !== motionPlan) return
		if (moving) {
			advanceSpring(now)
			val reach = springHeld * widestOffset + springDrift * widestDrift
			val pace = abs(springSlowing) * widestDrift + abs(springPull) * widestOffset
			moving = reach > SETTLED_BLOCKS || pace > SETTLED_SPEED
		}
		if (front != Double.MAX_VALUE) {
			front += ((now - frontNanos) / 1.0e9).coerceIn(0.0, MAX_STEP_SECONDS) * frontSpeed
			if (front >= plan.frames.size) front = Double.MAX_VALUE
		}
		frontNanos = now
	}

	private fun track(path: PublishedPath, cursor: Int, now: Long) {
		val plan = path.plan
		val previous = shownPath
		if (previous !== path) {
			val old = previous?.plan
			if (!config.transitions) {
				moving = false
				motionPlan = null
				ghost = null
				front = Double.MAX_VALUE
			} else if (old == null) {
				appear(plan, cursor, now)
			} else {
				retarget(old, plan, cursor, now)
			}
			shownPath = path
			shownCursor = cursor
			return
		}
		shownCursor = cursor
	}

	private fun turnDegrees(a: Vec3d, b: Vec3d, c: Vec3d): Double {
		val first = b.subtract(a)
		val second = c.subtract(b)
		val lengths = first.length() * second.length()
		if (lengths < 1.0e-12) return 0.0
		return Math.toDegrees(acos((first.dotProduct(second) / lengths).coerceIn(-1.0, 1.0)))
	}

	private fun spline(before: Vec3d, from: Vec3d, to: Vec3d, after: Vec3d, t: Double): Vec3d {
		val t2 = t * t
		val t3 = t2 * t
		fun axis(a: Double, b: Double, c: Double, d: Double): Double =
			0.5 * (2.0 * b + (c - a) * t + (2.0 * a - 5.0 * b + 4.0 * c - d) * t2 + (3.0 * b - a - 3.0 * c + d) * t3)
		return Vec3d(axis(before.x, from.x, to.x, after.x), axis(before.y, from.y, to.y, after.y), axis(before.z, from.z, to.z, after.z))
	}

	private inline fun smoothInto(points: ArrayList<Vec3d>, stamps: ArrayList<Double>, first: Int, last: Int, lastIndex: Int, at: (Int) -> Vec3d) {
		for (frame in first until last) {
			val from = at(frame)
			val to = at(frame + 1)
			val before = at(maxOf(frame - 1, -1)).takeIf { turnDegrees(it, from, to) < CUSP_DEGREES } ?: from
			val after = at(minOf(frame + 2, lastIndex)).takeIf { turnDegrees(from, to, it) < CUSP_DEGREES } ?: to
			val steps = ceil(maxOf(turnDegrees(before, from, to), turnDegrees(from, to, after)) / SMOOTH_DEGREES).toInt().coerceIn(1, SMOOTH_STEPS)
			for (step in 0 until steps) {
				val t = step / steps.toDouble()
				points += if (step == 0) from else spline(before, from, to, after, t)
				stamps += frame + t
			}
		}
	}

	private fun RenderBuilder.renderOccludedTrajectory(path: PublishedPath, status: State) {
		val plan = path.plan
		val frames = plan.frames
		if (frames.isEmpty()) return
		val here = ((status as? State.Executing)?.frame?.coerceIn(0, frames.size) ?: 0) - 1
		if (here >= frames.lastIndex) return
		val ahead = keptBetween(outlineOf(plan), here, frames.lastIndex)
		val points = ahead.map { index -> (if (index < 0) plan.initialState.position else frames[index].state.position).add(0.0, TAPE_Y, 0.0) }
		polyline(points, config.trajectoryColor.scaleAlpha(OCCLUDED_ALPHA), px(maxOf(config.trajectoryWidth / 2, 1)), OPTIMISTIC_DOTS)
	}

	private var surfacedRoute: CoarseRoutePlan? = null
	private val surfaces = HashMap<Stance, Vec3d>()

	private fun Stance.routeCenter(): Vec3d = surfaces.getOrPut(this) { center(COARSE_Y) }

	private fun RenderBuilder.renderCoarseRoute(route: CoarseRoutePlan) {
		if (route !== surfacedRoute) {
			surfacedRoute = route
			surfaces.clear()
		}
		val width = px(config.coarseWidth)
		val edges = route.edges
		val truncated = route.goal != telemetry.published?.finalGoal
		var index = 0
		while (index < edges.size) {
			val edge = edges[index]
			val color = config.movementColor(edge.movement)
			val previous = edges.getOrNull(index - 1)
			if (previous == null || previous.movement != edge.movement) diamond(edge.from.routeCenter(), MOVEMENT_MARK, color)
			if (edge.movement == MovementId.SWIM) {
				var end = index
				while (end + 1 < edges.size && edges[end + 1].movement == MovementId.SWIM) end++
				val stroke = simplified((index..end + 1).map { (if (it <= end) edges[it].from else edges[end].to).routeCenter() })
				val tail = truncated && end == edges.lastIndex
				polyline(stroke, if (tail) color.scaleAlpha(0.7) else color, width, if (tail) TAIL_DOTS else skeleton())
				index = end + 1
				continue
			}
			val tail = truncated && index == edges.lastIndex
			line(edge.from.routeCenter(), edge.to.routeCenter(), if (tail) color.scaleAlpha(0.7) else color, width, if (tail) TAIL_DOTS else skeleton())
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
		val now = System.nanoTime()
		track(path, cursor, now)
		settle(plan, now)
		ghost?.let { fading ->
			val age = ((now - fading.startedNanos) / RETRACT_NANOS.toDouble()).coerceIn(0.0, 1.0)
			val kept = (fading.points.size * (1.0 - age) * (1.0 - age)).toInt()
			if (age >= 1.0 || kept < 2) ghost = null
			else stroke(
				fading.points.subList(0, kept),
				{ config.trajectoryColor.scaleAlpha(GHOST_ALPHA * (1.0 - age) * (1.0 - it / kept.toDouble())) },
				(config.tapeWidth * GHOST_WIDTHS).toFloat(), style = LineStyle(),
			)
		}
		val here = cursor - 1
		val from = (cursor - EXECUTED_TAIL_FRAMES).coerceAtLeast(0) - 1
		if (tapeBaseOf !== path || from < tapeBase || here > tapeWalkedEnd) {
			tapeBaseOf = path
			tapeBase = from
			tapeAheadStart = here - 1
			tapeWalkedEnd = here + WALKED_WINDOW_FRAMES
		}
		tapePath = path
		val body = if (status is State.Executing) (here - 1 + mc.tickDelta).coerceAtLeast(-1.0) else here.toDouble()
		val worldTicks = (MinecraftClient.getInstance().world?.time ?: 0L) % TICKS_PER_DAY
		val springs = moving && plan === motionPlan
		tapeMotion = TubeMotion(
			head = body.toFloat(),
			aheadSpan = (frames.lastIndex - here).coerceAtLeast(1).toFloat(),
			tailStart = from.toFloat(),
			front = if (front == Double.MAX_VALUE) TubeMotion.FAR else front.toFloat(),
			now = seconds(now),
			firmSeconds = (FIRM_NANOS / 1.0e9).toFloat(),
			springHeld = if (springs) springHeld.toFloat() else 0f,
			springDrift = if (springs) springDrift.toFloat() else 0f,
			startFade = START_FADE_FRAMES.toFloat(),
			aheadFade = AHEAD_FADE.toFloat(),
			faintAlpha = FAINT_ALPHA.toFloat(),
			faintWidth = FAINT_WIDTHS.toFloat(),
			frontSoft = FRONT_SOFT_FRAMES.toFloat(),
			pulseShift = ((worldTicks - cursor) / Vanilla.TICKS_PER_SECOND.toDouble() / PULSE_RATE).toFloat(),
		)
		val goalCenter = path.finalGoal.center(TAPE_Y)
		if (config.pulses && !path.partial && body < frames.lastIndex && planned(plan, frames.lastIndex).add(0.0, TAPE_Y, 0.0).distanceTo(goalCenter) < GOAL_BLEND_BLOCKS) {
			tapeEndTime = (worldTicks - cursor + frames.lastIndex + 1) / Vanilla.TICKS_PER_SECOND.toDouble() / PULSE_RATE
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
	}

	private var tapePath: PublishedPath? = null
	private var tapeBaseOf: PublishedPath? = null
	private var tapeBase = 0
	private var tapeAheadStart = 0
	private var tapeWalkedEnd = 0
	private var tapeMotion = TubeMotion.STILL
	private var tapeCurve: Pair<TapeRevision, TapeCurve?>? = null

	private data class TapeLook(
		val trajectory: Color, val executed: Color, val goal: Color, val slow: Color, val paceTint: Boolean, val renderGoal: Boolean,
		val width: Double, val glow: Boolean, val pulses: Boolean, val bloom: Boolean, val transitions: Boolean,
	)

	private data class TapeRevision(val enabled: Boolean, val version: Int, val look: TapeLook)

	private var tapeVersion = 0
	private var versionedPath: PublishedPath? = null
	private var versionedBase = Int.MIN_VALUE
	private var versionedWalkedEnd = Int.MIN_VALUE
	private var versionedField: GraphSample? = null
	private var fieldVersion = 0

	private class TapeCurve(
		val points: List<Vec3d>, val colors: List<Color>, val times: DoubleArray, val track: TubeTrack,
		val walked: IntRange, val ahead: IntRange,
	)

	private fun fieldRevision(): Any {
		val field = fieldSample.takeIf { config.renderFlow }
		if (field !== versionedField) {
			versionedField = field
			fieldVersion++
		}
		return listOf(config.enabled, fieldVersion, config.tapeWidth, config.pulses)
	}

	private fun optionsRevision(): Any =
		listOf(config.enabled, config.renderCandidates, optionsVersion, config.tapeWidth, config.trajectoryColor, config.candidateColor)

	private fun tapeRevision(): TapeRevision {
		if (tapePath !== versionedPath || tapeBase != versionedBase || tapeWalkedEnd != versionedWalkedEnd) {
			versionedPath = tapePath
			versionedBase = tapeBase
			versionedWalkedEnd = tapeWalkedEnd
			tapeVersion++
		}
		return TapeRevision(
			config.enabled, tapeVersion,
			TapeLook(
				config.trajectoryColor, config.executedColor, config.goalColor, config.segmentSlowColor, config.paceTint, config.renderGoal,
				config.tapeWidth, config.glow, config.pulses, config.bloom, config.transitions,
			),
		)
	}

	private fun seconds(nanos: Long): Float = ((nanos - animationOrigin) / 1.0e9).toFloat()

	private fun cachedCurve(): TapeCurve? {
		val revision = tapeRevision()
		tapeCurve?.takeIf { it.first == revision }?.let { return it.second }
		return buildCurve().also { tapeCurve = revision to it }
	}

	private fun buildCurve(): TapeCurve? {
		val path = tapePath ?: return null
		val plan = path.plan
		val frames = plan.frames
		val last = frames.lastIndex
		val base = tapeBase.coerceIn(-1, last)
		if (base >= last) return null
		fun at(index: Int): Vec3d = planned(plan, index).add(0.0, TAPE_Y, 0.0)
		val dense = ArrayList<Vec3d>()
		val denseStamps = ArrayList<Double>()
		smoothInto(dense, denseStamps, base, last, last, ::at)
		dense += at(last)
		denseStamps += last.toDouble()
		val kept = keptPoints(dense, TAPE_SMOOTH_TOLERANCE)
		val points = kept.map { dense[it] }
		val stamps = DoubleArray(kept.size) { denseStamps[kept[it]] }
		val born = FloatArray(stamps.size)
		val springOffsets = FloatArray(stamps.size * 3)
		val springDrifts = FloatArray(stamps.size * 3)
		val springs = moving && plan === motionPlan
		for ((i, stamp) in stamps.withIndex()) {
			val frame = stamp.toInt()
			val slot = frame - motionBase
			born[i] = if (plan !== motionPlan || slot !in changedAt.indices || changedAt[slot] == 0L) TubeMotion.FIRM else seconds(changedAt[slot])
			if (!springs) continue
			val next = (slot + 1).coerceAtMost(changedAt.lastIndex)
			val blend = stamp - frame
			for (axis in 0..2) {
				if (slot in changedAt.indices) {
					springOffsets[i * 3 + axis] = (offsets[slot * 3 + axis] + (offsets[next * 3 + axis] - offsets[slot * 3 + axis]) * blend).toFloat()
					springDrifts[i * 3 + axis] = (drifts[slot * 3 + axis] + (drifts[next * 3 + axis] - drifts[slot * 3 + axis]) * blend).toFloat()
				}
			}
		}
		val goalCenter = path.finalGoal.center(TAPE_Y)
		val slow = config.segmentSlowColor
		val colors = points.indices.map { i ->
			val frame = stamps[i]
			var color = config.trajectoryColor
			if (config.renderGoal && !path.partial) color = color.mix(config.goalColor, 1.0 - smoothstep(0.0, GOAL_BLEND_BLOCKS, points[i].distanceTo(goalCenter)))
			if (config.paceTint) {
				val pace = (frames[frame.toInt().coerceIn(0, last)].state.velocity.horizontalLength() / FULL_PACE).coerceIn(0.0, 1.0)
				val lost = (1.0 - pace) * (1.0 - pace) * PACE_TINT
				color = Color(
					(color.red + (slow.red - color.red) * lost).toInt(), (color.green + (slow.green - color.green) * lost).toInt(),
					(color.blue + (slow.blue - color.blue) * lost).toInt(), color.alpha,
				)
			}
			if (path.partial) color.scaleAlpha(((last - frame) / END_TAPER_FRAMES).coerceIn(0.0, 1.0)) else color
		}
		val times = DoubleArray(stamps.size) { (stamps[it] + 1) / Vanilla.TICKS_PER_SECOND.toDouble() / PULSE_RATE }
		val walkedEnd = stamps.indexOfFirst { it >= tapeWalkedEnd }.let { if (it < 0) stamps.lastIndex else it }
		val aheadStart = stamps.indexOfLast { it <= tapeAheadStart }.coerceAtLeast(0)
		return TapeCurve(points, colors, times, TubeTrack(TubeKind.AHEAD, stamps, born, springOffsets, springDrifts), 0..walkedEnd, aheadStart..stamps.lastIndex)
	}

	private fun TubeTrack.slice(range: IntRange, kind: TubeKind): TubeTrack = TubeTrack(
		kind,
		progress.copyOfRange(range.first, range.last + 1),
		born.copyOfRange(range.first, range.last + 1),
		offsets.copyOfRange(range.first * 3, range.last * 3 + 3),
		drifts.copyOfRange(range.first * 3, range.last * 3 + 3),
	)

	private fun RenderBuilder.cachedRivers() {
		if (!config.enabled || !config.renderFlow) return
		val style = LineStyle(pulsePeriod = if (config.pulses) RIVER_PULSE_SECONDS else 0f)
		rivers.forEach { river ->
			tubePolyline(
				river.points, { river.colors[it] }, config.tapeWidth.toFloat(), style = style,
				widthAt = { (config.tapeWidth * river.widths[it]).toFloat() }, time = { river.times[it] },
			)
		}
	}

	private fun RenderBuilder.cachedTape() {
		if (!config.enabled) return
		val curve = cachedCurve() ?: return
		val width = config.tapeWidth.toFloat()
		val walked = curve.walked
		tubePolyline(curve.points.subList(walked.first, walked.last + 1), { config.executedColor }, width, style = LineStyle(), track = curve.track.slice(walked, TubeKind.WALKED))
		val style = LineStyle(
			glow = if (!config.glow) 0f else if (config.bloom) BLOOMED_GLOW_WIDTHS else GLOW_WIDTHS,
			pulsePeriod = if (config.pulses) (PULSE_SPACING_SECONDS / PULSE_RATE).toFloat() else 0f,
		)
		val ahead = curve.ahead
		tubePolyline(
			curve.points.subList(ahead.first, ahead.last + 1), { curve.colors[ahead.first + it] }, width, style = style,
			time = { curve.times[ahead.first + it] }, track = curve.track.slice(ahead, TubeKind.AHEAD),
		)
	}

	private fun RenderBuilder.cachedBloom() {
		if (!config.enabled || !config.glow || !config.bloom) return
		val curve = cachedCurve() ?: return
		val ahead = curve.ahead
		tubePolyline(
			curve.points.subList(ahead.first, ahead.last + 1), { curve.colors[ahead.first + it].scaleAlpha(BLOOM_STRENGTH) },
			(config.tapeWidth * BLOOM_WIDTHS).toFloat(), style = LineStyle(), track = curve.track.slice(ahead, TubeKind.AHEAD),
		)
	}

	private fun keptPoints(points: List<Vec3d>, tolerance: Double): IntArray {
		val keep = BooleanArray(points.size)
		keep[0] = true
		keep[points.lastIndex] = true
		val spans = IntArrayList()
		spans.add(0)
		spans.add(points.lastIndex)
		while (!spans.isEmpty) {
			val to = spans.removeInt(spans.size - 1)
			val from = spans.removeInt(spans.size - 1)
			var farthest = from
			var distance = tolerance
			for (index in from + 1 until to) {
				val offset = offsetFromSegment(points[index], points[from], points[to])
				if (offset > distance) {
					distance = offset
					farthest = index
				}
			}
			if (farthest == from) continue
			keep[farthest] = true
			spans.add(from)
			spans.add(farthest)
			spans.add(farthest)
			spans.add(to)
		}
		return keep.indices.filter { keep[it] }.toIntArray()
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
		val diffs = PathingService.diagnostics?.improvements.orEmpty()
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


	private fun RenderBuilder.renderEntities() {
		val bodies = PathingService.world?.snapshot?.entityBodies?.all() ?: return
		val around = telemetry.trail.lastOrNull() ?: telemetry.published?.plan?.initialState?.position ?: return
		bodies.forEach { body ->
			if (abs(body.x - around.x) > ENTITY_VIEW_BLOCKS || abs(body.z - around.z) > ENTITY_VIEW_BLOCKS) return@forEach
			val feet = Vec3d(body.x, body.box.minY + GOAL_Y, body.z)
			ring(feet, body.box.lengthX / 2, config.candidateColor.setAlpha(0.7), px(RING_WIDTH * 2 / 3))
			tick(feet, body.box.lengthY, config.candidateColor.setAlpha(0.35))
		}
	}

	private fun RenderBuilder.renderEvents() {
		val now = System.currentTimeMillis()
		telemetry.events.forEach { event ->
			val at = event.position ?: return@forEach
			val age = (now - event.atMillis) / EVENT_FADE_MILLIS
			if (age >= 1.0) return@forEach
			val color = when (event.kind) {
				"replan", "stop", "hold" -> config.rejectColor
				else -> config.attemptColor
			}.setAlpha(1.0 - age)
			ring(at.add(0.0, GOAL_Y, 0.0), 0.25 + 0.35 * age, color, px(RING_WIDTH))
		}
	}

	private var goalShown: Vec3d? = null
	private var goalKey: Any? = null
	private var goalBornNanos = 0L
	private var tapeEndTime: Double? = null
	private var arrival: Vec3d? = null
	private var arrivalNanos = 0L
	private val animationOrigin = System.nanoTime()

	private fun RenderBuilder.renderGoal(path: PublishedPath?) {
		val now = System.nanoTime()
		if (status is State.Complete) {
			goalShown?.let { arrival = it; arrivalNanos = now }
			goalShown = null
		}
		if (status is State.Complete || status is State.Idle || status is State.Failed) goalKey = null
		renderArrival(now)
		if (status is State.Complete) return
		val target = path?.finalGoal ?: PathingService.requestedGoal ?: return
		val goal = PathingService.displayGoal ?: StanceGoal(target)
		val key: Any = (goal as? StanceGoal)?.stance ?: goal
		if (key != goalKey) {
			goalKey = key
			goalBornNanos = now
		}
		val grow = easeOut(((now - goalBornNanos) / 1e9 / GOAL_GROW_SECONDS).coerceIn(0.0, 1.0))
		val at = GoalScene.center(target)
		goalShown = at
		val seconds = (now - animationOrigin) / 1e9
		val arrivedPulse = pulseAge()
		val flash = arrivedPulse?.let { (1.0 - it) * (1.0 - it) * (1.0 - it) } ?: 0.0
		val ripples = arrivedPulse?.let { listOf(it) } ?: (0 until GOAL_RIPPLES).map { (seconds / GOAL_RIPPLE_SECONDS + it.toDouble() / GOAL_RIPPLES) % 1.0 }
		val scene = GoalScene(
			this, at, mc.player?.getLerpedPos(mc.tickDelta.toFloat()), config, grow, flash, seconds, ripples, path?.let(::eta),
			tube = { points, colors, width, style, widthAt, time -> stroke(points, colors, width, style, widthAt, time) },
			bloom = { points, colors, width -> bloomStrokes += Stroke(points, colors, width, LineStyle(), null, null) },
		)
		with(goal) { scene.draw() }
		if (path != null && path.route.goal != path.finalGoal && config.renderPlanGraph) {
			ring(path.route.goal.center(GOAL_Y), 0.3, config.partialStopColor.setAlpha(0.8), px(RING_WIDTH * 2 / 3), SKELETON_DASHES)
		}
	}

	private fun eta(path: PublishedPath): String {
		val tapeTicks = when (val state = status) {
			is State.Executing -> (state.frames - state.frame - mc.tickDelta).coerceAtLeast(0.0)
			else -> path.plan.tape.frameCount.toDouble()
		}
		return if (!path.partial) formatEta(tapeTicks / Vanilla.TICKS_PER_SECOND)
		else "~" + formatEta((tapeTicks + coarseTicksAfterTape(path)) / Vanilla.TICKS_PER_SECOND)
	}

	private fun coarseTicksAfterTape(path: PublishedPath): Double {
		val route = path.route
		val end = path.plan.frames.lastOrNull()?.state?.position ?: path.plan.initialState.position
		val nearest = route.nodes.indices.minByOrNull { index ->
			val node = route.nodes[index]
			end.squaredDistanceTo(node.x + 0.5, node.y.toDouble(), node.z + 0.5)
		} ?: return 0.0
		val known = route.edges.drop(nearest).sumOf { it.lowerBoundTicks }
		val goal = path.finalGoal
		val beyond = if (route.goal == goal) 0.0 else hypot((goal.x - route.goal.x).toDouble(), (goal.z - route.goal.z).toDouble()) / SPRINT_JUMP_BLOCKS_PER_TICK
		return known + beyond
	}

	private fun formatEta(seconds: Double): String =
		if (seconds < 10.0) "%.1f s".format(seconds)
		else if (seconds < 60.0) "%.0f s".format(seconds)
		else if (seconds < 3_600.0) "%d:%02d".format(seconds.toInt() / 60, seconds.toInt() % 60)
		else "%d:%02d:%02d".format(seconds.toInt() / 3_600, seconds.toInt() / 60 % 60, seconds.toInt() % 60)

	private fun RenderBuilder.renderArrival(now: Long) {
		val at = arrival ?: return
		val age = (now - arrivalNanos) / 1e9 / GOAL_ARRIVAL_SECONDS
		if (age >= 1.0) {
			arrival = null
			return
		}
		val eased = 1.0 - (1.0 - age) * (1.0 - age) * (1.0 - age)
		val width = (config.tapeWidth * GOAL_RING_WIDTHS).toFloat()
		tubeRing(at, GOAL_RADIUS + GOAL_ARRIVAL_REACH * eased, config.goalColor.scaleAlpha((1.0 - age) * (1.0 - age)), width, LineStyle(glow = if (config.glow) GOAL_GLOW_WIDTHS else 0f))
	}

	private fun tubeRing(center: Vec3d, radius: Double, color: Color, width: Float, style: LineStyle) {
		val points = (0..GOAL_SEGMENTS).map { i ->
			val angle = 2.0 * Math.PI * i / GOAL_SEGMENTS
			Vec3d(center.x + cos(angle) * radius, center.y, center.z + sin(angle) * radius)
		}
		stroke(points, { color }, width, style)
	}

	private fun pulseAge(): Double? {
		val end = tapeEndTime ?: return null
		val world = mc.world ?: return null
		val game = ((world.time % TICKS_PER_DAY) + mc.tickDelta) / Vanilla.TICKS_PER_SECOND
		val period = PULSE_SPACING_SECONDS / PULSE_RATE
		return 1.0 - ((end - game) / period).mod(1.0)
	}

	private fun easeOut(t: Double): Double = 1.0 - (1.0 - t) * (1.0 - t) * (1.0 - t)

	private fun Color.mix(other: Color, amount: Double): Color {
		val t = amount.coerceIn(0.0, 1.0)
		return Color(
			(red + (other.red - red) * t).toInt(), (green + (other.green - green) * t).toInt(),
			(blue + (other.blue - blue) * t).toInt(), alpha,
		)
	}

	private fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
		val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
		return t * t * (3.0 - 2.0 * t)
	}

	private fun RenderBuilder.renderLivePlanning() {
		val refining = telemetry.published != null
		val width = px(maxOf(config.trajectoryWidth / 4, 1))
		if (config.renderPlanning) PathingService.diagnostics?.attempts.orEmpty().forEach { attempt ->
			if (attempt.points.size < 2) return@forEach
			val color = if (attempt.certified) config.attemptColor else config.rejectColor.setAlpha(0.3)
			polyline(attempt.points.map { it.add(0.0, ATTEMPT_Y, 0.0) }, if (refining) color.scaleAlpha(0.5) else color, width)
		}
		renderOptions()
	}

	private class Option(var points: List<Vec3d>, var best: Boolean, var standing: Double, var shown: Double, var live: Boolean, val slot: Int) {
		var smoothed: List<Vec3d>? = null
		val smooth = ArrayList<Vec3d>()
		val stamps = ArrayList<Double>()
	}

	private val options = HashMap<Stance, Option>()
	private var optionsNanos = 0L
	private var optionsRefreshedNanos = 0L
	private var optionsVersion = 0
	private val freeSlots = ArrayDeque((0 until TubeMotion.FADE_SLOTS).toList())
	private val optionFades = FloatArray(TubeMotion.FADE_SLOTS)

	private fun dropOptions() {
		if (options.isEmpty()) return
		options.values.forEach { freeSlots += it.slot }
		options.clear()
		optionFades.fill(0f)
		optionsVersion++
	}

	private fun renderOptions() {
		if (!config.renderCandidates) return dropOptions()
		val now = System.nanoTime()
		val elapsed = ((now - optionsNanos) / 1.0e9).coerceIn(0.0, OPTION_FADE_OUT_SECONDS)
		optionsNanos = now
		if (now - optionsRefreshedNanos >= CANDIDATE_REFRESH_NANOS) {
			optionsRefreshedNanos = now
			val lines = PathingService.diagnostics?.candidateLines.orEmpty().take(config.candidateCount)
			options.values.forEach { it.live = false }
			lines.forEachIndexed { rank, candidate ->
				if (candidate.points.size < 2) return@forEachIndexed
				val option = options[candidate.end] ?: freeSlots.removeFirstOrNull()?.let { slot ->
					Option(candidate.points, candidate.best, 0.0, 0.0, true, slot).also { options[candidate.end] = it }
				} ?: return@forEachIndexed
				option.points = candidate.points
				option.best = candidate.best
				option.standing = if (lines.size > 1) 1.0 - rank.toDouble() / (lines.size - 1) else 1.0
				option.live = true
			}
			optionsVersion++
		}
		val each = options.values.iterator()
		while (each.hasNext()) {
			val option = each.next()
			val step = elapsed / (if (option.live) OPTION_FADE_IN_SECONDS else OPTION_FADE_OUT_SECONDS)
			option.shown = if (!config.transitions) (if (option.live) 1.0 else 0.0) else (option.shown + if (option.live) step else -step).coerceIn(0.0, 1.0)
			optionFades[option.slot] = option.shown.toFloat()
			if (!option.live && option.shown <= 0.0) {
				each.remove()
				freeSlots += option.slot
			}
		}
	}

	private fun RenderBuilder.cachedOptions() {
		if (!config.enabled || !config.renderCandidates) return
		for (option in options.values) {
			val raw = option.points
			val smooth = option.smooth
			val stamps = option.stamps
			if (option.smoothed !== raw) {
				option.smoothed = raw
				smooth.clear()
				stamps.clear()
				val dense = ArrayList<Vec3d>()
				val denseStamps = ArrayList<Double>()
				smoothInto(dense, denseStamps, 0, raw.lastIndex, raw.lastIndex) { raw[it.coerceIn(0, raw.lastIndex)].add(0.0, TAPE_Y, 0.0) }
				dense += raw.last().add(0.0, TAPE_Y, 0.0)
				denseStamps += raw.lastIndex.toDouble()
				for (index in keptPoints(dense, TAPE_SMOOTH_TOLERANCE)) {
					smooth += dense[index]
					stamps += denseStamps[index]
				}
			}
			if (smooth.size < 2) continue
			val last = raw.lastIndex.coerceAtLeast(1).toDouble()
			val tint = if (option.best) config.trajectoryColor else config.candidateColor
			val strength = if (option.best) PREVIEW_ALPHA else LOWEST_CANDIDATE_ALPHA + (1.0 - LOWEST_CANDIDATE_ALPHA) * option.standing
			tubePolyline(
				smooth,
				{ index ->
					val along = stamps[index] / last
					tint.scaleAlpha(strength * (along / PREVIEW_FADE_IN).coerceIn(0.0, 1.0) * ((1.0 - along) / PREVIEW_FADE_OUT).coerceIn(0.0, 1.0))
				},
				(config.tapeWidth * if (option.best) PREVIEW_WIDTHS else OPTION_WIDTHS).toFloat(),
				style = LineStyle(), track = TubeTrack.faded(option.slot, smooth.size),
			)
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
		val tree = PathingService.diagnostics?.tree ?: return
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

	private class River(val points: List<Vec3d>, val colors: List<Color>, val widths: List<Double>, val times: List<Double>)



	private var fieldSample: GraphSample? = null
	private var rivers: List<River> = emptyList()

	private fun RenderBuilder.renderField() {
		val sample = PathingService.diagnostics?.graph ?: return
		if (sample !== fieldSample) {
			fieldSample = sample
			rivers = riversOf(sample)
		}
	}

	private fun flowShade(sample: GraphSample, cost: Double): Color {
		val span = sample.dearest - sample.cheapest
		return if (span <= 0.0) config.flowDownstreamColor else lerp(((cost - sample.cheapest) / span).coerceIn(0.0, 1.0), config.flowDownstreamColor, config.flowUpstreamColor)
	}

	private fun columnsOf(sample: GraphSample): HashMap<Long, MutableList<GraphNode>> {
		val columns = HashMap<Long, MutableList<GraphNode>>()
		sample.nodes.forEach { node ->
			if (node.cost.isFinite()) columns.getOrPut(columnKey(floor(node.pos.x).toInt(), floor(node.pos.z).toInt())) { ArrayList(1) } += node
		}
		return columns
	}

	private fun columnKey(x: Int, z: Int) = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

	private fun HashMap<Long, MutableList<GraphNode>>.beside(x: Int, z: Int, y: Double): GraphNode? =
		this[columnKey(x, z)]?.minByOrNull { abs(it.pos.y - y) }?.takeIf { abs(it.pos.y - y) <= RIVER_STEP_HEIGHT }

	private val riverStepTicks = maxOf(RIVER_STEP_TICKS, RIVER_SWIM_MARGIN / CoarseMoveRates.SWIM_BLOCKS_PER_TICK)

	private fun riversOf(sample: GraphSample): List<River> {
		val columns = columnsOf(sample)
		val nodes = sample.nodes.filter { it.cost.isFinite() }
		if (nodes.isEmpty()) return emptyList()
		val byPosition = HashMap<Vec3d, GraphNode>()
		nodes.forEach { byPosition[it.pos] = it }
		val edges = HashMap<Vec3d, GraphEdge>()
		sample.edges.forEach { if (it.policy) edges[it.from] = it }

		val next = IdentityHashMap<GraphNode, GraphNode>()
		val hops = Collections.newSetFromMap(IdentityHashMap<GraphNode, Boolean>())
		for (node in nodes) {
			val x = floor(node.pos.x).toInt()
			val z = floor(node.pos.z).toInt()
			var best: GraphNode? = null
			var steepest = 0.0
			for (dx in -1..1) for (dz in -1..1) {
				if (dx == 0 && dz == 0) continue
				val neighbour = columns.beside(x + dx, z + dz, node.pos.y) ?: continue
				val slope = (node.cost - neighbour.cost) / hypot(dx.toDouble(), dz.toDouble())
				if (slope > steepest && slope <= riverStepTicks) {
					steepest = slope
					best = neighbour
				}
			}
			if (best == null) {
				best = edges[node.pos]?.let { byPosition[it.to] }?.takeIf { it.cost < node.cost }
				if (best != null) hops += node
			}
			best?.let { next[node] = it }
		}

		val flows = IdentityHashMap<GraphNode, Int>()
		nodes.sortedByDescending { it.cost }.forEach { node ->
			val through = (flows[node] ?: 0) + 1
			flows[node] = through
			next[node]?.let { flows.merge(it, through, Int::plus) }
		}
		val most = ln(flows.values.max() + 1.0)
		fun strength(flow: Double) = if (most <= 0.0) 1.0 else sqrt((ln(flow + 1.0) / most).coerceIn(0.0, 1.0))
		fun needed(at: Vec3d): Double {
			val beyond = (at.distanceTo(sample.around) - FIELD_DETAIL_BLOCKS) / FIELD_DETAIL_FALLOFF_BLOCKS
			return if (beyond <= 0.0) RIVER_LEAST_FLOW else RIVER_LEAST_FLOW + beyond * beyond
		}

		val fed = Collections.newSetFromMap(IdentityHashMap<GraphNode, Boolean>())
		fed += next.values
		val walked = Collections.newSetFromMap(IdentityHashMap<GraphNode, Boolean>())
		val built = ArrayList<River>()
		for (source in nodes) {
			if (source in fed || source !in next) continue
			val points = ArrayList<Vec3d>()
			val through = ArrayList<Double>()
			val costs = ArrayList<Double>()
			fun emit() {
				if (points.size >= 2) built += river(sample, points.toList(), through.toList(), costs.toList(), ::strength)
				points.clear()
				through.clear()
				costs.clear()
			}
			var at = source
			while (true) {
				val to = next[at] ?: break
				if (!walked.add(at)) break
				val flow = (flows[at] ?: 1).toDouble()
				if (flow < needed(at.pos)) {
					emit()
					at = to
					continue
				}
				val from = at.pos.add(0.0, GRAPH_EDGE_Y, 0.0)
				val end = to.pos.add(0.0, GRAPH_EDGE_Y, 0.0)
				if (points.isEmpty()) {
					points += from
					through += flow
					costs += at.cost
				}
				val hop = hypot(end.x - from.x, end.z - from.z)
				if (at in hops && hop > RIVER_ARC_BLOCKS && abs(end.y - from.y) <= hop) {
					points += from.lerp(end, 0.5).add(0.0, minOf(hop * RIVER_ARC_RISE, RIVER_ARC_HEIGHT), 0.0)
					through += flow
					costs += (at.cost + to.cost) * 0.5
				}
				points += end
				through += flow
				costs += to.cost
				at = to
			}
			emit()
		}
		return built
	}

	private fun river(sample: GraphSample, nodes: List<Vec3d>, flows: List<Double>, costs: List<Double>, strength: (Double) -> Double): River {
		val points = ArrayList<Vec3d>()
		val stamps = ArrayList<Double>()
		smoothInto(points, stamps, 0, nodes.lastIndex, nodes.lastIndex) { nodes[it.coerceIn(0, nodes.lastIndex)] }
		points += nodes.last()
		stamps += nodes.lastIndex.toDouble()
		val colors = ArrayList<Color>(points.size)
		val widths = ArrayList<Double>(points.size)
		val times = ArrayList<Double>(points.size)
		for (stamp in stamps) {
			val index = stamp.toInt().coerceIn(0, nodes.lastIndex)
			val next = minOf(index + 1, nodes.lastIndex)
			val t = stamp - index
			val cost = costs[index] + (costs[next] - costs[index]) * t
			val strong = strength(flows[index] + (flows[next] - flows[index]) * t)
			val rise = (stamp / RIVER_FADE_IN_NODES).coerceIn(0.0, 1.0)
			colors += flowShade(sample, cost).setAlpha((RIVER_FAINT_ALPHA + (1.0 - RIVER_FAINT_ALPHA) * strong) * rise)
			widths += RIVER_FAINT_WIDTHS + (RIVER_WIDTHS - RIVER_FAINT_WIDTHS) * strong
			times += -cost / Vanilla.TICKS_PER_SECOND
		}
		return River(points, colors, widths, times)
	}

	private fun RenderBuilder.renderSearchGraph() {
		val sample = PathingService.diagnostics?.graph ?: return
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
		polyline((0..28).map { pos.add(cos(it * Math.PI / 14) * radius, 0.0, sin(it * Math.PI / 14) * radius) }, color, width, dash)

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
	private val FLOWING_DASHES = LineDashStyle(dashLength = 0.45f, gapLength = 0.2f, animated = true, animationSpeed = 1.2f)

	private fun skeleton(): LineDashStyle = if (config.transitions) FLOWING_DASHES else SKELETON_DASHES

	private const val TICKS_PER_DAY = 24_000L
	private const val TIMELINE_SLACK_FRAMES = 3
	private const val MORPH_SECONDS = 0.16
	private const val SAME_BLOCKS = 1.0e-6
	private const val SLIDE_BLOCKS = 0.5
	private const val FIRM_KEEP_BLOCKS = 0.05
	private const val FIRM_NANOS = 600_000_000L
	private const val FAINT_ALPHA = 0.4
	private const val FAINT_WIDTHS = 0.6
	private const val REGROW_SECONDS = 0.3
	private const val MIN_FRONT_FRAMES_PER_SECOND = 160.0
	private const val FRONT_SOFT_FRAMES = 8.0
	private const val END_TAPER_FRAMES = 5.0
	private const val RETRACT_NANOS = 280_000_000L
	private const val MAX_STEP_SECONDS = 0.05
	private const val SETTLED_BLOCKS = 0.002
	private const val SETTLED_SPEED = 0.01
	private const val GHOST_ALPHA = 0.45
	private const val GHOST_WIDTHS = 0.7
	private const val PREVIEW_ALPHA = 0.4
	private const val PREVIEW_WIDTHS = 0.6
	private const val OPTION_WIDTHS = 0.4
	private const val OPTION_FADE_IN_SECONDS = 0.15
	private const val OPTION_FADE_OUT_SECONDS = 0.35
	private const val PREVIEW_FADE_IN = 0.15
	private const val PREVIEW_FADE_OUT = 0.5
	private const val OCCLUDED_ALPHA = 0.28
	private const val GLOW_WIDTHS = 1.6f
	private const val BLOOMED_GLOW_WIDTHS = 0.5f
	private const val BLOOM_WIDTHS = 1.0
	private const val BLOOM_STRENGTH = 0.6
	private const val BLOOM_REFERENCE_HEIGHT = 1080f
	private const val PULSE_SPACING_SECONDS = 3.0
	private const val PULSE_RATE = 1.5
	private const val SMOOTH_STEPS = 8
	private const val SMOOTH_DEGREES = 2.0
	private const val CUSP_DEGREES = 50.0
	private const val START_FADE_FRAMES = 5.0
	private const val FULL_PACE = 0.26
	private const val PACE_TINT = 0.75
	private val TAIL_DOTS = LineDashStyle(dashLength = 0.15f, gapLength = 0.2f)
	private val OPTIMISTIC_DOTS = LineDashStyle(dashLength = 0.2f, gapLength = 0.2f)
	private val RIVAL_DASHES = LineDashStyle(dashLength = 0.3f, gapLength = 0.15f)

	private const val EXECUTED_TAIL_FRAMES = 400
	private const val TRAIL_TAIL_POINTS = 400
	private const val SWIM_ROUTE_TOLERANCE = 1.5
	private const val TAPE_OUTLINE_TOLERANCE = 0.02
	private const val TAPE_SMOOTH_TOLERANCE = 0.005
	private const val WALKED_WINDOW_FRAMES = 100
	private const val CANDIDATE_REFRESH_NANOS = 100_000_000L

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
	private const val ANCHOR_BEACON_HEIGHT = 1.5

	private const val GRAPH_Y = 0.02
	private const val FIELD_DETAIL_BLOCKS = 10.0
	private const val FIELD_DETAIL_FALLOFF_BLOCKS = 8.0
	private const val RIVER_PULSE_SECONDS = 3f
	private const val RIVER_ARC_BLOCKS = 1.6
	private const val RIVER_ARC_RISE = 0.3
	private const val RIVER_ARC_HEIGHT = 1.0
	private const val RIVER_STEP_TICKS = 7.5
	private const val RIVER_LEAST_FLOW = 2.0
	private const val RIVER_FADE_IN_NODES = 1.5
	private const val RIVER_FAINT_ALPHA = 0.4
	private const val RIVER_FAINT_WIDTHS = 0.35
	private const val RIVER_WIDTHS = 1.3
	private const val RIVER_STEP_HEIGHT = 1.01
	private const val RIVER_SWIM_MARGIN = 1.2
	private const val GRAPH_EDGE_Y = 0.04
	private const val TREE_Y = 0.06
	private const val ATTEMPT_Y = 0.08
	private const val LOWEST_CANDIDATE_ALPHA = 0.25
	private const val ENTITY_VIEW_BLOCKS = 48.0
	private const val EVENT_FADE_MILLIS = 8_000.0
	private const val COARSE_Y = 0.07
	private const val PLAN_GRAPH_Y = 0.16
	private const val TAPE_Y = 0.11
	private const val TRAIL_Y = 0.13
	private const val IMPROVEMENT_Y = 0.12
	private const val GOAL_Y = 0.03
	private const val SPRINT_JUMP_BLOCKS_PER_TICK = 0.356
	private const val GOAL_RADIUS = 0.45
	private const val GOAL_SEGMENTS = 48
	private const val GOAL_GLOW_WIDTHS = 1.2f
	private const val GOAL_RIPPLES = 2
	private const val GOAL_RING_WIDTHS = 0.9
	private const val GOAL_RIPPLE_SECONDS = 2.4
	private const val GOAL_ARRIVAL_SECONDS = 0.7
	private const val GOAL_ARRIVAL_REACH = 1.1
	private const val GOAL_BLEND_BLOCKS = 1.5
	private const val GOAL_GROW_SECONDS = 0.6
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
