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

package com.lambda.config.blocks

import com.lambda.config.Config
import com.lambda.config.ConfigBlock
import com.lambda.config.Group
import java.awt.Color
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.intSetting

/**
 * One palette, three families: cool blues for the plan (route, graph), mint for the
 * certified tape, warm amber and red for warnings and failures. Neutral greys for what
 * is already behind the body.
 */
class PathingRenderSettings(override val c: Config) : PathingRenderConfig, ConfigBlock {
    @Group(LAYERS_GROUP)
    override val enabled by c.boolSetting("Render", true, "Draw the walk in the world. Numbers live in the Pathing HUD element.")

    @Group(LAYERS_GROUP)
    override val preset by c.enumSetting(
        "Preset", PathingRenderConfig.Preset.Explain,
        "Clean draws the tape and the goal. Explain adds the route, the candidates, mobs and events. Debug adds the search tree, rollouts and trails. Custom picks every layer by hand.",
    ) { enabled }

    private val custom get() = preset == PathingRenderConfig.Preset.Custom

    private fun layer(clean: Boolean, explain: Boolean, debug: Boolean, chosen: Boolean): Boolean = when (preset) {
        PathingRenderConfig.Preset.Clean -> clean
        PathingRenderConfig.Preset.Explain -> explain
        PathingRenderConfig.Preset.Debug -> debug
        PathingRenderConfig.Preset.Custom -> chosen
    }

    @Group(LAYERS_GROUP)
    override val depthTest by c.boolSetting("Depth Test", false, "Hide the drawing behind blocks.") { enabled }

    @Group(STYLE_GROUP)
    override val renderOccluded by c.boolSetting("Show Occluded", true, "Keep the tape and the goal visible behind blocks as a dim dotted line.") { enabled && depthTest }

    @Group(STYLE_GROUP)
    override val glow by c.boolSetting("Glow", true, "A soft halo and a bright core on the certified tape.") { enabled && renderTrajectory }

    @Group(STYLE_GROUP)
    override val bloom by c.boolSetting("Bloom", true, "A second pass that blurs the tape's light into a soft glow. Turn it off if it clashes with a shader pack.") { enabled && renderTrajectory && glow }

    @Group(STYLE_GROUP)
    override val bloomRadius by c.intSetting("Bloom Reach", 9, 2..40, 1, "Reach of the glow in pixels on a 1080p screen.", unit = " px") { enabled && renderTrajectory && glow && bloom }

    @Group(STYLE_GROUP)
    override val pulses by c.boolSetting("Tempo Pulses", true, "Light running along the tape at the planned pace: pulses bunch up where the walk slows down.") { enabled && renderTrajectory }

    @Group(STYLE_GROUP)
    override val transitions by c.boolSetting("Transitions", true, "Draw a new tape on from where it differs, dissolve what it replaced and let dashes flow in walking direction.") { enabled }

    @Group(STYLE_GROUP)
    override val paceTint by c.boolSetting("Pace Tint", true, "Shade the tape toward the slow span colour where the plan loses speed.") { enabled && renderTrajectory }

    @Group(LAYERS_GROUP)
    private val renderCoarseRouteChoice by c.boolSetting("Coarse Route", true, "The plan's skeleton: one colour per movement kind.") { enabled && custom }

    override val renderCoarseRoute: Boolean get() = layer(false, true, true, renderCoarseRouteChoice)

    @Group(LAYERS_GROUP)
    override val renderTrajectory by c.boolSetting("Trajectory", true, "The certified tape: dim behind the body, bright ahead of it.") { enabled }

    @Group(LAYERS_GROUP)
    override val renderUseMarkers by c.boolSetting("Use Marks", true, "Where the tape uses a block: the crosshair ray from the eye to the clicked point, and the block's shape after the click.") { enabled && renderTrajectory }

    @Group(LAYERS_GROUP)
    private val renderSplicesChoice by c.boolSetting("Splice Marks", false, "Where one controller hands over to the next.") { enabled && custom && renderTrajectory }

    override val renderSplices: Boolean get() = layer(false, false, true, renderSplicesChoice)

    @Group(LAYERS_GROUP)
    private val renderTrailChoice by c.boolSetting("Live Trail", true, "Where the body actually went. Separation from the trajectory is simulator error.") { enabled && custom }

    override val renderTrail: Boolean get() = layer(false, false, true, renderTrailChoice)

    @Group(LAYERS_GROUP)
    override val renderGoal by c.boolSetting("Goal", true, "A ring at the leg's goal and a beacon at the final one.") { enabled }

    @Group(LAYERS_GROUP)
    private val renderEntitiesChoice by c.boolSetting("Entities", true, "A ring under every mob and player the planner simulates pushes from.") { enabled && custom }

