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

package com.lambda.util

import com.lambda.context.SafeContext
import com.lambda.util.extension.prevPos
import com.lambda.util.math.minus
import com.lambda.util.math.plus
import com.lambda.util.math.times
import com.lambda.util.world.raycast.RayCastUtils.entityResult
import net.minecraft.block.ShapeContext
import net.minecraft.component.DataComponentTypes
import net.minecraft.enchantment.EnchantmentHelper
import net.minecraft.entity.Entity
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.mob.MobEntity
import net.minecraft.entity.player.PlayerEntity
import net.minecraft.entity.projectile.AbstractWindChargeEntity
import net.minecraft.entity.projectile.ExplosiveProjectileEntity
import net.minecraft.entity.projectile.PersistentProjectileEntity
import net.minecraft.entity.projectile.ProjectileEntity
import net.minecraft.entity.projectile.TridentEntity
import net.minecraft.entity.projectile.WitherSkullEntity
import net.minecraft.entity.projectile.thrown.ExperienceBottleEntity
import net.minecraft.entity.projectile.thrown.PotionEntity
import net.minecraft.entity.projectile.thrown.ThrownEntity
import net.minecraft.item.BowItem
import net.minecraft.item.CrossbowItem
import net.minecraft.item.EggItem
import net.minecraft.item.EnderPearlItem
import net.minecraft.item.ExperienceBottleItem
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.item.SnowballItem
import net.minecraft.item.ThrowablePotionItem
import net.minecraft.item.TridentItem
import net.minecraft.item.WindChargeItem
import net.minecraft.registry.tag.FluidTags
import net.minecraft.util.hit.EntityHitResult
import net.minecraft.util.hit.HitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import net.minecraft.world.RaycastContext
import org.joml.Vector3d
import kotlin.math.cos
import kotlin.math.sin

enum class ProjectilePhysics(
	val gravity: Double,
	val drag: Double,
	val waterDrag: Double,
	val movesBeforeForces: Boolean
) {
	Arrow(0.05, 0.99, 0.6, true),
	Trident(0.05, 0.99, 0.99, true),
	Thrown(0.03, 0.99, 0.8, false),
	Potion(0.05, 0.99, 0.8, false),
	ExperienceBottle(0.07, 0.99, 0.8, false),
	Fireball(0.0, 0.95, 0.8, false),
	ChargedSkull(0.0, 0.73, 0.8, false),
	WindCharge(0.0, 1.0, 1.0, false)
}

data class ProjectileLaunch(
	val position: Vec3d,
	val velocity: Vec3d,
	val physics: ProjectilePhysics,
	val acceleration: Double = 0.0
)

data class ProjectilePath(
	val points: List<Vec3d>,
	val hit: HitResult?
) {
	val hitEntity get() = hit?.entityResult?.entity
}

object ProjectileSimulator {
	const val DEFAULT_MAX_TICKS = 300
	private const val FULL_DRAW_TICKS = 20
	private const val MIN_PULL_PROGRESS = 0.1f
	private const val BOW_SPEED = 3.0
	private const val CROSSBOW_SPEED = 3.15
	private const val TRIDENT_SPEED = 2.5
	private const val THROW_SPEED = 1.5
	private const val EXPERIENCE_BOTTLE_SPEED = 0.7
	private const val POTION_SPEED = 0.5
	private const val MOB_SPEED = 1.6
	private const val MOB_LOFT = 0.2
	private const val MOB_AIM_HEIGHT = 1.0 / 3.0
	private const val MOB_AIM_TOLERANCE = 15.0
	private const val LOFTED_ROLL = -20f
	private const val SPAWN_DROP = 0.1
	private const val MULTISHOT_ANGLE = 10.0
	private const val OWNER_GRACE_TICKS = 5
	private const val VOID_DEPTH = 64
	private val MIN_AIM_ALIGNMENT = cos(Math.toRadians(MOB_AIM_TOLERANCE))

