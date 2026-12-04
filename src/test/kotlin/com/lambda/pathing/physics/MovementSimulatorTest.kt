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

import com.lambda.interaction.manager.managers.rotating.MouseLook
import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.pathing.fixtures.ProbeScenarios.PROFILE
import com.lambda.pathing.fixtures.of
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.MathHelper
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShapes
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MovementSimulatorTest {
    @Test
    fun `a profile with a mouse look turns in whole counts that replay exactly`() {
        val look = MouseLook(MouseLook.factor(0.37))
        val initial = MovementSimulationState.synthetic(
            profile = PROFILE,
            position = Vec3d.ZERO,
            rotation = Rotation(17.3f, 4.1f),
            velocity = Vec3d(0.0, -0.0784, 0.0),
            onGround = true,
        )
        val simulator = MovementSimulator(PROFILE.copy(look = look), FlatGroundEnvironment, initial)
        var previous = initial.rotation
        for (target in listOf(Rotation(52.71, 4.1), Rotation(-140.2, 10.0), Rotation(-140.2, 10.0), Rotation(200.0, -3.3))) {
            val turned = simulator.tickMovement(MovementSimulationInput(forward = 1.0, rotation = target)).rotation
            val dx = look.countsX(Rotation.wrap(turned.yaw - previous.yaw))
            val dy = look.countsY(turned.pitch - previous.pitch)
            assertEquals(look.turn(previous, dx, dy), turned)
            assertTrue(look.reaches(turned, target), "turned to $turned for $target")
            previous = turned
        }
    }

    @Test
    fun `a fresh simulator replays an explicit input tape exactly`() {
        val initial = groundedState()
        val tape = buildList {
            repeat(5) { add(MovementSimulationInput(forward = 1.0)) }
            add(MovementSimulationInput(forward = 1.0, sprint = true, jump = true))
            repeat(10) { add(MovementSimulationInput(forward = 1.0, sprint = true)) }
            repeat(6) { add(MovementSimulationInput()) }
        }

        val first = simulator(initial).let { simulator -> tape.map { simulator.tickMovement(it) } }
        val replay = simulator(initial).let { simulator -> tape.map { simulator.tickMovement(it) } }

        first.zip(replay).forEachIndexed { index, (expected, actual) ->
            assertStateEquals(expected, actual, "frame $index")
        }
    }

    @Test
    fun `sneaking on slime skips its step slowdown`() {
        val slime = SnapshotBlockPhysics.of(VoxelShapes.fullCube(), bounceFactor = 1.0, dampensSteppingSpeed = true)
        val environment = SnapshotSimulationEnvironment.synthetic(
            SimulationSnapshotBounds(-8, -8, -8, 8, 8, 8),
            buildMap { for (x in -4..4) for (z in -4..4) put(BlockPos(x, -1, z), slime) },
        )
        fun speedAfterStep(sneaking: Boolean): Double {
            val initial = groundedState(sneaking).copy(position = Vec3d(0.5, 0.0, 0.5), velocity = Vec3d(0.0, -0.0784, 0.1))
            val simulator = MovementSimulator(profile = PROFILE, environment = environment, initialState = initial)
            return simulator.tickMovement(MovementSimulationInput(sneak = sneaking)).velocity.horizontalLength()
        }
        assertTrue(speedAfterStep(sneaking = true) > speedAfterStep(sneaking = false) * 1.5, "vanilla's slime slowdown skips a sneaking body")
    }

    @Test
    fun `jump sets vertical velocity instead of adding grounded fall velocity`() {
        val simulator = simulator(groundedState())

        val tick = simulator.tickMovement(MovementSimulationInput(jump = true))

        assertClose(0.42, tick.position.y, "launch position")
        assertClose((0.42 - 0.08) * 0.98, tick.velocity.y, "post-gravity launch velocity")
        assertTrue(tick.isJumping)
        assertTrue(!tick.onGround)
    }

    @Test
    fun `floor collision preserves grounded state and vanilla stored fall velocity`() {
        val simulator = simulator(groundedState())

        val state = simulator.tickMovement(MovementSimulationInput())

        assertClose(0.0, state.position.y, "grounded y")
        assertClose(-0.0784, state.velocity.y, "stored grounded velocity")
        assertTrue(state.onGround)
        assertTrue(state.verticalCollision)
    }

    @Test
    fun `player horizontal dead zone uses current vanilla threshold`() {
        val initial = groundedState().copy(
            velocity = Vec3d(0.01, -0.0784, 0.0),
        )

        val tick = simulator(initial).tickMovement(MovementSimulationInput())

        assertTrue(tick.position.x > 0.0, "0.01 horizontal velocity must not be discarded")
    }

    @Test
    fun `releasing jump clears its cooldown`() {
        val simulator = simulator(groundedState())
        simulator.tickMovement(MovementSimulationInput(jump = true))

        val state = simulator.tickMovement(MovementSimulationInput())

        assertEquals(0, state.jumpingCooldown)
        assertTrue(!state.isJumping)
    }

    @Test
    fun `sprint input starts sprinting and increases ordinary ground progress`() {
        val walking = simulator(groundedState())
            .tickMovement(MovementSimulationInput(forward = 1.0))
        val sprinting = simulator(groundedState())
            .tickMovement(MovementSimulationInput(forward = 1.0, sprint = true))

        assertTrue(sprinting.position.z > walking.position.z)
        assertClose(
            walking.position.z * Vanilla.SPRINT_SPEED_MULTIPLIER,
            sprinting.position.z,
            "sprint ground acceleration",
        )
    }

    /** Food at six or below, blindness or eating: vanilla neither starts nor keeps a sprint. */
    @Test
    fun `a body that cannot sprint keeps walking with the sprint key held`() {
        val simulator = MovementSimulator(PROFILE.copy(canSprint = false), FlatGroundEnvironment, groundedState())
        repeat(5) { assertTrue(!simulator.tickMovement(MovementSimulationInput(forward = 1.0, sprint = true)).isSprinting, "frame $it must not sprint") }
    }

    @Test
    fun `releasing sprint while holding forward preserves vanilla sprint state`() {
        val simulator = simulator(groundedState())
        simulator.tickMovement(MovementSimulationInput(forward = 1.0, sprint = true))

        val released = simulator.tickMovement(MovementSimulationInput(forward = 1.0))

        assertTrue(released.isSprinting)
    }

    @Test
    fun `releasing forward clears vanilla sprint state`() {
        val simulator = simulator(groundedState())
        simulator.tickMovement(MovementSimulationInput(forward = 1.0, sprint = true))

        val coast = simulator.tickMovement(MovementSimulationInput())

        assertTrue(!coast.isSprinting)
    }

    @Test
    fun `a glancing edge collision is soft and does not cancel sprint`() {
        val initial = MovementSimulationState.synthetic(
            profile = PROFILE,
            position = Vec3d(0.3001, 0.0, 0.5),
            rotation = Rotation(0.7, 0.0),
            velocity = Vec3d(0.0, -0.0784, 0.0),
            onGround = true,
        )
        val simulator = MovementSimulator(PROFILE, glancingWallEnvironment(), initial)
        val input = MovementSimulationInput(
	        forward = 1.0,
	        sprint = true,
	        rotation = Rotation(0.7, 0.0),
        )

        val collision = simulator.tickMovement(input)
        assertTrue(collision.horizontalCollision)
        assertTrue(collision.collidedSoftly)

        val retained = simulator.tickMovement(input)
        assertTrue(retained.isSprinting)
    }

    /**
     * Vanilla reads a block's velocity multiplier after the move, half a block under where the
     * feet ended up. Leaving soul sand by a jump, the second airborne tick ends more than half a
     * block above it, so that tick is no longer slowed; reading the block from where the tick
     * began slowed it once more, and the live player outran the certified plan.
     */
    @Test
    fun `soul sand stops slowing the body once its feet clear half a block above it`() {
        val soulSand = SnapshotBlockPhysics(VoxelShapes.cuboid(0.0, 0.0, 0.0, 1.0, 0.875, 1.0), velocityMultiplier = 0.4)
        val blocks = buildMap<BlockPos, SnapshotBlockPhysics> { for (x in -3..3) for (z in -3..12) put(BlockPos(x, -1, z), soulSand) }
        val environment = SnapshotSimulationEnvironment.synthetic(SimulationSnapshotBounds(-3, -3, -3, 3, 4, 12), blocks)
        val initial = MovementSimulationState.synthetic(
            profile = PROFILE,
            position = Vec3d(0.5, -0.125, 0.5),
            rotation = Rotation(0.0, 0.0),
            velocity = Vec3d(0.0, -0.0784, 0.0),
            onGround = true,
        )
        val simulator = MovementSimulator(PROFILE, environment, initial)
        repeat(6) { simulator.tickMovement(MovementSimulationInput(forward = 1.0, sprint = true)) }
        val launched = simulator.tickMovement(MovementSimulationInput(forward = 1.0, sprint = true, jump = true))
        val cleared = simulator.tickMovement(MovementSimulationInput(forward = 1.0, sprint = true))

        assertTrue(cleared.position.y - 0.5 > 0.0, "the feet end the tick more than half a block above the soul sand")
        assertTrue(
            cleared.velocity.horizontalLength() > 0.8 * launched.velocity.horizontalLength(),
            "air drag alone acts on that tick: ${launched.velocity.horizontalLength()} -> ${cleared.velocity.horizontalLength()}",
        )
    }

    @Test
    fun `current vanilla directional factor is applied to diagonal input`() {
        val cardinal = simulator(groundedState())
            .tickMovement(MovementSimulationInput(forward = 1.0))
        val diagonal = simulator(groundedState())
            .tickMovement(MovementSimulationInput(forward = 1.0, strafe = 1.0))

        assertTrue(
            diagonal.position.horizontalLength() > cardinal.position.horizontalLength(),
            "full diagonal input recovers magnitude 1 after cardinal input is damped to 0.98",
        )
    }

    @Test
    fun `sneak speed attribute is the complete multiplier`() {
        // Started already in the sneaking pose. Vanilla latches the pose before it takes
        // the tick's input, so the tick a body first presses sneak still moves at walking
        // speed -- measuring that tick would be measuring the lag, not the multiplier.
        val walking = simulator(groundedState())
            .tickMovement(MovementSimulationInput(forward = 1.0))
        val sneaking = simulator(groundedState(sneaking = true))
            .tickMovement(MovementSimulationInput(forward = 1.0, sneak = true))

        assertClose(
            walking.position.z * PROFILE.sneakSpeedModifier,
            sneaking.position.z,
            "sneak movement multiplier",
        )
    }

    /**
     * The crouch box, and the two bits of timing that make it match the client.
     *
     * This is the divergence a live descent failed on with every other number identical to
     * the last digit -- `Position(axis=box.maxY, expected=30.8, actual=30.5)`. The body was
     * moving correctly and simply was not the right height, because the simulator had no
     * pose at all.
     */
    @Test
    fun `the body takes the crouch box at the end of the tick it presses sneak`() {
        val sim = simulator(groundedState())
        assertClose(PROFILE.height, sim.state.boundingBox.lengthY, "a standing body starts standing")

        // Vanilla reads updatePose() off the live sneak key, not off the lagged pose, so
        // the box shrinks on the very tick the key goes down -- one tick before the speed
        // multiplier arrives.
        sim.tickMovement(MovementSimulationInput(forward = 1.0, sneak = true))
        assertClose(PROFILE.crouchHeight, sim.state.boundingBox.lengthY, "sneak tick ends crouched")

        sim.tickMovement(MovementSimulationInput(forward = 1.0, sneak = true))
        assertClose(PROFILE.crouchHeight, sim.state.boundingBox.lengthY, "still crouched while held")

        sim.tickMovement(MovementSimulationInput(forward = 1.0, sneak = false))
        assertClose(PROFILE.height, sim.state.boundingBox.lengthY, "releasing sneak stands back up")
    }

    /** The feet stay put: only the top of the box moves, or the body would sink. */
    @Test
    fun `crouching lowers the head and never the feet`() {
        val sim = simulator(groundedState())
        val standingFeet = sim.state.boundingBox.minY

        sim.tickMovement(MovementSimulationInput(sneak = true))
        val crouched = sim.state.boundingBox

        assertClose(standingFeet, crouched.minY, "the feet must not move")
        assertClose(standingFeet + PROFILE.crouchHeight, crouched.maxY, "the head comes down to the crouch height")
        assertClose(PROFILE.width, crouched.lengthX, "crouching does not change the width")
    }

    /**
     * A body cannot stand up into a ceiling -- and an environment that cannot answer the
     * question must not be the reason it stays down.
     *
     * [FlatGroundEnvironment] does not implement the space query, so it answers `null`.
     * Under a single boolean default that reads as "blocked", and a body that ever sneaked
     * would be stuck in a crouch for the rest of the tape.
     */
    @Test
    fun `an environment that cannot answer space queries still lets the body stand up`() {
        val sim = simulator(groundedState())
        sim.tickMovement(MovementSimulationInput(sneak = true))
        assertClose(PROFILE.crouchHeight, sim.state.boundingBox.lengthY, "crouched")

        sim.tickMovement(MovementSimulationInput(sneak = false))
        assertClose(PROFILE.height, sim.state.boundingBox.lengthY, "must not be trapped crouching")
    }

    private fun simulator(initial: MovementSimulationState) = MovementSimulator(
	    profile = PROFILE,
	    environment = FlatGroundEnvironment,
	    initialState = initial,
    )

    private fun groundedState(sneaking: Boolean = false) = MovementSimulationState.synthetic(
        profile = PROFILE,
        position = Vec3d.ZERO,
        rotation = Rotation(0.0, 0.0),
        velocity = Vec3d(0.0, -0.0784, 0.0),
        onGround = true,
        isSneaking = sneaking,
    )

    private fun glancingWallEnvironment(): SnapshotSimulationEnvironment {
        val blocks = buildMap {
            for (x in -3..3) for (z in -3..6) {
                put(BlockPos(x, -1, z), SnapshotBlockPhysics.FULL_CUBE)
            }
            for (z in -2..5) put(BlockPos(-1, 0, z), SnapshotBlockPhysics.FULL_CUBE)
        }
        return SnapshotSimulationEnvironment.synthetic(
	        SimulationSnapshotBounds(-3, -3, -3, 3, 4, 6),
            blocks,
        )
    }

    private fun assertStateEquals(
	    expected: MovementSimulationState,
	    actual: MovementSimulationState,
	    message: String,
    ) {
        assertVecEquals(expected.position, actual.position, "$message position")
        assertVecEquals(expected.velocity, actual.velocity, "$message velocity")
        assertEquals(expected.rotation, actual.rotation, "$message rotation")
        assertEquals(expected.onGround, actual.onGround, "$message onGround")
        assertEquals(expected.isJumping, actual.isJumping, "$message isJumping")
        assertEquals(expected.isSprinting, actual.isSprinting, "$message isSprinting")
        assertEquals(expected.isSneaking, actual.isSneaking, "$message isSneaking")
        assertEquals(expected.jumpingCooldown, actual.jumpingCooldown, "$message jumpingCooldown")
        assertEquals(expected.velocityAffectingPos, actual.velocityAffectingPos, "$message velocityAffectingPos")
        assertEquals(expected.horizontalCollision, actual.horizontalCollision, "$message horizontalCollision")
        assertEquals(expected.collidedSoftly, actual.collidedSoftly, "$message collidedSoftly")
        assertEquals(expected.verticalCollision, actual.verticalCollision, "$message verticalCollision")
        assertClose(expected.boundingBox.minX, actual.boundingBox.minX, "$message box minX")
        assertClose(expected.boundingBox.minY, actual.boundingBox.minY, "$message box minY")
        assertClose(expected.boundingBox.minZ, actual.boundingBox.minZ, "$message box minZ")
        assertClose(expected.boundingBox.maxX, actual.boundingBox.maxX, "$message box maxX")
        assertClose(expected.boundingBox.maxY, actual.boundingBox.maxY, "$message box maxY")
        assertClose(expected.boundingBox.maxZ, actual.boundingBox.maxZ, "$message box maxZ")
    }

    private fun assertVecEquals(expected: Vec3d, actual: Vec3d, message: String) {
        assertClose(expected.x, actual.x, "$message x")
        assertClose(expected.y, actual.y, "$message y")
        assertClose(expected.z, actual.z, "$message z")
    }

    private fun body(x: Double, z: Double, ticksFirst: Boolean) =
        EntityBodies(arrayOf(EntityBody(x, z, Box(x - 0.45, FLOOR_Y, z - 0.45, x + 0.45, FLOOR_Y + 1.4, z + 0.45), ticksFirst)))

    private class Crowded(private val bodies: EntityBodies) : SimulationEnvironment by FlatGroundEnvironment {
        override val entityBodies: EntityBodies get() = bodies
    }

    @Test
    fun `an overlapping entity that ticks after the player pushes with vanilla's impulse once the move is done`() {
        val initial = groundedState()
        val at = initial.position
        val pushed = MovementSimulator(PROFILE, Crowded(body(at.x + 0.5, at.z, ticksFirst = false)), initial).tickMovement(MovementSimulationInput())
        assertClose(at.x, pushed.position.x, "the push must not move the body in the tick it arrives")
        assertClose(-(0.5 / sqrt(0.5)) * 0.05F, pushed.velocity.x, "impulse away from the entity")
        assertClose(0.0, pushed.velocity.z, "no impulse across")
    }

    @Test
    fun `an overlapping entity that ticks before the player pushes before the move`() {
        val initial = groundedState()
        val at = initial.position
        val pushed = MovementSimulator(PROFILE, Crowded(body(at.x + 0.5, at.z, ticksFirst = true)), initial).tickMovement(MovementSimulationInput())
        val impulse = -(0.5 / sqrt(0.5)) * 0.05F
        assertClose(at.x + impulse, pushed.position.x, "the body moves by the impulse in the same tick")
    }

    @Test
    fun `an entity beside the body leaves it alone`() {
        val initial = groundedState()
        val at = initial.position
        val still = MovementSimulator(PROFILE, Crowded(body(at.x + 2.0, at.z, ticksFirst = false)), initial).tickMovement(MovementSimulationInput())
        assertStateEquals(simulator(initial).tickMovement(MovementSimulationInput()), still, "no contact")
    }

    @Test
    fun `a walk goes through a standing entity and only loses time`() {
        val initial = groundedState()
        val at = initial.position
        val input = MovementSimulationInput(forward = 1.0, rotation = Rotation(0.0, 0.0))
        fun reach(environment: SimulationEnvironment): Int {
            val simulator = MovementSimulator(PROFILE, environment, initial)
            for (tick in 1..200) if (simulator.tickMovement(input).position.z >= at.z + 4.0) return tick
            return Int.MAX_VALUE
        }
        val free = reach(FlatGroundEnvironment)
        val through = reach(Crowded(body(at.x, at.z + 2.0, ticksFirst = false)))
        assertTrue(through in (free + 1)..(free + 10), "a mob in the way costs a few ticks, not the way: $free free, $through through")
    }

    private fun assertClose(expected: Double, actual: Double, message: String) {
        assertTrue(abs(expected - actual) <= EPSILON, "$message: expected <$expected>, actual <$actual>")
    }

    private object FlatGroundEnvironment : SimulationEnvironment {
        override fun slipperiness(pos: BlockPos) = 0.6
        override fun velocityMultiplier(pos: BlockPos) = 1.0
        override fun jumpVelocityMultiplier(pos: BlockPos) = 1.0

        override fun adjustMovementForCollisions(
            movement: Vec3d,
            boundingBox: Box,
            onGround: Boolean,
            stepHeight: Double,
        ): Vec3d {
            val adjustedY = if (boundingBox.minY + movement.y < FLOOR_Y) {
                FLOOR_Y - boundingBox.minY
            } else {
                movement.y
            }
            return Vec3d(movement.x, adjustedY, movement.z)
        }

        /** An infinite floor at [FLOOR_Y]: whatever column the feet are over supports them. */
        override fun findSupportingBlockPos(box: Box, entityPos: Vec3d): BlockPos? =
            if (box.minY <= FLOOR_Y) {
                BlockPos(MathHelper.floor(entityPos.x), MathHelper.floor(FLOOR_Y) - 1, MathHelper.floor(entityPos.z))
            } else {
                null
            }

        override fun isFenceLike(pos: BlockPos) = false

        override fun isSpaceEmpty(box: Box) = box.minY >= FLOOR_Y
    }

    private companion object {
        const val EPSILON = 1.0E-7
        const val FLOOR_Y = 0.0

    }
}