    override val renderEntities: Boolean get() = layer(false, true, true, renderEntitiesChoice)

    @Group(LAYERS_GROUP)
    private val renderEventsChoice by c.boolSetting("Event Marks", true, "Where the walk last replanned, held or kept its tape after a mismatch; fades after a few seconds.") { enabled && custom }

    override val renderEvents: Boolean get() = layer(false, true, true, renderEventsChoice)

    @Group(LAYERS_GROUP)
    private val renderImprovementsChoice by c.boolSetting(
        "Improvements", true,
        "What the plan improver changed: every dropped stretch in red, older ones paler, and the latest new stretch in green.",
    ) { enabled && custom }

    override val renderImprovements: Boolean get() = layer(false, false, true, renderImprovementsChoice)

    @Group(LAYERS_GROUP)
    private val renderPlanningChoice by c.boolSetting(
        "Live Planning", false,
        "The coarse route the moment D* converges and every rollout as the search tries it.",
    ) { enabled && custom }

    override val renderPlanning: Boolean get() = layer(false, false, true, renderPlanningChoice)

    @Group(LAYERS_GROUP)
    private val renderCandidatesChoice by c.boolSetting(
        "Candidates", false,
        "The distinct continuations the search is choosing between, as faint tubes: the best in the tape colour, the others fainter the lower they rank.",
    ) { enabled && custom }

    override val renderCandidates: Boolean get() = layer(false, true, true, renderCandidatesChoice)

    @Group(LAYERS_GROUP)
    override val candidateCount by c.intSetting(
        "Candidate Count", 6, 1..32, 1,
        "How many of the best continuations to draw.",
    ) { enabled && renderCandidates }

    @Group(LAYERS_GROUP)
    private val renderPlanGraphChoice by c.boolSetting(
        "Plan Graph", true,
        "The plan's decision graph: a diamond at every junction a repair may cut at, dotted alternates.",
    ) { enabled && custom }

    override val renderPlanGraph: Boolean get() = layer(false, false, true, renderPlanGraphChoice)

    @Group(LAYERS_GROUP)
    override val renderPlanGraphPace by c.boolSetting(
        "Plan Graph Pace", false,
        "Shade each span of the plan graph by its pace, fast to slow, on top of the tape.",
    ) { enabled && renderPlanGraph }

    @Group(LAYERS_GROUP)
    private val renderSearchTreeChoice by c.boolSetting(
        "Search Tree", true,
        "What the search is weighing: open branches solid, the best rival dashed, parked ones dotted.",
    ) { enabled && custom }

    override val renderSearchTree: Boolean get() = layer(false, false, true, renderSearchTreeChoice)

    @Group(LAYERS_GROUP)
    override val renderSearchTreeNodes by c.boolSetting("Search Tree Nodes", true, "Mark the anchors themselves.") { enabled && renderSearchTree }

    @Group(LAYERS_GROUP)
    private val renderFlowChoice by c.boolSetting(
        "Field Flow", true,
        "The coarse map as a river network: every cell's best next step toward the goal, wider and brighter the more cells drain through it.",
    ) { enabled && custom }

    override val renderFlow: Boolean get() = layer(false, true, true, renderFlowChoice)

    @Group(LAYERS_GROUP)
    private val renderContoursChoice by c.boolSetting(
        "Field Contours", true,
        "Lines of equal travel time to the goal on the ground, one per second, over a faint tint.",
    ) { enabled && custom }

    override val renderContours: Boolean get() = layer(false, true, true, renderContoursChoice)

    @Group(LAYERS_GROUP)
    override val renderGraph by c.boolSetting(
        "Search Graph", false,
        "The lazy coarse graph: every transition D* materialised, in its movement colour; the descent bright.",
    ) { enabled }

    @Group(LAYERS_GROUP)
    override val renderGraphFrontier by c.boolSetting("Graph Frontier", true, "Ring the cells still queued.") { enabled && renderGraph }

    @Group(LAYERS_GROUP)
    override val renderGraphEdges by c.boolSetting("Graph Edges", true, "Every materialised transition; the one the descent takes is bright, the rest faint.") { enabled && renderGraph }

    @Group(LAYERS_GROUP)
    override val renderGraphCells by c.boolSetting("Graph Cells", false, "Shade each touched cell by its remaining cost, as a carpet under the transitions.") { enabled && renderGraph }

    @Group(SIZE_GROUP)
    override val coarseWidth by c.intSetting("Coarse Width", 28, 1..150, 1, unit = " px") { enabled && renderCoarseRoute }

    @Group(SIZE_GROUP)
    override val trajectoryWidth by c.intSetting("Trajectory Width", 64, 1..150, 1, unit = " px") { enabled && renderTrajectory }

