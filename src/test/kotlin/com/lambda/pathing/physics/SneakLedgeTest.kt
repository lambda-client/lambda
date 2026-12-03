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

package com.lambda.pathing.physics

import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.water
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Vanilla's sneak ledge clip, in a worker simulation.
 *
 * This used to be unavailable off the client thread: the probe needed a live entity, so a
 * planning simulation answered "no ledge anywhere" and quietly let a sneaking body walk off
 * a block the real client stops dead on. Anything a control program did with sneak would
 * therefore have certified against physics the client does not have.
 */
class SneakLedgeTest {
    @Test
    fun `a sneaking body stops at the lip instead of walking off`() {
        val walked = runToEdge(sneak = false)
        val sneaked = runToEdge(sneak = true)

        assertTrue(
            walked.y < DECK_Y - 0.5,
            "the control run must actually leave the deck, but ended at $walked",
        )
        assertTrue(
            sneaked.y >= DECK_Y - 1.0E-6,
            "a sneaking body must stay on the deck, but ended at $sneaked",
        )
        // Vanilla clips when the box would have *nothing* under it, not when the centre
        // passes the face -- which is why a sneaking player's toes hang over the edge. So
        // the bound is the last position that still overlaps the deck at all.
        assertTrue(
            sneaked.x < DECK_EDGE_X + BODY_HALF_WIDTH,
            "a sneaking body must stay overlapping the deck, but reached x = ${sneaked.x}",
        )
        assertTrue(
            sneaked.x > DECK_EDGE_X - BODY_HALF_WIDTH,
            "the clip must let the body reach the lip, not stop it short at ${sneaked.x}",
        )
    }

    @Test
    fun `a sneaking body sinking onto a submerged lip is clipped before it lands`() {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        for (x in -4..12) for (z in -2..2) {
            blocks[BlockPos(x, 54, z)] = SnapshotBlockPhysics.FULL_CUBE
            for (y in 55..66) blocks[BlockPos(x, y, z)] = if (x <= 3 && y == 62) SnapshotBlockPhysics.FULL_CUBE else SnapshotBlockPhysics.water(1.0f)
        }
        val simulator = MovementSimulator(
            profile = PROFILE,
            environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-10, -64, -8, 40, 80, 8), blocks),
            initialState = MovementSimulationState.synthetic(
                profile = PROFILE,
                position = Vec3d(DECK_EDGE_X, DECK_Y + 0.45, 0.5),
                rotation = FACING_EAST,
                onGround = false,
            ).copy(velocity = Vec3d(0.15, 0.0, 0.0)),
        )
        repeat(TICKS) {
            simulator.tickMovement(MovementSimulationInput(forward = 1.0, sneak = true, rotation = FACING_EAST))
        }
        val position = simulator.state.position
        assertTrue(position.y >= DECK_Y - 1.0E-6, "a sneaking body must settle on the submerged deck, but ended at $position")
        assertTrue(position.x < DECK_EDGE_X + BODY_HALF_WIDTH, "a sneaking body must stay overlapping the deck, but reached x = ${position.x}")
    }

    /** Walks east off a deck that ends at x = 4, with or without sneak held. */
    private fun runToEdge(sneak: Boolean): Vec3d {
        val blocks = HashMap<BlockPos, SnapshotBlockPhysics>()
        for (x in -4..3) for (z in -2..2) blocks[BlockPos(x, 62, z)] = SnapshotBlockPhysics.FULL_CUBE
        val environment = SnapshotSimulationEnvironment.synthetic(
	        SimulationSnapshotBounds(-10, -64, -8, 40, 80, 8), blocks,
        )
        val simulator = MovementSimulator(
	        profile = PROFILE,
	        environment = environment,
	        initialState = MovementSimulationState.synthetic(
		        profile = PROFILE,
		        position = Vec3d(0.5, DECK_Y, 0.5),
		        rotation = FACING_EAST,
		        onGround = true,
	        ),
        )

        repeat(TICKS) {
            simulator.tickMovement(
	            MovementSimulationInput(forward = 1.0, sneak = sneak, rotation = FACING_EAST),
            )
        }
        return simulator.state.position
    }

    private companion object {
        const val DECK_Y = 63.0

        /** The deck's last block is x = 3, so its face is at x = 4. */
        const val DECK_EDGE_X = 4.0

        const val BODY_HALF_WIDTH = 0.3

        const val TICKS = 60

        val FACING_EAST = Rotation(-90.0, 0.0)

    }
}
