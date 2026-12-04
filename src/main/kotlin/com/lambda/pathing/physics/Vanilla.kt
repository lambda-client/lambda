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

import net.minecraft.block.BedBlock
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.block.BubbleColumnBlock
import net.minecraft.block.LadderBlock
import net.minecraft.block.PointedDripstoneBlock
import net.minecraft.block.TrapdoorBlock
import net.minecraft.block.enums.Thickness
import net.minecraft.fluid.FlowableFluid
import net.minecraft.fluid.FluidState
import net.minecraft.registry.tag.BlockTags
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import net.minecraft.world.BlockView

object Vanilla {
	const val TICKS_PER_SECOND = 20

	const val BLOCK_REACH = 4.5

	const val SAFE_FALL_DISTANCE = 3.0

	const val UNSAFE_FALL_EPSILON = 1.0E-6

	const val CHUNK_FILTER_EDGE_MARGIN = 2

	const val CHUNK_MAP_MARGIN = 3

	const val PRESSURE_PLATE_HALF_WIDTH = 0.4375

	const val PRESSURE_PLATE_HEIGHT = 0.25

	const val AIRBORNE_WATER_EFFICIENCY = 0.5F

	const val HEALTH_PER_HEART = 2.0

	const val MAX_AIR = 300

	const val AIR_REFILL_PER_TICK = 4

	const val GRAVITY = 0.08
	const val SLOW_FALLING_MAX_GRAVITY = 0.01
	const val VERTICAL_DRAG = 0.98F
	const val HORIZONTAL_DRAG = 0.91F
	const val DEFAULT_SLIPPERINESS = 0.6F
	const val SLIME_SLIPPERINESS = 0.8F
	const val INPUT_DAMPING = 0.98F
	const val GROUND_ACCELERATION_SCALE = 0.21600002F
	const val AIR_ACCELERATION = 0.02F
	const val SPRINT_AIR_ACCELERATION = 0.025999999F
	const val USING_ITEM_SPEED_FACTOR = 0.2F
	const val MIN_INPUT_LENGTH_SQUARED = 1.0E-7
	const val FORWARD_INPUT_EPSILON = 1.0E-5F
	const val MIN_INPUT_LENGTH = 1.0E-4F

	const val MOVEMENT_SPEED = 0.1F
	const val SPRINT_SPEED_MODIFIER = 0.3F
	const val SPRINT_SPEED_MULTIPLIER = 1.0 + SPRINT_SPEED_MODIFIER
	const val SNEAKING_SPEED = 0.3
	const val SPRINT_WINDOW_TICKS = 7
	const val STEP_HEIGHT = 0.6F

	const val JUMP_STRENGTH = 0.42F
	const val MIN_JUMP_VELOCITY = 1.0E-5F
	const val SPRINT_JUMP_BOOST = 0.2
	const val JUMP_COOLDOWN_TICKS = 10
	const val PUSH_SPEED = 0.05F.toDouble()
	const val PUSH_MIN_DISTANCE = 0.01F.toDouble()

	const val MIN_PLAYER_HORIZONTAL_SPEED_SQUARED = 9.0E-6
	const val MIN_VERTICAL_SPEED = 0.003

	const val CLIMB_SPEED_CAP = 0.15F
	const val CLIMB_RISE_SPEED = 0.2

	const val VELOCITY_AFFECTING_POS_OFFSET = 0.500001F
	const val LANDING_POS_OFFSET = 0.2F
	const val MIN_POS_OFFSET = 1.0E-5F
	const val SUPPORTING_BLOCK_PROBE_DEPTH = 1.0E-6

	const val COLLISION_EPSILON = 1.0E-7
	const val MIN_MOVEMENT_SQUARED = 1.0E-7
	const val STEP_PROBE_DEPTH = 1.0E-5F
	const val LEDGE_CLIP_STEP = 0.05
	const val SOFT_COLLISION_MIN_SQUARED = 1.0E-5F
	const val SOFT_COLLISION_MAX_ANGLE = 0.13962634F

	const val SLIME_BOUNCE_FACTOR = 1.0
	const val BED_BOUNCE_FACTOR = 0.66F
	const val SLIME_STEP_MAX_VERTICAL_SPEED = 0.1
	const val SLIME_STEP_DRAG = 0.4
	const val SLIME_STEP_DRAG_PER_VERTICAL_SPEED = 0.2

	const val PLAYER_WIDTH = 0.6F
	const val PLAYER_HALF_WIDTH = PLAYER_WIDTH / 2.0F
	const val PLAYER_HEIGHT = 1.8F
	const val CROUCH_HEIGHT = 1.5F
	const val SWIMMING_HEIGHT = 0.6F
	const val STANDING_EYE_HEIGHT = 1.62F
	const val CROUCHING_EYE_HEIGHT = 1.27F
	const val SWIMMING_EYE_HEIGHT = 0.4F