    @Group(SIZE_GROUP)
    override val tapeWidth by c.doubleSetting("Ribbon Width", 0.045, 0.01..0.3, 0.005, unit = " blocks") { enabled && renderTrajectory }

    @Group(SIZE_GROUP)
    override val trailWidth by c.intSetting("Trail Width", 24, 1..150, 1, unit = " px") { enabled && renderTrail }

    @Group(SIZE_GROUP)
    override val searchTreeWidth by c.intSetting("Search Tree Width", 18, 1..150, 1, unit = " px") { enabled && renderSearchTree }

    @Group(SIZE_GROUP)
    override val graphEdgeWidth by c.intSetting("Graph Edge Width", 10, 1..80, 1, unit = " px") { enabled && renderGraph && renderGraphEdges }

    @Group(SIZE_GROUP)
    override val graphNodeSize by c.doubleSetting("Graph Cell Size", 0.5, 0.05..0.8, 0.01) { enabled && renderGraph }

    @Group(SIZE_GROUP)
    override val searchTreeNodeSize by c.doubleSetting("Search Tree Node Size", 0.1, 0.01..0.5, 0.01) { enabled && renderSearchTree && renderSearchTreeNodes }

    @Group(SIZE_GROUP)
    override val junctionSize by c.doubleSetting("Junction Size", 0.18, 0.02..0.6, 0.01) { enabled && renderPlanGraph }

    @Group(BUDGET_GROUP)
    override val fieldRadius by c.doubleSetting("Field Radius", 32.0, 8.0..96.0, 1.0, unit = " blocks") { enabled && (renderFlow || renderContours) }

    @Group(BUDGET_GROUP)
    override val graphRadius by c.doubleSetting("Graph View Radius", 96.0, 8.0..256.0, 1.0, unit = " blocks") { enabled && renderGraph }

    @Group(BUDGET_GROUP)
    override val graphCellBudget by c.intSetting("Graph Cell Budget", 16384, 64..131072, 256) { enabled && renderGraph }

    @Group(BUDGET_GROUP)
    override val graphEdgeBudget by c.intSetting("Graph Edge Budget", 32768, 64..524288, 512) { enabled && renderGraph && renderGraphEdges }

    @Group(MOVEMENT_GROUP)
    override val walkColor by c.colorSetting("Walk", Color(96, 165, 250, 230)) { enabled }

    @Group(MOVEMENT_GROUP)
    override val stepUpColor by c.colorSetting("Step Up", Color(129, 140, 248, 230)) { enabled }

    @Group(MOVEMENT_GROUP)
    override val walkOffColor by c.colorSetting("Walk Off", Color(56, 189, 248, 230)) { enabled }

    @Group(MOVEMENT_GROUP)
    override val dropColor by c.colorSetting("Drop", Color(45, 212, 191, 230)) { enabled }

    @Group(MOVEMENT_GROUP)
    override val jumpColor by c.colorSetting("Jump", Color(251, 146, 60, 235)) { enabled }

    @Group(MOVEMENT_GROUP)
    override val bounceColor by c.colorSetting("Bounce", Color(163, 230, 53, 235)) { enabled }

    @Group(MOVEMENT_GROUP)
    override val climbColor by c.colorSetting("Climb / Ladder", Color(232, 121, 249, 235)) { enabled }

    @Group(MOVEMENT_GROUP)
    override val swimColor by c.colorSetting("Swim", Color(59, 130, 246, 235)) { enabled }

    @Group(MOVEMENT_GROUP)
    override val unknownMovementColor by c.colorSetting("Other", Color(203, 213, 225, 200)) { enabled }

    @Group(TAPE_GROUP)
    override val trajectoryColor by c.colorSetting("Trajectory Ahead", Color(52, 211, 153, 245)) { enabled && renderTrajectory }

    @Group(TAPE_GROUP)
    override val executedColor by c.colorSetting("Trajectory Behind", Color(148, 163, 184, 120)) { enabled && renderTrajectory }

    @Group(TAPE_GROUP)
    override val trailColor by c.colorSetting("Live Trail", Color(255, 255, 255, 235)) { enabled && renderTrail }

    @Group(TAPE_GROUP)
    override val useMarkerColor by c.colorSetting("Use Mark", Color(96, 165, 250, 240)) { enabled && renderUseMarkers }

    @Group(TAPE_GROUP)
    override val improvementAddedColor by c.colorSetting("Improvement Added", Color(74, 222, 128, 245)) { enabled && renderImprovements }

    @Group(TAPE_GROUP)
    override val improvementRemovedColor by c.colorSetting("Improvement Removed", Color(239, 68, 68, 230)) { enabled && renderImprovements }

