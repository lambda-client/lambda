/*
 * Copyright 2026 Lambda
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.lambda.pathing.movement.launch

import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.CoarseVoxelView
import net.minecraft.util.shape.VoxelShape
import net.minecraft.util.shape.VoxelShapes
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Phase 1 mask-fidelity gates (C1): the swept player box against *real* captured
 * shapes. Full cubes are the easy case; the exit gate is slabs, fences, and stairs --
 * partial shapes the boolean trait mask could only round to passable or blocked.
 */
class JumpArcProbeTest {
    @Test
    fun `an open flat span-4 jump is reachable with a sprint hint`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(4, 0, 0)

        val result = assertNotNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 4, 0, riseHeight = 0.0),
            "an open span-4 flat jump must be proposed",
        )
        assertTrue(result.solution.sprint, "span 4 is beyond any walking reach; the hint must say sprint")
        assertTrue(result.reads().isNotEmpty(), "the sweep must publish its shape reads")
    }

    /**
     * A block over the middle of a long jump, its underside a little below the free apex head.
     * The head stays under it until the body is beneath it, then meets it and the climb stops:
     * a head bonk that trims the arc, which still lands. What must never be proposed is the
     * free arc that would carry the head into the block.
     */
    @Test
    fun `a full block at the apex head is bonked, not flown through`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(4, 0, 0)
        world.fullCube(2, 4, 0)

        val result = assertNotNull(JumpArcProbe.probe(world, Stance(0, 1, 0), 4, 0, riseHeight = 0.0), "the bonked arc still lands")
        assertHeadStaysBelow(4.0, result.solution)
    }

    @Test
    fun `a bottom slab at apex head height is bonked like a full block`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(4, 0, 0)
        world.shape(2, 4, 0, VoxelShapes.cuboid(0.0, 0.0, 0.0, 1.0, 0.5, 1.0))

        val result = assertNotNull(JumpArcProbe.probe(world, Stance(0, 1, 0), 4, 0, riseHeight = 0.0), "the bonked arc still lands")
        assertHeadStaysBelow(4.0, result.solution)
    }

    @Test
    fun `a top slab over the gap is bonked below its underside`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(2, 0, 0)
        world.shape(1, 3, 0, VoxelShapes.cuboid(0.0, 0.5, 0.0, 1.0, 1.0, 1.0))

        val result = assertNotNull(JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 0, riseHeight = 0.0), "the bonked arc still lands")
        assertHeadStaysBelow(3.5, result.solution)
    }

    /**
     * A ceiling two blocks up over the landing only. The low arc it would allow is never flown:
     * nothing stops the climb at take-off, so the head rises past the ceiling's underside before
     * the body gets beneath it and runs into its side.
     */
    @Test
    fun `a ceiling the head reaches from the side blocks the arc`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(2, 0, 0)
        world.fullCube(2, 3, 0)

        assertNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 0, riseHeight = 0.0),
            "a jump bonking a ceiling it is not yet under must not be proposed",
        )
    }

    @Test
    fun `a fence on the mid column blocks the low crossing`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(2, 0, 0)
        // A fence's collision shape is 1.5 tall; a jump's feet only reach ~1.25.
        world.shape(1, 1, 0, VoxelShapes.cuboid(0.375, 0.0, 0.375, 0.625, 1.5, 0.625))

        assertNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 0, riseHeight = 0.0),
            "a fence is taller than any jump arc; the crossing must be blocked",
        )
    }

    @Test
    fun `the same mid column with plain air is reachable`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(2, 0, 0)

        assertNotNull(JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 0, riseHeight = 0.0))
    }

    @Test
    fun `a rising span-2 jump onto a one-block-higher landing is reachable`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(2, 1, 0)

        assertNotNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 0, riseHeight = 1.0),
            "the measured reach admits a span-2 rise-1 jump; deleting it starved the field topology",
        )
    }

    @Test
    fun `a borderline span-4 rise-1 jump stays proposed -- permissiveness is the contract`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(4, 1, 0)

        // Sprint rise-1 reach is ~3.79 + 0.4 launch depth against a 4.0-block landing
        // with pad tolerance: inside the permissive band. A false positive costs one
        // M6 reroute; deleting it would starve topology forever (C1).
        assertNotNull(JumpArcProbe.probe(world, Stance(0, 1, 0), 4, 0, riseHeight = 1.0))
    }

    @Test
    fun `a jump beyond every measured reach is refused by arithmetic alone`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(6, 0, 0)

        assertNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 6, 0, riseHeight = 0.0),
            "sprint flat reach is ~4.5 + 0.4 depth; six blocks is not reachable by any family",
        )
    }

    @Test
    fun `a diagonal span-2 jump sweeps the flanking corner columns`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(2, 0, 2)
        // A wall beside the diagonal line: the swept body must catch it even though
        // no stance column is blocked.
        for (y in 1..3) world.fullCube(2, y, 1)
        for (y in 1..3) world.fullCube(1, y, 2)

        assertNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 2, riseHeight = 0.0),
            "walls flanking the diagonal chord must block the arc",
        )
    }

    @Test
    fun `an uncaptured cell on the arc fails closed`() {
        val world = ShapeWorld(unknownIsNull = true)
        world.fullCube(0, 0, 0)
        world.fullCube(2, 0, 0)

        assertNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 0, riseHeight = 0.0),
            "a view without shapes must propose no jumps rather than guess",
        )
    }

    /**
     * A pane arm protruding halfway into the corridor: the centre line is blocked,
     * but the solver's lateral slack holds a parallel line that sweeps clear -- the
     * jump must be offered with that line's [LaunchSolution.lateralOffset] recorded,
     * so the air steering can fly around the pane.
     */
    @Test
    fun `a partial shape half in the corridor is dodged with a lateral offset`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(4, 0, 0)
        // Reaches z=0.35: blocks the centre-line core (z 0.3..0.7) but leaves the
        // full-width body (z 0.4..1.0 at the +0.2 dodge) clear with margin.
        val paneArm = VoxelShapes.cuboid(0.0, 0.0, 0.0, 1.0, 1.0, 0.35)
        world.shape(2, 2, 0, paneArm)
        world.shape(2, 3, 0, paneArm)

        val result = assertNotNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 4, 0, riseHeight = 0.0),
            "a pane half in the corridor must be dodgeable within the lateral slack",
        )
        assertTrue(
            result.solution.lateralOffset > 0.0,
            "the dodge must shift away from the pane, got ${result.solution.lateralOffset}",
        )
    }

    @Test
    fun `a partial shape spanning the whole corridor still blocks the jump`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(4, 0, 0)
        val fullPane = VoxelShapes.cuboid(0.45, 0.0, 0.0, 0.55, 1.0, 1.0)
        world.shape(2, 2, 0, fullPane)
        world.shape(2, 3, 0, fullPane)

        assertNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 4, 0, riseHeight = 0.0),
            "no lateral offset clears a pane crossing the full corridor width",
        )
    }

    @Test
    fun `a full block clipping the corner of a diagonal jump is passed with a bend`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(2, 0, 2)
        world.fullCube(1, 1, 0)
        world.fullCube(1, 2, 0)

        val result = assertNotNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 2, riseHeight = 0.0),
            "a block beside the diagonal line must be flown around, not refused",
        )
        val via = assertNotNull(result.solution.via, "the clipped line must be replaced by a bend")
        assertTrue(via.z > via.x, "the bend must pass on the open side, got $via")
    }

    @Test
    fun `a diagonal jump whose landing has a higher block on its line aims beside it`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(3, 1, -3)
        world.fullCube(2, 2, -3)

        val solution = assertNotNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 3, -3, riseHeight = 1.0),
            "the landing is reachable on a line aimed past the block's corner",
        ).solution
        assertNull(solution.via, "a straight line aimed beside the corner needs no bend")
        assertTrue(solution.lateralOffset > 0.0, "the aim must move away from the block, got ${solution.lateralOffset}")
    }

    @Test
    fun `a full block centred on the jump line still blocks it`() {
        val world = ShapeWorld()
        world.fullCube(0, 0, 0)
        world.fullCube(2, 0, 0)
        world.fullCube(1, 1, 0)
        world.fullCube(1, 2, 0)
        world.fullCube(1, 3, 0)

        assertNull(
            JumpArcProbe.probe(world, Stance(0, 1, 0), 2, 0, riseHeight = 0.0),
            "a wall across the whole line has no corner to bend around",
        )
    }

    private fun assertHeadStaysBelow(underside: Double, solution: LaunchSolution) {
        val head = 1.0 + solution.arc.apex + Vanilla.PLAYER_HEIGHT
        assertTrue(head <= underside, "the head must stay below the underside at $underside, reached $head")
    }

    /** Minimal shape-carrying view: air everywhere except the placed shapes. */
    private class ShapeWorld(private val unknownIsNull: Boolean = false) : CoarseVoxelView {
        private val shapes = HashMap<VoxelPos, VoxelShape>()

        fun fullCube(x: Int, y: Int, z: Int) {
            shapes[VoxelPos(x, y, z)] = VoxelShapes.fullCube()
        }

        fun shape(x: Int, y: Int, z: Int, shape: VoxelShape) {
            shapes[VoxelPos(x, y, z)] = shape
        }

        override fun voxel(x: Int, y: Int, z: Int): CoarseVoxel =
            if (shapes.containsKey(VoxelPos(x, y, z))) CoarseVoxel.FULL_BLOCK else CoarseVoxel.AIR

        override fun collisionShape(x: Int, y: Int, z: Int): VoxelShape? =
            shapes[VoxelPos(x, y, z)] ?: if (unknownIsNull) null else VoxelShapes.empty()
    }
}