	const val SWIM_HEIGHT = 0.4
	const val STILL_WATER_HEIGHT = 8F / 9F
	const val FULL_WATER_HEIGHT = 1.0F
	const val WATER_DRAG = 0.8F
	const val SPRINT_WATER_DRAG = 0.9F
	const val DEPTH_STRIDER_WATER_DRAG = 0.54600006F
	const val DOLPHINS_GRACE_WATER_DRAG = 0.96F
	const val WATER_VERTICAL_DRAG = 0.8F
	const val WATER_ACCELERATION = 0.02F
	const val WATER_GRAVITY_DIVISOR = 16.0
	const val WATER_SINK_SNAP = 0.005
	const val WATER_SINK_SNAP_WINDOW = 0.003
	const val WATER_SINK_SNAP_SPEED = -0.003
	const val WATER_PUSH_SPEED = 0.014
	const val WATER_MIN_PUSH = 0.0045000000000000005
	const val WATER_MIN_PUSH_SPEED = 0.003
	const val SHALLOW_PUSH_DEPTH = 0.4
	const val FLUID_BOX_CONTRACTION = 0.001
	const val SWIM_UP_SPEED = 0.04F
	const val WATER_SINK_SPEED = 0.04F
	const val WATER_EXIT_CLEARANCE = 0.6F
	const val WATER_EXIT_SPEED = 0.3F
	const val WATER_CLIMB_SPEED = 0.2
	const val SWIM_STEER = 0.06
	const val SWIM_STEER_DIVING = 0.085
	const val SWIM_DIVING_LOOK = -0.2
	const val POSE_CLEARANCE = 1.0E-7

	const val BUBBLE_LIFT = 0.06
	const val BUBBLE_LIFT_MAX = 0.7
	const val BUBBLE_DRAG = 0.03
	const val BUBBLE_DRAG_MAX = 0.3
	const val BUBBLE_SURFACE_LIFT = 0.1
	const val BUBBLE_SURFACE_LIFT_MAX = 1.8
	const val BUBBLE_SURFACE_DRAG_MAX = 0.9
	const val BUBBLE_CONTRACTION = 1.0E-5F
	const val BLOCK_SWEEP_STILL_SQUARED = 1.0E-5F * 1.0E-5F
	const val BLOCK_SWEEP_LONG = 0.9999900000002526

	const val HONEY_SLIDE_TOP = 0.9375

	const val HONEY_SIDE_REACH = 0.4375

	const val HONEY_SLIDE_VELOCITY = -0.05

	const val HONEY_SLIDE_ONSET = -0.08

	const val HONEY_SLIDE_BRAKE = -0.13

	const val HONEY_SLIDE_EPSILON = 1.0E-7

	const val HONEY_GRAVITY = 0.08

	const val HONEY_DRAG = 0.98F
}

internal fun FluidState.flow(world: BlockView, pos: BlockPos): Vec3d {
	if (!get(FlowableFluid.FALLING)) {
		val beside = BlockPos.Mutable()
		if (Direction.Type.HORIZONTAL.all { world.getFluidState(beside.set(pos, it)) === this }) return Vec3d.ZERO
	}
	return getVelocity(world, pos)
}

internal fun BlockState.climbable(world: BlockView, pos: BlockPos): Boolean = isIn(BlockTags.CLIMBABLE) || isLadderHatch() &&
	world.getBlockState(pos.down()).let { below -> below.isOf(Blocks.LADDER) && below.get(LadderBlock.FACING) == get(TrapdoorBlock.FACING) }

internal fun BlockState.isLadderHatch(): Boolean = block is TrapdoorBlock && get(TrapdoorBlock.OPEN)

internal fun BlockState.bounceFactor(): Double = when {
	isOf(Blocks.SLIME_BLOCK) -> Vanilla.SLIME_BOUNCE_FACTOR
	block is BedBlock -> Vanilla.BED_BOUNCE_FACTOR.toDouble()
	else -> 0.0
}

internal fun BlockState.bubbles(): BubbleColumn? = when {
	!isOf(Blocks.BUBBLE_COLUMN) -> null
	get(BubbleColumnBlock.DRAG) -> BubbleColumn.DRAG
	else -> BubbleColumn.LIFT
}

internal fun BlockState.fallRule(): FallRule = when {
	isOf(Blocks.HAY_BLOCK) || isOf(Blocks.HONEY_BLOCK) -> FallRule.HAY
	block is BedBlock -> FallRule.BED
	isOf(Blocks.SLIME_BLOCK) -> FallRule.NONE
	isOf(Blocks.FARMLAND) -> FallRule.FARMLAND
	isOf(Blocks.POINTED_DRIPSTONE) && get(PointedDripstoneBlock.VERTICAL_DIRECTION) == Direction.UP &&
			get(PointedDripstoneBlock.THICKNESS) == Thickness.TIP -> FallRule.STALAGMITE
	else -> FallRule.NORMAL
}