    @Group(TAPE_GROUP)
    override val improvementOldestRemovedColor by c.colorSetting("Improvement Removed (Oldest)", Color(254, 202, 202, 110)) { enabled && renderImprovements }

    @Group(TAPE_GROUP)
    override val spliceColor by c.colorSetting("Splice Mark", Color(125, 211, 252, 220)) { enabled && renderSplices }

    @Group(TAPE_GROUP)
    override val stopColor by c.colorSetting("Certified Stop", Color(52, 211, 153, 255)) { enabled && renderTrajectory }

    @Group(TAPE_GROUP)
    override val partialStopColor by c.colorSetting("Partial Tape End", Color(251, 191, 36, 255)) { enabled && renderTrajectory }

    @Group(TAPE_GROUP)
    override val goalColor by c.colorSetting("Goal", Color(250, 204, 21, 255)) { enabled && renderGoal }

    @Group(PLANNING_GROUP)
    override val attemptColor by c.colorSetting("Certified Attempt", Color(52, 211, 153, 110)) { enabled && renderPlanning }

    @Group(PLANNING_GROUP)
    override val rejectColor by c.colorSetting("Rejected", Color(248, 113, 113, 255)) { enabled }


    @Group(PLANNING_GROUP)
    override val candidateColor by c.colorSetting("Other Candidates", Color(167, 139, 250, 120)) { enabled && renderCandidates }

    @Group(GRAPH_GROUP)
    override val graphNearColor by c.colorSetting("Near Goal", Color(52, 211, 153, 170)) { enabled && (renderGraph || renderFlow || renderContours) }

    @Group(GRAPH_GROUP)
    override val graphFarColor by c.colorSetting("Far From Goal", Color(67, 56, 202, 160)) { enabled && (renderGraph || renderFlow || renderContours) }

    @Group(GRAPH_GROUP)
    override val graphUnreachableColor by c.colorSetting("Unreachable", Color(60, 60, 70, 120)) { enabled && renderGraph }

    @Group(GRAPH_GROUP)
    override val graphFrontierColor by c.colorSetting("Frontier", Color(251, 146, 60, 235)) { enabled && renderGraphFrontier }

    @Group(GRAPH_GROUP)
    override val graphAnchorColor by c.colorSetting("Optimistic Anchor", Color(232, 121, 249, 230)) { enabled && renderGraph }

    @Group(GRAPH_GROUP)
    override val junctionColor by c.colorSetting("Junction", Color(125, 211, 252, 240)) { enabled && renderPlanGraph }

    @Group(GRAPH_GROUP)
    override val unsettledJunctionColor by c.colorSetting("Junction (airborne)", Color(251, 146, 60, 200)) { enabled && renderPlanGraph }

    @Group(GRAPH_GROUP)
    override val segmentFastColor by c.colorSetting("Span Fast", Color(52, 211, 153, 220)) { enabled && renderPlanGraph }

    @Group(GRAPH_GROUP)
    override val segmentSlowColor by c.colorSetting("Span Slow", Color(248, 113, 113, 220)) { enabled && renderPlanGraph }

    @Group(TREE_GROUP)
    override val spineColor by c.colorSetting("Spine", Color(52, 211, 153, 245)) { enabled && renderSearchTree }

    @Group(TREE_GROUP)
    override val treeBestColor by c.colorSetting("Best Rival", Color(253, 224, 71, 240)) { enabled && renderSearchTree }

    @Group(TREE_GROUP)
    override val treeOpenColor by c.colorSetting("Open", Color(251, 146, 60, 200)) { enabled && renderSearchTree }

    @Group(TREE_GROUP)
    override val treeParkedColor by c.colorSetting("Parked", Color(167, 139, 250, 170)) { enabled && renderSearchTree }

    @Group(TREE_GROUP)
    override val treeSpentColor by c.colorSetting("Spent", Color(120, 120, 130, 120)) { enabled && renderSearchTree }

    @Group(TREE_GROUP)
    override val treeInteriorColor by c.colorSetting("Interior", Color(90, 110, 140, 90)) { enabled && renderSearchTree }

    private companion object {
        const val LAYERS_GROUP = "Layers"
        const val STYLE_GROUP = "Style"
        const val SIZE_GROUP = "Sizes"
        const val BUDGET_GROUP = "Graph Budgets"
        const val MOVEMENT_GROUP = "Movement Colors"
        const val TAPE_GROUP = "Tape Colors"
        const val PLANNING_GROUP = "Planning Colors"
        const val GRAPH_GROUP = "Graph Colors"
        const val TREE_GROUP = "Search Tree Colors"
    }
}
