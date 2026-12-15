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

package com.lambda.pathing.planning

import com.lambda.config.blocks.PathingConfig
import com.lambda.context.Automated
import com.lambda.interaction.manager.managers.rotating.MouseHand
import com.lambda.interaction.manager.managers.rotating.MouseLook
import com.lambda.pathing.coarse.Heading
import com.lambda.pathing.core.PlannerThreads
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.MotionConstraints
import com.lambda.pathing.movement.SimpleMoveOptions
import com.lambda.pathing.movement.families.neo.NeoMovement
import com.lambda.pathing.physics.Exhaustion
import com.lambda.pathing.physics.MovementSimulationState
import com.lambda.pathing.physics.PlayerPhysicsProfile
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.physics.fallLimits
import com.lambda.pathing.search.SearchConfig
import com.lambda.pathing.search.expansion.footprintStances
import com.lambda.pathing.search.expansion.stanceOf
import com.lambda.pathing.search.expansion.supportedStanceOf
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.util.FolderRegistry
import net.minecraft.block.enums.DoubleBlockHalf
import net.minecraft.client.MinecraftClient
import net.minecraft.client.network.ClientPlayerEntity
import net.minecraft.registry.tag.BlockTags
import net.minecraft.state.property.Properties
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import net.minecraft.world.Difficulty
import java.nio.file.Path
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

internal sealed interface PlanningPreparationResult {
	data class Ready(val preparation: PlanningPreparation) : PlanningPreparationResult
	data class Failed(val reason: String) : PlanningPreparationResult
}

internal data class PlanningPreparation(
	val finalGoal: Stance,
	val waypoints: List<Stance>,
	val bounds: SimulationSnapshotBounds,
	val moveOptions: SimpleMoveOptions,
	val seedConfig: MotionConstraints,
	val initial: MovementSimulationState,
	val profile: PlayerPhysicsProfile,
	val start: Stance,
	val searchConfig: SearchConfig,
	val coarseExpansionBudget: Int,
	val plannerThreads: Int,
	val dumpDirectory: Path?,
	val dumpAllPlans: Boolean,
	val liveImprover: Boolean,
	val useBaritoneCache: Boolean,
	val searchDistance: Int,
	val startDistance: Int = searchDistance,
	val startedMillis: Long,
	val alternatives: List<Stance> = emptyList(),
	val routeOnly: Boolean = false,
	val heading: Heading? = null,
)

internal fun resolveGoalStance(player: ClientPlayerEntity, goal: Stance): Stance {
	val world = player.entityWorld
	if (!world.isChunkLoaded(goal.x shr 4, goal.z shr 4)) return goal
	val pos = BlockPos(goal.x, goal.y, goal.z)
	val state = world.getBlockState(pos)
	if (state.getOrEmpty(Properties.DOUBLE_BLOCK_HALF).orElse(null) == DoubleBlockHalf.UPPER) return goal.offset(0, -1, 0)
	val shape = state.getCollisionShape(world, pos)
	if (shape.isEmpty) return goal
	val surface = shape.getMax(Direction.Axis.Y)
	return if (surface > 0.0 && surface <= CoarseMoveRates.FREE_STEP_RISE) {
		goal.offset(0, 1, 0)
	} else goal
}

private const val UNLIMITED_FALL_DAMAGE = 100_000

internal fun PlayerPhysicsProfile.planned(config: PathingConfig, player: ClientPlayerEntity): PlayerPhysicsProfile =
	copy(
		canDrown = canDrown && !config.unlimitedAir,
		look = MouseLook(MouseLook.factor(MinecraftClient.getInstance().options.mouseSensitivity.value)),
		foodPrice = if (player.abilities.invulnerable || player.entityWorld.difficulty == Difficulty.PEACEFUL) 0.0 else foodTicksPerExhaustion(config, player.hungerManager.foodLevel),
	)