	/** Spawn position and speeds match each item's [net.minecraft.item.Item.use] or [net.minecraft.item.Item.onStoppedUsing], with the velocity from [ProjectileEntity.setVelocity] minus its random spread. */
	fun SafeContext.launches(
		stack: ItemStack,
		shooter: LivingEntity = player,
		yaw: Float = shooter.yaw,
		pitch: Float = shooter.pitch,
		drawTicks: Int? = null
	): List<ProjectileLaunch> {
		val eye = shooter.eyePos
		val origin = eye.subtract(0.0, SPAWN_DROP, 0.0)
		val movement = shooter.pos - shooter.prevPos
		val inherited =
			if (shooter.isOnGround) Vec3d(movement.x, 0.0, movement.z)
			else movement

		fun thrown(
			speed: Double,
			physics: ProjectilePhysics,
			roll: Float = 0f,
			from: Vec3d = origin
		) =
			listOf(
				ProjectileLaunch(
					from,
					(shooter.direction(yaw, pitch, roll) * speed) + inherited,
					physics
				)
			)

		return when (stack.item) {
			is BowItem -> {
				val heldTicks =
					if (shooter.isUsingItem && shooter.activeItem.item is BowItem) shooter.itemUseTime
					else FULL_DRAW_TICKS
				val progress = BowItem.getPullProgress(drawTicks ?: heldTicks)
				if (progress < MIN_PULL_PROGRESS) emptyList()
				else thrown(progress * BOW_SPEED, ProjectilePhysics.Arrow)
			}
			is CrossbowItem -> crossbowLaunches(stack, shooter, origin, yaw, pitch)
			is TridentItem ->
				if (EnchantmentHelper.getTridentSpinAttackStrength(stack, shooter) > 0f) emptyList()
				else thrown(TRIDENT_SPEED, ProjectilePhysics.Trident)
			is EnderPearlItem, is SnowballItem, is EggItem -> thrown(THROW_SPEED, ProjectilePhysics.Thrown)
			is ExperienceBottleItem -> thrown(EXPERIENCE_BOTTLE_SPEED, ProjectilePhysics.ExperienceBottle, LOFTED_ROLL)
			is ThrowablePotionItem -> thrown(POTION_SPEED, ProjectilePhysics.Potion, LOFTED_ROLL)
			is WindChargeItem -> thrown(THROW_SPEED, ProjectilePhysics.WindCharge, from = eye)
			else -> emptyList()
		}
	}

	/** Aims like [net.minecraft.entity.mob.AbstractSkeletonEntity.shootAt], [net.minecraft.entity.mob.DrownedEntity.shootAt] and [CrossbowItem.shoot], minus their random spread. */
	fun SafeContext.mobLaunch(mob: MobEntity, tickProgress: Float = 1f): ProjectileLaunch? {
		val physics =
			when {
				mob.isUsingItem && mob.activeItem.item is BowItem -> ProjectilePhysics.Arrow
				mob.isUsingItem && mob.activeItem.item is TridentItem -> ProjectilePhysics.Trident
				mob.isHolding(::isLoadedWithArrows) -> ProjectilePhysics.Arrow
				else -> return null
			}
		val target = aimedPlayer(mob) ?: return null
		val origin = mob.getCameraPosVec(tickProgress).subtract(0.0, SPAWN_DROP, 0.0)
		val aim = target.getLerpedPos(tickProgress).add(0.0, target.height * MOB_AIM_HEIGHT, 0.0) - origin
		val velocity = aim.add(0.0, aim.horizontalLength() * MOB_LOFT, 0.0).normalize() * MOB_SPEED
		return ProjectileLaunch(origin, velocity, physics)
	}

	fun SafeContext.simulate(
		launch: ProjectileLaunch,
		shooter: Entity? = player,
		maxTicks: Int = DEFAULT_MAX_TICKS,
		hitEntities: Boolean = true
	) = trace(launch, null, shooter, 0, maxTicks, hitEntities)

	fun SafeContext.simulate(
		projectile: ProjectileEntity,
		maxTicks: Int = DEFAULT_MAX_TICKS,
		hitEntities: Boolean = true
	): ProjectilePath? {
		if (projectile is PersistentProjectileEntity && (projectile.isInGround || projectile.isNoClip)) return null

		val physics =
			when (projectile) {
				is TridentEntity -> ProjectilePhysics.Trident
				is PersistentProjectileEntity -> ProjectilePhysics.Arrow
				is ExperienceBottleEntity -> ProjectilePhysics.ExperienceBottle
				is PotionEntity -> ProjectilePhysics.Potion
				is ThrownEntity -> ProjectilePhysics.Thrown
				is AbstractWindChargeEntity -> ProjectilePhysics.WindCharge
				is WitherSkullEntity ->
					if (projectile.isCharged) ProjectilePhysics.ChargedSkull
					else ProjectilePhysics.Fireball
				is ExplosiveProjectileEntity -> ProjectilePhysics.Fireball
				else -> return null
			}
		val acceleration = (projectile as? ExplosiveProjectileEntity)?.accelerationPower ?: 0.0
		val launch = ProjectileLaunch(projectile.pos, projectile.velocity, physics, acceleration)
		return trace(launch, projectile, projectile.owner, projectile.age, maxTicks, hitEntities)
	}

	/** Matches the direction math in [ProjectileEntity.setVelocity], where the roll only tilts the vertical part. */
	private fun LivingEntity.direction(yaw: Float, pitch: Float, roll: Float): Vec3d {
		val aim = getRotationVector(pitch, yaw)
		return Vec3d(aim.x, -sin(Math.toRadians((pitch + roll).toDouble())), aim.z).normalize()
	}

