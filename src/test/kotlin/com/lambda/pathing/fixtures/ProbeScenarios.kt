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

package com.lambda.pathing.fixtures

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.coarse.CoarsePlanner
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.coarse.SimpleMoveLibrary
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseMoveCosts
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.planning.PathPlanResult
import com.lambda.pathing.planning.walkHorizon
import com.lambda.pathing.search.SearchConfig
import com.lambda.pathing.search.SearchStats
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.CellEdit
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import pathing.BedrockFieldLayout
import kotlin.math.atan2

/** The shared corpus the planner probes measure against, and one way to plan over it. */
internal object ProbeScenarios {

    val PROFILE = PlayerPhysicsProfile.VANILLA

    class Scenario(
        val name: String,
        val environment: SnapshotSimulationEnvironment,
        val start: Stance,
        val goal: Stance,
        val options: SimpleMoveOptions,
    )

    class Outcome(
        val result: PathPlanResult,
        val exhaustions: List<SearchStats>,
        /** Kept so a probe can drive the real search machinery over the same world. */
        val planner: CoarsePlanner,
        val route: CoarseRoutePlan,
    )

    fun all(): List<Scenario> = buildList {
        for (seed in 1..4) add(parkour(seed))
        val surface = BedrockFieldLayout.standableSurface(BedrockFieldLayout.solidCells())
        val head = surface.filter { it.x <= 2 }.minByOrNull { it.z * it.z }!!
        val tail = surface.filter { it.x >= BedrockFieldLayout.LENGTH - 3 }.minByOrNull { it.z * it.z }!!
        add(
            Scenario(
                "bedrock-traverse", bedrockEnvironment(),
                Stance(head.x, head.y, head.z), Stance(tail.x, tail.y, tail.z),
                SimpleMoveOptions(maxJumpDrop = 2),
            )
        )
    }

    /**
     * The default-configuration plan for a scenario, computed once per JVM.
     *
     * Several probes want the same corpus planned the same way, and this task shares a
     * JVM with `HorizonWalkProbeTest`, which walks against a real wall clock: re-planning
     * per probe burned enough CPU to starve it into intermittent failure.
     */
    private val defaultPlans = HashMap<String, Outcome>()

    @Synchronized
    fun planned(scenario: Scenario): Outcome =
        defaultPlans.getOrPut(scenario.name) { plan(scenario) }

    /**
     * A two-scenario subset for comparative sweeps.
     *
     * A sweep reads relative differences between settings, and one parkour course plus the
     * long traverse separates them as well as five do. The corpus task shares a JVM with a
     * wall-clock test, so the other three are cost without signal.
     */
    /** Same terrain/options as the recorded courses, with independent holdout seeds. */
    fun parkour(seed: Int): Scenario {
        val course = ParkourCourseLayout.course(jumps = 20, seed = seed)
        return Scenario(
            "course-$seed", courseEnvironment(course), course.start, course.goal,
            SimpleMoveOptions(maxJumpSpan = 3, maxJumpDrop = 2),
        )
    }

    fun sample(): List<Scenario> = all().filter { it.name == "course-2" || it.name == "bedrock-traverse" }