internal fun preparePlanning(
	player: ClientPlayerEntity,
	request: Automated,
	goal: Stance,
	waypoints: List<Stance>,
	initialOverride: MovementSimulationState? = null,
	heading: Heading? = null,
): PlanningPreparationResult {
	val started = System.currentTimeMillis()
	val config = request.pathingConfig
	val turnSpeed = request.rotationConfig.turnSpeed
	val hand = with(request.rotationConfig) { MouseHand.Limits(turnSpeed, turnAcceleration, turnNoise) }
		.takeUnless { it.noise == 0.0 && it.acceleration >= 2.0 * it.speed }

	@Suppress("NAME_SHADOWING")
	val goal = resolveGoalStance(player, goal)
	val resolvedWaypoints = waypoints.map { resolveGoalStance(player, it) }
	val acceptedFallDamage = if (config.ignoreFallDamage) UNLIMITED_FALL_DAMAGE else (config.fallDamageLimit * Vanilla.HEALTH_PER_HEART).toInt()
	val fallLimits = player.fallLimits(acceptedDamage = acceptedFallDamage, roundsUp = config.roundFallDamageUp)
	val airReserve = (Vanilla.MAX_AIR - (config.diveSeconds * Vanilla.TICKS_PER_SECOND).roundToInt()).coerceIn(0, Vanilla.MAX_AIR - 1)
	val profile = PlayerPhysicsProfile.capture(player).planned(config, player)
	val foodTicks = profile.foodPrice
	val sprintable = config.allowSprint && profile.canSprint
	val sprints = sprintable && foodTicks <= 0.0
	val moveOptions = SimpleMoveOptions(
		allowClimbing = config.allowClimbing,
		allowSwimming = config.allowSwimming,
		allowDiving = config.allowDiving,
		maxJumpSpan = config.maxJumpSpan,
		allowSlimeBounces = config.allowSlimeBounces,
		maxBounceDrop = config.maxBounceDrop,
		allowSprint = sprints,
		sprintIfNeeded = sprintable && !sprints,
		swimPose = sprintable,
		allowNeoJumps = config.allowNeoJumps && sprints && turnSpeed >= NeoMovement.MIN_TURN_DEGREES_PER_FRAME &&
				(hand == null || hand.acceleration >= NeoMovement.MIN_TURN_DEGREES_PER_FRAME),
		fallLimits = fallLimits,
		hazards = config.hazards,
		airReserve = airReserve,
		foodTicks = foodTicks,
		frontierTicksPerBlock = config.frontierTicksPerBlock,
	)
	val seedConfig = MotionConstraints(
		maxFrames = config.maxFrames,
		maxYawDegreesPerFrame = turnSpeed,
		goalRadius = config.goalRadius,
		touchArrival = config.touchArrival,
		touchRestRadius = config.touchRestRadius,
		fallLimits = fallLimits,
		sprintModes = if (sprints) listOf(true, false) else listOf(false),
		sprintIfNeeded = sprintable && !sprints,
		foodTicks = foodTicks,
		avoidLavaEdges = config.avoidLavaEdges,
		airReserve = airReserve,
		look = profile.look,
		hand = hand,
		openDoors = config.hazards.openDoors,
		closeDoors = config.hazards.openDoors && config.closeDoors,
	)
	val initial = initialOverride ?: MovementSimulationState.from(player)
	val start = supportedStanceOf(initial) ?: footing(player, initial) ?: stanceOf(initial)

	if (!plannableEntry(initial.velocity)) {
		return PlanningPreparationResult.Failed(
			"entry velocity %.3f b/t is outside what the planner simulates".format(initial.velocity.horizontalLength())
		)
	}

	if (!player.entityWorld.worldBorder.contains(BlockPos(goal.x, goal.y, goal.z))) {
		return PlanningPreparationResult.Failed("destination is outside the world border")
	}

	val world = player.entityWorld
	val bounds = SimulationSnapshotBounds(
		minX = Int.MIN_VALUE,
		minY = world.bottomY,
		minZ = Int.MIN_VALUE,
		maxX = Int.MAX_VALUE,
		maxY = world.bottomY + world.height - 1,
		maxZ = Int.MAX_VALUE,
	)
	if (goal.y !in bounds.simulableStanceY) {
		return PlanningPreparationResult.Failed("destination is outside the simulable build height")
	}

	val dumpDirectory = if (config.dumpFailedPlans || config.dumpAllPlans || java.lang.Boolean.getBoolean("lambda.pathing.dumpFailures")) {
		FolderRegistry.pathingDumps
	} else {
		null
	}
	return PlanningPreparationResult.Ready(
		PlanningPreparation(
			heading = heading,
			finalGoal = goal,
			waypoints = resolvedWaypoints,
			bounds = bounds,
			moveOptions = moveOptions,
			seedConfig = seedConfig,
			initial = initial,
			profile = profile,
			start = start,
			searchConfig = SearchConfig.horizon(
				runwayFrames = config.horizonRunwayFrames,
				commitFrames = config.horizonCommitFrames,
				windowExpansions = config.windowExpansionBudget,
				bootstrapDelayMillis = config.bootstrapDelayMillis.toLong(),
			),
			coarseExpansionBudget = config.coarseExpansionBudget,
			plannerThreads = config.plannerThreads.coerceIn(1, PlannerThreads.available),
			dumpDirectory = dumpDirectory,
			dumpAllPlans = config.dumpAllPlans,
			liveImprover = config.liveImprover,
			useBaritoneCache = config.useBaritoneCache,
			searchDistance = config.searchDistance,
			startDistance = maxOf(config.startDistance, loadedGoalDistance(player, resolvedWaypoints + goal)).coerceIn(1, config.searchDistance),
			startedMillis = started,
		)
	)
}

private fun loadedGoalDistance(player: ClientPlayerEntity, goals: List<Stance>): Int {
	val world = player.entityWorld
	val center = player.chunkPos
	return goals.filter { world.isChunkLoaded(it.x shr 4, it.z shr 4) }.maxOfOrNull {
		ceil(hypot(((it.x shr 4) - center.x).toDouble(), ((it.z shr 4) - center.z).toDouble())).toInt() + 1
	} ?: 0
}

private fun plannableEntry(velocity: Vec3d): Boolean =
	velocity.horizontalLength() <= MAX_ENTRY_HORIZONTAL_SPEED && velocity.y <= MAX_ENTRY_ASCENT_SPEED

private const val MAX_ENTRY_HORIZONTAL_SPEED = 0.6

private const val MAX_ENTRY_ASCENT_SPEED = 0.5

internal fun foodTicksPerExhaustion(config: PathingConfig, foodLevel: Int): Double {
	if (!config.saveFood && foodLevel > config.saveFoodAt) return 0.0
	return config.foodPrice * Vanilla.TICKS_PER_SECOND / Exhaustion.PER_FOOD_POINT
}

private fun footing(player: ClientPlayerEntity, initial: MovementSimulationState): Stance? {
	if (!initial.onGround || standsOn(player, stanceOf(initial))) return null
	return footprintStances(initial).firstOrNull { standsOn(player, it) }
}

private fun standsOn(player: ClientPlayerEntity, stance: Stance): Boolean {
	val below = BlockPos(stance.x, stance.y - 1, stance.z)
	val state = player.entityWorld.getBlockState(below)
	return !state.isIn(BlockTags.CLIMBABLE) && !state.getCollisionShape(player.entityWorld, below).isEmpty
}
