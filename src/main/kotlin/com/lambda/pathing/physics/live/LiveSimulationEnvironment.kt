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

package com.lambda.pathing.physics.live

import com.lambda.pathing.physics.FallRule
import com.lambda.pathing.physics.SimulationEnvironment
import com.lambda.pathing.physics.WaterPhysics
import com.lambda.pathing.physics.bounceFactor
import com.lambda.pathing.physics.bubbles
import com.lambda.pathing.physics.climbable
import com.lambda.pathing.physics.closestSupportingBlock
import com.lambda.pathing.physics.fallRule
import com.lambda.pathing.physics.flow
import com.lambda.util.BlockUtils.isFenceLike
import net.minecraft.block.Blocks
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.registry.tag.FluidTags
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import net.minecraft.world.World
import com.lambda.pathing.physics.EntityBodies
import net.minecraft.client.world.ClientWorld

class LiveSimulationEnvironment(
	private val world: World,
	private val player: ClientPlayerEntity,
) : SimulationEnvironment {
	override val entityBodies: EntityBodies = (world as? ClientWorld)?.let { entityBodiesAround(it, player) } ?: EntityBodies.NONE

	override fun slipperiness(pos: BlockPos): Double =
		world.getBlockState(pos).block.slipperiness.toDouble()

	override fun velocityMultiplier(pos: BlockPos): Double =
		world.getBlockState(pos).block.velocityMultiplier.toDouble()

	override fun jumpVelocityMultiplier(pos: BlockPos): Double =
		world.getBlockState(pos).block.jumpVelocityMultiplier.toDouble()

	override fun adjustMovementForCollisions(
		movement: Vec3d,
		boundingBox: Box,
		onGround: Boolean,
		stepHeight: Double,
	): Vec3d {
		val prevBox = player.boundingBox
		val prevOnGround = player.isOnGround
		player.boundingBox = boundingBox
		player.isOnGround = onGround
		return try {
			player.adjustMovementForCollisions(movement)
		} finally {
			player.boundingBox = prevBox
			player.isOnGround = prevOnGround
		}
	}

	override fun findSupportingBlockPos(box: Box, entityPos: Vec3d): BlockPos? =
		closestSupportingBlock(box, entityPos) { pos ->
			val shape = world.getBlockState(pos).getCollisionShape(world, pos)
			!shape.isEmpty && shape.offset(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
				.boundingBoxes
				.any { it.intersects(box) }
		}

	override fun isSpaceEmpty(box: Box): Boolean = world.isSpaceEmpty(player, box)

	override fun isFenceLike(pos: BlockPos): Boolean = world.getBlockState(pos).isFenceLike()

	override fun isClimbable(pos: BlockPos): Boolean = world.getBlockState(pos).climbable(world, pos)

	override fun bounceFactor(pos: BlockPos): Double = world.getBlockState(pos).bounceFactor()

	override fun dampensSteppingSpeed(pos: BlockPos): Boolean =
		world.getBlockState(pos).isOf(Blocks.SLIME_BLOCK)

	override fun honey(pos: BlockPos): Boolean = world.getBlockState(pos).isOf(Blocks.HONEY_BLOCK)

	override fun hotFloor(pos: BlockPos): Boolean = world.getBlockState(pos).isOf(Blocks.MAGMA_BLOCK)

	override fun fallRule(pos: BlockPos): FallRule = world.getBlockState(pos).fallRule()

	override fun water(pos: BlockPos): WaterPhysics? = world.getFluidState(pos).takeIf { it.isIn(FluidTags.WATER) }?.let {
		WaterPhysics(it.getHeight(world, pos), it.flow(world, pos), world.getBlockState(pos).bubbles())
	}

	override fun containsFluid(box: Box): Boolean = world.containsFluid(box)
}
