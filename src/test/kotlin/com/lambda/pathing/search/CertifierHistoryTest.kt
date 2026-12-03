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

package com.lambda.pathing.search

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.coarse.CoarseRoutePlan
import com.lambda.pathing.core.PathingChunk
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.movement.InputTape
import com.lambda.pathing.physics.MovementSimulationInput
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.rollout.SimulatedTrajectoryFrame
import com.lambda.pathing.rollout.TrajectoryRolloutEngine
import com.lambda.pathing.search.expansion.RouteState
import com.lambda.pathing.search.plan.replaysUnchanged
import com.lambda.pathing.search.publication.Certifier
import com.lambda.pathing.search.publication.Publications
import com.lambda.pathing.search.tree.Solution
import com.lambda.pathing.search.tree.ValueAnchor
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import it.unimi.dsi.fastutil.longs.LongArrayList
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkSectionPos
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CertifierHistoryTest {
	private val profile = ProbeScenarios.PROFILE
	private val environment = SnapshotSimulationEnvironment.streaming(SimulationSnapshotBounds(-16, 96, -16, 95, 111, 15)) {}.apply {
		val stone = SnapshotBlockPhysics.of(VoxelShapes.fullCube())
		val floor = HashMap<BlockPos, SnapshotBlockPhysics>()
		for (x in -2..80) for (z in -2..2) floor[BlockPos(x, 99, z)] = stone
		ImmutableSnapshotSection.sectionsOf(floor).forEach { (key, section) -> install(key, section) }
	}
	private val east = Rotation(-90.0, 0.0)
	private val sprint = MovementSimulationInput(forward = 1.0, sprint = true, rotation = east)
	private val walk = MovementSimulationInput(forward = 1.0, rotation = east)
	private val idle = MovementSimulationInput(rotation = east)
	private val initial = MovementSimulationState.synthetic(profile, Vec3d(2.5, 100.0, 0.5), east)
	private val root = ValueAnchor(initial, Stance(2, 100, 0), 0, 0, 0, null, emptyList())
	private val executed = 100
	private val feedback = object : ExecutionFeedback {
		override fun cursorFrame(): Int = executed
		override fun adoptedSequence(): Long = 1L
		override fun refusedSequence(): Long = 0L
	}
	private val publications = Publications(feedback)
	private val certifier = Certifier(
		initial, profile, environment, { false },
		RouteState(CoarseRoutePlan(0L, listOf(root.stance), emptyList(), 0.0, emptySet()), environment),
		AttemptAccumulator(SearchProbe.NONE), publications,
	)

	private fun extend(parent: ValueAnchor, inputs: List<MovementSimulationInput>): ValueAnchor {
		val frames = simulate(parent.state, inputs)
		val state = frames.last().state
		return ValueAnchor(state, Stance(state.position.x.toInt(), 100, 0), parent.elapsed + inputs.size, 0, 0, parent, inputs)
	}

	private fun simulate(from: MovementSimulationState, inputs: List<MovementSimulationInput>): List<SimulatedTrajectoryFrame> =
		TrajectoryRolloutEngine.rollout(from, profile, environment, InputTape(inputs), inputs.size).frames

	private fun braked(anchor: ValueAnchor) = Solution(anchor, simulate(anchor.state, List(40) { idle }))

	private fun publishRunning(): Pair<ValueAnchor, MotionPlanResult.Success> {
		val committed = extend(root, List(executed) { sprint })
		val solution = braked(committed)
		val plan = assertIs<MotionPlanResult.Success>(certifier.certify(solution))
		publications.record(committed, extend(committed, solution.tailFrames.map { it.input }), plan)
		return committed to plan
	}

	private fun dropStartChunk() {
		environment.removeSections(LongArrayList.of(ChunkSectionPos.asLong(0, 6, 0)))
		certifier.forget(emptySet(), setOf(PathingChunk(0, 0)), executed)
	}

	@Test
	fun `a block change the tape reads but never touches replays unchanged`() {
		val (_, running) = publishRunning()
		val key = ChunkSectionPos.asLong(1, 6, 0)
		val section = checkNotNull(environment.sectionAt(key))
		environment.install(key, section.with(20, 101, 2, SnapshotBlockPhysics.of(VoxelShapes.fullCube())))
		assertTrue(running.plan.replaysUnchanged(environment, 30, running.plan.frames.size), "a block beside the path leaves the tape exact")
		environment.install(key, section.with(26, 100, 0, SnapshotBlockPhysics.of(VoxelShapes.fullCube())))
		assertFalse(running.plan.replaysUnchanged(environment, 30, running.plan.frames.size), "a wall across the path compromises it")
	}

	@Test
	fun `a continuation certifies after the terrain under executed frames is gone`() {
		val (committed, running) = publishRunning()
		dropStartChunk()
		val continued = assertIs<MotionPlanResult.Success>(certifier.certify(braked(extend(committed, List(60) { sprint })))).plan
		assertEquals(running.plan.frames.subList(0, executed), continued.frames.subList(0, executed))
	}

	@Test
	fun `the running tape supplies executed frames when the last certified branch forked before the cursor`() {
		val (committed, running) = publishRunning()
		assertIs<MotionPlanResult.Success>(certifier.certify(braked(extend(extend(root, List(40) { sprint }), List(60) { walk }))))
		dropStartChunk()
		val continued = assertIs<MotionPlanResult.Success>(certifier.certify(braked(extend(committed, List(60) { sprint })))).plan
		assertEquals(running.plan.frames.subList(0, executed), continued.frames.subList(0, executed))
	}
}