	/** Matches [CrossbowItem.shoot], with the multishot angles from [net.minecraft.item.RangedWeaponItem.shootAll]. */
	private fun crossbowLaunches(stack: ItemStack, shooter: LivingEntity, origin: Vec3d, yaw: Float, pitch: Float): List<ProjectileLaunch> {
		if (!isLoadedWithArrows(stack)) return emptyList()
		val charged = stack.get(DataComponentTypes.CHARGED_PROJECTILES) ?: return emptyList()

		val forward = shooter.getRotationVector(pitch, yaw)
		val up = shooter.getRotationVector(pitch - 90f, yaw)
		val angles =
			if (charged.projectiles.size > 1) listOf(0.0, -MULTISHOT_ANGLE, MULTISHOT_ANGLE)
			else listOf(0.0)

		return angles.map { angle ->
			val turned = Vector3d(forward.x, forward.y, forward.z).rotateAxis(Math.toRadians(angle), up.x, up.y, up.z)
			ProjectileLaunch(origin, Vec3d(turned.x, turned.y, turned.z) * CROSSBOW_SPEED, ProjectilePhysics.Arrow)
		}
	}

	private fun isLoadedWithArrows(stack: ItemStack): Boolean {
		val charged = stack.get(DataComponentTypes.CHARGED_PROJECTILES) ?: return false
		return !charged.isEmpty && !charged.contains(Items.FIREWORK_ROCKET)
	}

	private fun SafeContext.aimedPlayer(mob: MobEntity): PlayerEntity? {
		val facing = mob.getRotationVector(mob.pitch, mob.headYaw)
		fun alignment(target: PlayerEntity) = facing.dotProduct((target.eyePos - mob.eyePos).normalize())

		return world.players
			.filter { !it.isCreative && !it.isSpectator && alignment(it) >= MIN_AIM_ALIGNMENT }
			.maxByOrNull(::alignment)
	}

	/** Repeats the movement from [PersistentProjectileEntity.tick], [ThrownEntity.tick] and [ExplosiveProjectileEntity.tick]. */
	private fun SafeContext.trace(
		launch: ProjectileLaunch,
		projectile: Entity?,
		owner: Entity?,
		startAge: Int,
		maxTicks: Int,
		hitEntities: Boolean
	): ProjectilePath {
		val physics = launch.physics
		val points = mutableListOf(launch.position)
		var position = launch.position
		var velocity = launch.velocity

		repeat(maxTicks) { tick ->
			val age = startAge + tick + 1
			val inWater = world.getFluidState(BlockPos.ofFloored(position)).isIn(FluidTags.WATER)
			val drag =
				if (inWater) physics.waterDrag
				else physics.drag
			val next =
				if (physics.movesBeforeForces) (velocity * drag).subtract(0.0, physics.gravity, 0.0)
				else (velocity.subtract(0.0, physics.gravity, 0.0) + (velocity.normalize() * launch.acceleration)) * drag
			val motion =
				if (physics.movesBeforeForces) velocity
				else next
			val target = position + motion
			val blockHit =
				world.getCollisionsIncludingWorldBorder(
					RaycastContext(
						position,
						target,
						RaycastContext.ShapeType.COLLIDER,
						RaycastContext.FluidHandling.NONE,
						ShapeContext.absent()
					)
				)
			val blocked = blockHit.type != HitResult.Type.MISS
			val end =
				if (blocked) blockHit.pos
				else target
			val entityHit =
				if (hitEntities) entityHit(position, end, age, projectile, owner)
				else null

			if (entityHit != null) {
				points.add(entityHit.pos)
				return ProjectilePath(points, entityHit)
			}

			points.add(end)
			if (blocked) return ProjectilePath(points, blockHit)
			if (end.y < world.bottomY - VOID_DEPTH) return ProjectilePath(points, null)

			position = end
			velocity = next
		}

		return ProjectilePath(points, null)
	}

	/** Matches [net.minecraft.entity.projectile.ProjectileUtil.getEntityCollision], with the hitbox margin from [net.minecraft.entity.projectile.ProjectileUtil.getToleranceMargin] and the owner check from [ProjectileEntity.canHit]. */
	private fun SafeContext.entityHit(
		from: Vec3d,
		to: Vec3d,
		age: Int,
		projectile: Entity?,
		owner: Entity?
	): EntityHitResult? {
		val margin = ((age - 2) / 20f).coerceIn(0f, 0.3f).toDouble()
		return world
			.getOtherEntities(projectile, Box(from, to).expand(1.0)) {
				it.canBeHitByProjectile() && (owner == null || age > OWNER_GRACE_TICKS || !owner.isConnectedThroughVehicle(it))
			}
			.mapNotNull { entity ->
				entity.boundingBox.expand(margin).raycast(from, to)
					.map { EntityHitResult(entity, it) }
					.orElse(null)
			}
			.minByOrNull { it.pos.squaredDistanceTo(from) }
	}
}
