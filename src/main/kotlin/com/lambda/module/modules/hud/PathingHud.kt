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

package com.lambda.module.modules.hud

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.lambda.config.settings.complex.ColorPlus
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.gui.component.Text
import com.lambda.gui.core.observe
import com.lambda.gui.hud.HudText
import com.lambda.module.HudModule
import com.lambda.module.ModuleTag
import com.lambda.pathing.api.PathingService
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.planning.RehearsalView
import com.lambda.pathing.render.movementColor
import com.lambda.pathing.search.SearchExit
import com.lambda.pathing.search.SearchStats
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.session.PathingSession.State
import com.lambda.pathing.session.Telemetry
import com.lambda.util.math.toCompose
import java.awt.Color

@Suppress("unused")
object PathingHud : HudModule(
    name = "Pathing",
    description = "Live state, tape, search and coarse planner figures of the pathfinder.",
    tag = ModuleTag.HUD,
) {
    private val showTape by boolSetting("Tape", true, "Progress, runway and movement mix of the running tape.")
    private val showSearch by boolSetting("Search", true, "Expansions and the open, parked and spent nodes of the trajectory search.")
    private val showCoarse by boolSetting("Coarse", true, "Frames, graph and frontier anchors of the coarse planner.")
    private val showWorld by boolSetting("World", false, "Captured terrain and pending capture interest.")
    private val showTiming by boolSetting("Timing", true, "How long the route and the running tape took to plan, and how much planned tape lies ahead over time.")
    private val showEvents by boolSetting("Events", true, "The latest replans, kept tapes, holds and stops with their cause.")
    private val showIdle by boolSetting("Show When Idle", false, "Keep the element visible while nothing is being walked.")
    private val panelWidth by intSetting("Width", 340, 200..2000, 10, "Width of the card.", " px")

    private var rateExpansions = -1
    private var rateNanos = 0L
    private var expansionsPerSecond = 0.0
    private val runwayHistory = ArrayDeque<Float>()
    private var runwaySampledNanos = 0L

    private sealed interface Item {
        data class Header(val label: String, val color: Color, val legs: String) : Item
        data class Section(val title: String) : Item
        data class Line(val cells: List<Cell>) : Item
        data class Bar(val fraction: Float, val color: Color) : Item
        data class Spark(val values: List<Int?>, val best: Int?) : Item
        data class Graph(val values: List<Float>, val warning: Float, val color: Color) : Item
        data class Mix(val parts: List<Pair<Color, Float>>, val legend: String) : Item
        data class Message(val text: String, val color: Color) : Item
        data class Idle(val text: String) : Item
    }

    private data class Cell(val label: String, val value: String, val color: Color = Palette.TEXT) {
        constructor(label: String, value: Number, color: Color = Palette.TEXT) : this(label, value.toString(), color)
    }

    @Composable
    override fun Content() {
        val items by observe { snapshot() }
        val width by observe { panelWidth }
        val card = if (backgroundColor.value.alpha == 0) Modifier.background(Palette.CARD.toCompose(), RoundedCornerShape(6.dp)) else Modifier
        Column(card.width(width.dp).padding(4.dp)) {
            items.forEach { item ->
                when (item) {
                    is Item.Idle -> HudText(item.text, color = ColorPlus(Palette.MUTED))
                    is Item.Header -> Row(Modifier.fillMaxWidth()) {
                        Text("● ${item.label}", Modifier.weight(1f), item.color.toCompose(), maxLines = 1)
                        HudText(item.legs, color = ColorPlus(Palette.MUTED))
                    }
                    is Item.Section -> {
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth()) {
                            HudText(item.title, color = ColorPlus(Palette.HEADING))
                            Box(Modifier.weight(1f).height(10.dp).padding(start = 6.dp).drawBehind {
                                drawLine(Palette.HAIRLINE.toCompose(), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1f)
                            })
                        }
                    }
                    is Item.Line -> Row(Modifier.fillMaxWidth()) {
                        item.cells.forEachIndexed { index, cell ->
                            Row(Modifier.weight(1f).padding(end = if (index < item.cells.lastIndex) 14.dp else 0.dp)) {
                                Text(cell.label, Modifier.weight(1f), Palette.MUTED.toCompose(), maxLines = 1)
                                if (cell.value.isNotEmpty()) HudText(cell.value, color = ColorPlus(cell.color))
                            }
                        }
                    }
                    is Item.Bar -> Box(Modifier.fillMaxWidth().height(6.dp).drawBehind {
                        val radius = CornerRadius(2f, 2f)
                        drawRoundRect(Palette.TRACK.toCompose(), Offset(0f, 1f), Size(size.width, 4f), radius)
                        val filled = size.width * item.fraction.coerceIn(0f, 1f)
                        if (filled > 0f) drawRoundRect(item.color.toCompose(), Offset(0f, 1f), Size(filled, 4f), radius)
                    })
                    is Item.Spark -> Box(Modifier.fillMaxWidth().height(22.dp).drawBehind {
                        val known = item.values.filterNotNull()
                        val low = known.minOrNull() ?: 0
                        val high = known.maxOrNull() ?: 0
                        val slot = size.width / SPARK_ROUNDS
                        val height = size.height - 4f
                        item.values.forEachIndexed { index, value ->
                            val left = index * slot
                            if (value == null) {
                                drawRect(Palette.DANGER.toCompose(), Offset(left, height - 2f), Size(slot * BAR_FILL, 2f))
                                return@forEachIndexed
                            }
                            val share = if (high > low) 0.25f + 0.75f * (value - low) / (high - low).toFloat() else 1f
                            val color = if (value == item.best) Palette.OK else Palette.MUTED
                            drawRect(color.toCompose(), Offset(left, height * (1f - share)), Size(slot * BAR_FILL, height * share))
                        }
                    })
                    is Item.Graph -> Box(Modifier.fillMaxWidth().height(26.dp).drawBehind {
                        drawRect(Palette.TRACK.toCompose())
                        if (item.values.size < 2) return@drawBehind
                        val high = maxOf(item.values.max(), item.warning * 2f, 1f)
                        fun y(value: Float) = size.height - 1f - (size.height - 2f) * (value / high).coerceIn(0f, 1f)
                        drawLine(Palette.WARNING.toCompose().copy(alpha = 0.5f), Offset(0f, y(item.warning)), Offset(size.width, y(item.warning)), 1f)
                        val step = size.width / (GRAPH_SAMPLES - 1)
                        val offset = (GRAPH_SAMPLES - item.values.size) * step
                        val line = Path()
                        item.values.forEachIndexed { index, value ->
                            val x = offset + index * step
                            if (index == 0) line.moveTo(x, y(value)) else line.lineTo(x, y(value))
                        }
                        drawPath(line, item.color.toCompose(), style = Stroke(1.5.dp.toPx()))
                    })
                    is Item.Mix -> {
                        Box(Modifier.fillMaxWidth().height(6.dp).drawBehind {
                            var x = 0f
                            item.parts.forEach { (color, share) ->
                                val w = size.width * share
                                drawRect(color.toCompose(), Offset(x, 1f), Size(w, 4f))
                                x += w
                            }
                        })
                        Text(item.legend, Modifier.fillMaxWidth(), Palette.MUTED.toCompose(), maxLines = 1)
                    }
                    is Item.Message -> HudText(item.text, color = ColorPlus(item.color))
                }
            }
        }
    }

    private fun snapshot(): List<Item> {
        PathingService.hudWatching = isEnabled
        val status = PathingService.status
        val telemetry = PathingService.telemetry
        if (status is State.Idle && telemetry.published == null && !showIdle) return listOf(Item.Idle("Pathing idle"))
        return buildList {
            header(status, telemetry)
            telemetry.rehearsal?.let { rehearsal(it) }
            if (showTape) telemetry.published?.let { tape(it, status, telemetry) }
            if (showTiming) timing(status, telemetry)
            if (showEvents) events(telemetry)
            if (showSearch) search(status)
            if (showCoarse) coarse()
            if (showWorld) world()
        }
    }

    private fun MutableList<Item>.row(vararg cells: Cell) = add(Item.Line(cells.toList()))

    private fun MutableList<Item>.section(title: String) = add(Item.Section(title))

    private fun MutableList<Item>.header(status: State, telemetry: Telemetry) {
        val (label, color) = badge(status, telemetry)
        val legs = buildList {
            if (telemetry.leg > 0) add("leg ${telemetry.leg}")
            if (telemetry.queuedWaypoints > 0) add("+${telemetry.queuedWaypoints} queued")
            if (telemetry.sessionRestarts > 0) add("${telemetry.sessionRestarts} restarts")
        }.joinToString("  ")
        add(Item.Header(label, color, legs))
        goal(status, telemetry)?.let { row(Cell("goal", it)) }
        if (status is State.Failed) {
            val text = status.reason
            add(Item.Message(if (text.length > MAX_MESSAGE_CHARS) text.take(MAX_MESSAGE_CHARS).trimEnd() + ELLIPSIS else text, Palette.DANGER))
        }
    }

    private fun MutableList<Item>.tape(path: PublishedPath, status: State, telemetry: Telemetry) {
        val frames = path.plan.tape.frameCount
        val cursor = (status as? State.Executing)?.frame ?: if (status is State.Complete) frames else 0
        val runway = frames - cursor
        val runwayColor = when {
            !path.partial -> Palette.OK
            runway < STARVING_RUNWAY_FRAMES -> Palette.DANGER
            runway < 2 * STARVING_RUNWAY_FRAMES -> Palette.WARNING
            else -> Palette.OK
        }
        section("TAPE")
        add(Item.Bar(if (frames > 0) cursor.toFloat() / frames else 0f, runwayColor))
        row(Cell("frame", "$cursor/$frames"), Cell("runway", if (path.partial) "$runway" else "$runway to goal", runwayColor))
        row(Cell("adopted", "${telemetry.adopted}/${telemetry.adopted + telemetry.rejectedImprovements}"), Cell("repairs", telemetry.repairs))
        row(Cell("holds", telemetry.holds), Cell("recovered", telemetry.recoveries))
        row(Cell("pushes", telemetry.pushes), Cell("absorbed", telemetry.absorbed))
        row(
            Cell("ratio", if (!path.partial && path.excessRatio.isFinite()) "%.2fx".format(path.excessRatio) else "-"),
            Cell("deviation", if (telemetry.maxDeviation > 0.0) "%.0e".format(telemetry.maxDeviation) else "0"),
        )
        movementMix(path.plan.segments.map { it.movement to it.frameCount })
    }

    private fun MutableList<Item>.timing(status: State, telemetry: Telemetry) {
        val path = telemetry.published
        val startup = PathingService.diagnostics?.startup
        if (path == null && startup == null) return
        section("TIMING")
        row(
            Cell("route", startup?.let { "${it.routeMillis} ms" } ?: "-"),
            Cell("tape", path?.let { "${it.planMillis} ms" } ?: "-"),
        )
        row(
            Cell("since request", startup?.let { "${it.sinceRequestMillis} ms" } ?: "-"),
            Cell("entities", startup?.entities?.toString() ?: "-"),
        )
        val runway = path?.let { tape ->
            val frames = tape.plan.tape.frameCount
            frames - ((status as? State.Executing)?.frame ?: if (status is State.Complete) frames else 0)
        }
        val now = System.nanoTime()
        if (runway != null && now - runwaySampledNanos >= GRAPH_SAMPLE_NANOS) {
            runwaySampledNanos = now
            if (runwayHistory.size == GRAPH_SAMPLES) runwayHistory.removeFirst()
            runwayHistory.addLast(runway.toFloat())
        }
        if (runwayHistory.size >= 2) {
            val starving = runway != null && path?.partial == true && runway < STARVING_RUNWAY_FRAMES
            add(Item.Graph(runwayHistory.toList(), STARVING_RUNWAY_FRAMES.toFloat(), if (starving) Palette.DANGER else Palette.OK))
            add(Item.Message("planned frames ahead, last ${GRAPH_SAMPLES * GRAPH_SAMPLE_NANOS / 1_000_000_000L} s", Palette.MUTED))
        }
    }

    private fun MutableList<Item>.events(telemetry: Telemetry) {
        if (telemetry.events.isEmpty()) return
        section("EVENTS")
        val now = System.currentTimeMillis()
        telemetry.events.takeLast(SHOWN_EVENTS).asReversed().forEach { event ->
            val color = when (event.kind) {
                "replan", "hold" -> Palette.WARNING
                "stop" -> Palette.DANGER
                else -> Palette.TEXT
            }
            add(Item.Message("%-8s %3d s  %s".format(event.kind, (now - event.atMillis) / 1000, event.detail.take(MAX_EVENT_CHARS)), color))
        }
    }

    private fun MutableList<Item>.rehearsal(view: RehearsalView) {
        section("PLAN")
        val history = view.history
        val best = history.lastOrNull()?.frames
        val spine = history.firstOrNull()?.frames
        row(
            Cell("best", best?.let { "$it  %.2f s".format(it / Vanilla.TICKS_PER_SECOND.toDouble()) } ?: "-", Palette.OK),
            Cell("gain", if (best != null && spine != null) "%.1f%%".format(100.0 * (spine - best) / spine) else "-"),
        )
        row(Cell("spine", spine?.toString() ?: "-"), Cell("improved", (history.size - 1).coerceAtLeast(0)))
        if (!view.finished && spine != null) row(Cell("temperature", view.temperature?.let { "%.2f f".format(it) } ?: "greedy"))
        row(Cell(if (view.finished) "converged" else "refining", if (view.finished) "" else view.progress, if (view.finished) Palette.OK else Palette.TEXT))
        val values = history.takeLast(SPARK_ROUNDS).map { it.frames }
        if (values.isNotEmpty()) add(Item.Spark(values, best))
    }

    private fun MutableList<Item>.search(status: State) {
        val live = status is State.Planning || status is State.Executing || status is State.Aligning || status is State.Rehearsing && !status.finished
        val stats = PathingService.diagnostics?.stats
        if (live && stats != null) liveSearch(stats)
        else PathingService.diagnostics?.lastExhaustion?.let { lastSearch(it) }
    }

    private fun MutableList<Item>.liveSearch(stats: SearchStats) {
        sampleRate(stats.expansions)
        section("SEARCH")
        row(Cell("expanded", compact(stats.expansions)), Cell("rate", "${compact(expansionsPerSecond.toLong())}/s"))
        row(Cell("open", stats.openAnchors), Cell("parked", stats.parkedAnchors))
        row(Cell("spent", stats.spentAnchors), Cell("blocked", stats.blockedAttempts))
        row(Cell("route", "${stats.deepestRouteIndex}/${stats.routeNodes}"), Cell("solutions", stats.solutionsFound))
        row(Cell("window", "${compact(stats.windowExpansions)}/${compact(stats.windowBudget)}"), Cell("restarts", stats.tapeRestarts))
    }

    private fun MutableList<Item>.lastSearch(report: SearchStats) {
        section("LAST SEARCH")
        row(Cell("exit", report.exit.name.lowercase().replace('_', ' '), exitColor(report.exit)))
        row(Cell("expanded", compact(report.expansions)), Cell("route", "${report.deepestRouteIndex}/${report.routeNodes}"))
        row(Cell("solutions", report.solutionsFound), Cell("restarts", report.tapeRestarts))
    }

    private fun MutableList<Item>.coarse() {
        val sample = PathingService.diagnostics?.coarse ?: return
        section("COARSE")
        row(Cell("frames", sample.frames), Cell("settle", "${sample.settleMillis} ms"))
        row(Cell("graph", compact(sample.graphNodes)), Cell("anchors", sample.anchors))
    }

    private fun MutableList<Item>.world() {
        val world = PathingService.world ?: return
        section("WORLD")
        row(Cell("sections", compact(world.sectionsDerived)), Cell("changes", compact(world.blockChanges)))
        row(Cell("revision", compact(world.revision)))
    }

    private fun MutableList<Item>.movementMix(parts: List<Pair<MovementId, Int>>) {
        val total = parts.sumOf { it.second }
        if (total <= 0) return
        val frames = LinkedHashMap<MovementId, Int>()
        parts.forEach { (movement, count) -> frames.merge(movement, count, Int::plus) }
        val ordered = frames.entries.sortedByDescending { it.value }
        val shares = ordered.map { (movement, count) -> PathingService.renderConfig.movementColor(movement) to count.toFloat() / total }
        val legend = ordered.take(MIX_LEGEND_ENTRIES).joinToString("   ") { (movement, count) -> "${movement.key} ${100 * count / total}%" }
        add(Item.Mix(shares, legend))
    }

    private fun badge(status: State, telemetry: Telemetry): Pair<String, Color> = when (status) {
        State.Idle -> "IDLE" to Palette.MUTED
        is State.Settling -> "SETTLING" to Palette.WARNING
        is State.Planning -> "PLANNING" to Palette.ACCENT
        is State.Rehearsing -> if (status.finished) "PLAN READY" to Palette.OK else if (status.bestFrames == null) "PLANNING SPINE" to Palette.ACCENT else "REFINING PLAN" to Palette.ACCENT
        is State.Aligning -> "ALIGNING %.1f deg".format(status.yawError) to Palette.ACCENT
        is State.Executing -> "WALKING" to Palette.OK
        is State.Complete -> "ARRIVED in ${status.frames} frames" to Palette.OK
        is State.Failed -> "FAILED" to Palette.DANGER
    }

    private fun goal(status: State, telemetry: Telemetry): String? = when (status) {
        is State.Settling -> status.goal
        is State.Planning -> status.goal
        is State.Rehearsing -> status.goal
        else -> telemetry.published?.finalGoal?.toString()
    }

    private fun exitColor(exit: SearchExit): Color = when (exit) {
        SearchExit.SOLVED -> Palette.OK
        SearchExit.BUDGET -> Palette.WARNING
        else -> Palette.DANGER
    }

    /** Expansions per second, smoothed over the stats the search publishes a few times a second. */
    private fun sampleRate(expansions: Int) {
        val now = System.nanoTime()
        if (rateExpansions < 0 || expansions < rateExpansions) {
            rateExpansions = expansions
            rateNanos = now
            expansionsPerSecond = 0.0
            return
        }
        val seconds = (now - rateNanos) / 1e9
        if (seconds < RATE_WINDOW_SECONDS) return
        val instant = (expansions - rateExpansions) / seconds
        expansionsPerSecond = if (expansionsPerSecond == 0.0) instant else expansionsPerSecond + (instant - expansionsPerSecond) * RATE_SMOOTHING
        rateExpansions = expansions
        rateNanos = now
    }

    /** 1234 -> "1.2k", 1_234_567 -> "1.2M": counters that only need their magnitude. */
    private fun compact(value: Number): String {
        val v = value.toLong()
        return when {
            v >= 1_000_000 -> "%.1fM".format(v / 1e6)
            v >= 10_000 -> "%.0fk".format(v / 1e3)
            v >= 1_000 -> "%.1fk".format(v / 1e3)
            else -> v.toString()
        }
    }

    private object Palette {
        val TEXT = Color(235, 238, 245)
        val MUTED = Color(148, 163, 184)
        val HEADING = Color(203, 213, 225)
        val ACCENT = Color(96, 165, 250)
        val OK = Color(52, 211, 153)
        val WARNING = Color(251, 191, 36)
        val DANGER = Color(248, 113, 113)
        val TRACK = Color(255, 255, 255, 28)
        val HAIRLINE = Color(148, 163, 184, 70)
        val CARD = Color(15, 17, 23, 175)
    }

    private const val SPARK_ROUNDS = 20
    private const val GRAPH_SAMPLES = 240
    private const val GRAPH_SAMPLE_NANOS = 50_000_000L
    private const val SHOWN_EVENTS = 5
    private const val MAX_EVENT_CHARS = 64
    private const val BAR_FILL = 0.7f
    private const val MAX_MESSAGE_CHARS = 200
    private const val MIX_LEGEND_ENTRIES = 4
    private const val ELLIPSIS = "..."
    private const val RATE_WINDOW_SECONDS = 0.5
    private const val RATE_SMOOTHING = 0.5

    private const val STARVING_RUNWAY_FRAMES = 20
}