    fun plan(
        scenario: Scenario,
        parallelism: Int = 1,
        microsPerExpansion: Long = 640L,
        maxTemperature: Double = 1.0,
        frontierPerKey: Int = 3,
        probe: com.lambda.pathing.search.SearchProbe = com.lambda.pathing.search.SearchProbe.NONE,
        constraints: MotionConstraints = MotionConstraints(),
        initialYaw: Double? = null,
        initialOffset: Pair<Double, Double> = 0.5 to 0.5,
        latencyTicks: Int = VirtualExecutor.ADOPTION_LATENCY_TICKS,
    ): Outcome {
        val moves = SimpleMoveLibrary.build(
            costs = CoarseMoveCosts.measured(),
            options = scenario.options,
        )
        val planner = CoarsePlanner(scenario.environment, moves, scenario.start, scenario.goal)
        check(planner.repair().converged) { "${scenario.name}: coarse search did not converge" }
        planner.expandSearchField()
        val route = checkNotNull(planner.routePlan(0L)) { "${scenario.name}: no coarse route" }

        val dx = (scenario.goal.x - scenario.start.x).toDouble()
        val dz = (scenario.goal.z - scenario.start.z).toDouble()
        val clock = VirtualSearchClock(microsPerExpansion = microsPerExpansion)
        val executor = VirtualExecutor(clock, latencyTicks)
        val exhaustions = ArrayList<SearchStats>()
        val result = walkHorizon(
            route, planner,
            MovementSimulationState.synthetic(
                profile = PROFILE,
                position = Vec3d(scenario.start.x + initialOffset.first, scenario.start.y.toDouble(), scenario.start.z + initialOffset.second),
                rotation = Rotation(initialYaw ?: Math.toDegrees(atan2(-dx, dz)), 0.0),
                velocity = Vec3d(0.0, -0.0784, 0.0),
                onGround = true,
            ),
            PROFILE, scenario.environment, constraints,
            execution = executor,
            publish = { path, _ -> executor.offer(path) },
            started = System.currentTimeMillis(),
            clock = clock,
            parallelism = parallelism,
            onConcluded = { exhaustions += it },
            searchConfig = SearchConfig.horizon().copy(maxTemperature = maxTemperature, frontierPerKey = frontierPerKey),
            probe = probe,
        )
        return Outcome(result, exhaustions, planner, route)
    }

    private fun courseEnvironment(course: ParkourCourseLayout.Course): SnapshotSimulationEnvironment =
        SnapshotSimulationEnvironment.synthetic(
            bounds = SimulationSnapshotBounds(
                course.pads.minOf { it.x } - 4, 90, course.pads.minOf { it.z } - 6,
                course.pads.maxOf { it.x } + 4, 120, course.pads.maxOf { it.z } + 6,
            ),
            blocks = course.pads.associate {
                BlockPos(it.x, it.y, it.z) to SnapshotBlockPhysics(
                    ParkourCourseLayout.PadShape.BLOCK.shape(), coarseVoxel = CoarseVoxel.FULL_BLOCK,
                )
            },
        )

    /** The default-cost move library nearly every fixture builds; options vary per test. */
    fun moveLibrary(options: SimpleMoveOptions = SimpleMoveOptions()) = SimpleMoveLibrary.build(
        costs = CoarseMoveCosts.measured(options.allowSprint),
        options = options,
    )

    fun bedrockEnvironment() = SnapshotSimulationEnvironment.synthetic(
        bounds = SimulationSnapshotBounds(
            -2, 56, -BedrockFieldLayout.HALF_WIDTH - 2,
            BedrockFieldLayout.LENGTH + 1, 71, BedrockFieldLayout.HALF_WIDTH + 2,
        ),
        blocks = BedrockFieldLayout.solidCells().associate {
            BlockPos(it.x, it.y, it.z) to SnapshotBlockPhysics.FULL_CUBE
        },
    )
}

internal fun resting(position: Vec3d, yaw: Double = 0.0): MovementSimulationState = MovementSimulationState.synthetic(
    profile = ProbeScenarios.PROFILE,
    position = position,
    rotation = Rotation(yaw, 0.0),
    velocity = Vec3d(0.0, -0.0784, 0.0),
    onGround = true,
)

internal fun walkFrom(
    route: CoarseRoutePlan,
    planner: CoarsePlanner,
    start: MovementSimulationState,
    environment: SnapshotSimulationEnvironment,
    constraints: MotionConstraints = MotionConstraints(),
    rootEdits: List<CellEdit> = emptyList(),
): PathPlanResult = walkHorizon(
    route, planner, start, ProbeScenarios.PROFILE, environment, constraints,
    publish = { _, _ -> },
    started = System.currentTimeMillis(),
    rootEdits = rootEdits,
)
