package com.lambda.pathing.coarse

import com.lambda.pathing.coarse.edges.CoarseEdgeCache
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.fixtures.ProbeScenarios.moveLibrary
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import minecraft.MinecraftBootstrap
import net.minecraft.util.math.ChunkSectionPos
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertTrue

class NoSprintCoarseTest {
	private val origin = Stance(0, 64, 0)

	private val floor: SnapshotSimulationEnvironment by lazy {
		MinecraftBootstrap.ensure()
		val builders = HashMap<Long, ImmutableSnapshotSection.Builder>()
		for (x in -24..24) for (z in -24..24) {
			builders.getOrPut(ChunkSectionPos.asLong(x shr 4, 63 shr 4, z shr 4)) { ImmutableSnapshotSection.Builder() }.set(x, 63, z, SnapshotBlockPhysics.FULL_CUBE)
		}
		SnapshotSimulationEnvironment(SimulationSnapshotBounds(-64, 0, -64, 63, 127, 63), builders.mapValues { it.value.build() }, SnapshotBlockPhysics.AIR)
	}

	private fun levelReach(sprint: Boolean): Double =
		CoarseEdgeCache(floor, moveLibrary(SimpleMoveOptions(allowSprint = sprint))).edgesFrom(origin)
			.filter { it.to.y == origin.y }.maxOf { hypot((it.to.x - origin.x).toDouble(), (it.to.z - origin.z).toDouble()) }

	private fun walkCost(sprint: Boolean): Double =
		CoarseEdgeCache(floor, moveLibrary(SimpleMoveOptions(allowSprint = sprint))).edgesFrom(origin)
			.filter { it.movement == MovementId.WALK && it.to == origin.offset(1, 0, 0) }.minOf { it.lowerBoundTicks }

	@Test
	fun `without sprint the coarse graph offers no jump longer than a walking jump reaches`() {
		val walking = levelReach(sprint = false)
		val sprinting = levelReach(sprint = true)
		assertTrue(walking <= 4.25, "walking reach $walking")
		assertTrue(sprinting > 5.0, "sprinting reach $sprinting")
	}

	@Test
	fun `without sprint walking is priced at walking speed`() {
		val ratio = walkCost(sprint = false) / walkCost(sprint = true)
		assertTrue(ratio in 1.25..1.35, "a block costs $ratio times as long without sprint")
	}
}
