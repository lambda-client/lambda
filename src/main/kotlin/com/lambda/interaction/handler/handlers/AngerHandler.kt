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

package com.lambda.interaction.handler.handlers

import com.lambda.context.SafeContext
import com.lambda.core.Loadable
import com.lambda.event.events.EntityEvent
import com.lambda.event.events.PacketEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.interaction.manager.managers.rotating.Rotation.Companion.angleDifference
import com.lambda.interaction.manager.managers.rotating.Rotation.Companion.rotationTo
import com.lambda.threading.runSafe
import com.lambda.threading.runSafeGameScheduled
import com.lambda.util.world.fastEntitySearch
import net.minecraft.entity.Entity
import net.minecraft.entity.attribute.EntityAttributes
import net.minecraft.entity.mob.Angerable
import net.minecraft.entity.mob.DrownedEntity
import net.minecraft.entity.mob.EndermanEntity
import net.minecraft.entity.mob.MobEntity
import net.minecraft.entity.mob.PiglinBrain
import net.minecraft.entity.mob.PiglinEntity
import net.minecraft.entity.mob.SpiderEntity
import net.minecraft.entity.mob.ZombifiedPiglinEntity
import net.minecraft.entity.passive.AbstractNautilusEntity
import net.minecraft.entity.passive.BeeEntity
import net.minecraft.entity.passive.DolphinEntity
import net.minecraft.entity.passive.IronGolemEntity
import net.minecraft.entity.passive.LlamaEntity
import net.minecraft.entity.passive.PandaEntity
import net.minecraft.entity.passive.PolarBearEntity
import net.minecraft.entity.passive.WolfEntity
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket
import net.minecraft.util.Identifier
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot

@Suppress("unused")
object AngerHandler : Loadable {
	private const val PROVOKED_TICKS = 400
	private const val GRACE_TICKS = 60
	private const val PURSUIT_TICKS = 10
	private const val PURSUIT_ANGLE = 30.0
	private const val OVERHEAD_RANGE = 1.0
	private const val SPIDER_NEUTRAL_LIGHT = 12
	private const val CUB_RANGE = 8.0
	private const val GROUP_HEIGHT = 10.0

	private val ANGRY_SPEED_MODIFIER = Identifier.ofVanilla("attacking")

	private val anger: MutableMap<Entity, Int> = ConcurrentHashMap()
	private val pursuit = mutableMapOf<MobEntity, Int>()

	val Entity.isNeutral
		get() = this is Angerable ||
				this is PiglinEntity ||
				this is SpiderEntity ||
				this is DrownedEntity ||
				this is DolphinEntity ||
				this is PandaEntity ||
				this is LlamaEntity ||
				this is AbstractNautilusEntity

	private val Entity.callsForHelp
		get() = this is ZombifiedPiglinEntity ||
				this is PiglinEntity ||
				this is WolfEntity ||
				this is BeeEntity ||
				this is DolphinEntity ||
				this is PandaEntity

	private val Entity.neverFightsBack
		get() = (this is IronGolemEntity && isPlayerCreated) ||
				(this is PiglinEntity && isBaby) ||
				(this is PolarBearEntity && isBaby)

	private val MobEntity.isFighting
		get() = isAttacking ||
				when (this) {
					is EndermanEntity -> isAngry
					is ZombifiedPiglinEntity -> getAttributeInstance(EntityAttributes.MOVEMENT_SPEED)?.hasModifier(ANGRY_SPEED_MODIFIER) == true
					is PolarBearEntity -> isWarning
					is Angerable -> hasAngerTime()
					else -> false
				}

	override fun load() = "Loaded Anger Handler"

	fun isCalm(entity: Entity) =
		entity.isNeutral && entity !in anger && runSafe { attacksUnprovoked(entity) } != true

	init {
		listen<TickEvent.Pre>({ Int.MAX_VALUE }) {
			if (!player.isAlive) return@listen reset()

			anger.replaceAll { _, ticks -> ticks - 1 }
			anger.values.removeIf { it <= 0 }

			val fighting = world.entities
				.filterIsInstance<MobEntity>()
				.filter { it.isNeutral && it.isFighting }
			val (angry, suspects) = fighting.partition { it in anger }
			angry
				.filter { isLookingAtPlayer(it) }
				.forEach { provoke(it, GRACE_TICKS) }

			pursuit.keys.retainAll(suspects.toSet())
			suspects.forEach {
				val ticks =
					(pursuit.getOrDefault(it, 0) +
							if (isLookingAtPlayer(it)) 1
							else -1).coerceAtLeast(0)
				if (ticks >= PURSUIT_TICKS) provoke(it, GRACE_TICKS)
				else pursuit[it] = ticks
			}
		}

		listen<PacketEvent.Receive.Pre> { event ->
			val packet = event.packet as? EntityDamageS2CPacket ?: return@listen
			runSafeGameScheduled {
				if (packet.entityId == player.id) provoke(world.getEntityById(packet.sourceCauseId), PROVOKED_TICKS)
				if (packet.sourceCauseId != player.id) return@runSafeGameScheduled
				val victim = world.getEntityById(packet.entityId) as? MobEntity ?: return@runSafeGameScheduled
				provoke(victim, PROVOKED_TICKS)
				if (!victim.callsForHelp) return@runSafeGameScheduled
				val range = victim.getAttributeValue(EntityAttributes.FOLLOW_RANGE)
				val alerted = Box.from(victim.entityPos).expand(range, GROUP_HEIGHT, range)
				world.entities
					.filter { it.type == victim.type && it.boundingBox.intersects(alerted) }
					.forEach { provoke(it, GRACE_TICKS) }
			}
		}

		listen<EntityEvent.Removal> { event ->
			anger.remove(event.entity)
			pursuit.remove(event.entity)
		}

		listenUnsafe<WorldEvent.Join> { reset() }
		listenUnsafe<WorldEvent.Leave> { reset() }
	}

	private fun SafeContext.attacksUnprovoked(entity: Entity) =
		!entity.neverFightsBack &&
				when (entity) {
					is SpiderEntity -> world.getLightLevel(BlockPos.ofFloored(entity.eyePos)) < SPIDER_NEUTRAL_LIGHT
					is DrownedEntity -> !world.isDay || player.isTouchingWater
					is PiglinEntity -> !PiglinBrain.isWearingPiglinSafeArmor(player)
					is PolarBearEntity -> fastEntitySearch<PolarBearEntity>(CUB_RANGE, entity.blockPos) { it.isBaby }.any()
					else -> false
				}

	private fun SafeContext.isLookingAtPlayer(mob: MobEntity) =
		hypot(player.x - mob.x, player.z - mob.z) < OVERHEAD_RANGE ||
				angleDifference(mob.eyePos.rotationTo(player.eyePos).yaw, mob.headYaw.toDouble()) < PURSUIT_ANGLE

	private fun provoke(entity: Entity?, ticks: Int) {
		if (entity?.isNeutral != true || entity.neverFightsBack) return
		anger.merge(entity, ticks, ::maxOf)
		pursuit.remove(entity)
	}

	private fun reset() {
		anger.clear()
		pursuit.clear()
	}
}
