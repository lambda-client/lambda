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

package com.lambda.module.modules.movement

import com.lambda.config.automation.setDefaultAutomationConfig
import com.lambda.config.editSetting
import com.lambda.config.hideAllExcept
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.MovementEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.containers.HotbarContainer
import com.lambda.interaction.container.selection.StackSelection
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlot
import com.lambda.interaction.handler.handlers.GlideHandler
import com.lambda.interaction.handler.handlers.HoverHandler
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.interaction.manager.managers.rotating.rotationRequest
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.module.modules.movement.airjump.modes.GhostBlockAirJump.Companion.FULL_CUBES
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.CommunicationUtils.warn
import com.lambda.util.Timer
import com.lambda.util.math.MathUtils.floorToInt
import com.lambda.util.math.MathUtils.sq
import com.lambda.util.math.MathUtils.toRadian
import com.lambda.util.math.div
import com.lambda.util.math.getHitVec
import com.lambda.util.math.minus
import com.lambda.util.math.plus
import com.lambda.util.math.times
import com.lambda.util.player.MovementUtils.inputMoveYaw
import com.lambda.util.player.MovementUtils.verticalMovement
import com.lambda.util.player.PlayerUtils.needsTakeoffJump
import com.lambda.util.world.raycast.InteractionMask
import com.lambda.util.world.raycast.RayCastUtils.rayCast
import net.minecraft.enchantment.EnchantmentHelper
import net.minecraft.item.Items
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket
import net.minecraft.network.packet.c2s.play.PlayerInteractBlockC2SPacket
import net.minecraft.network.packet.c2s.play.PlayerInteractItemC2SPacket
import net.minecraft.util.Hand
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import net.minecraft.world.RaycastContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.milliseconds

@Suppress("unused")
object TridentFly : Module(
	name = "TridentFly",
	description = "Rocketless elytra flight with a Riptide trident, using a ghost block and ghost water under you. Needs a Riptide trident, a water bucket, an interactable item like a spyglass or shield and a full block in the hotbar",
	tag = ModuleTag.MOVEMENT,
) {
	private val useTrick by boolSetting("Start Use Trick", true, "Starts using a spyglass, shield or goat horn from the hotbar before the trident release, which newer Grim needs to count a riptide")
	private val autoTakeoff by boolSetting("Auto Takeoff", false, "Jumps and starts gliding when not gliding, then climbs 30 blocks")
	private val maxSpeed by intSetting("Max Speed", 80, 1..720, 1, "Speed to reach. Pushes keep coming while you are slower, and the last one can carry you past it. Flying faster than chunks load stalls you mid air", "bps")
	private val hover by boolSetting("Hover", true, "Stops and stays in the air with no movement keys held. Movement keys fly relative to where you look, jump and sneak change height")

	private const val MIN_PUSH_MS = 465L
	private const val FILLERS = 11
	private const val SMALL_TILT = -3.0f
	private val PUSH_PITCHES = listOf(0f, -1f, -2f, -3f, -5f, -10f, -15f, -20f, -30f)

	private val BUCKET = Items.WATER_BUCKET.select()
	private val USE_ITEMS = stackSelection { ofAnyItems(Items.SPYGLASS, Items.SHIELD, Items.GOAT_HORN) }

	private class HotbarItems(val trident: Int, val bucket: Int, val useItem: Int, val block: Int)
	private class Column(val items: HotbarItems, val pos: BlockPos, val real: Boolean)
	private class Push(val yaw: Float, val pitch: Float, val cost: Double)
	private class Plan(val yaw: Float, val up: Boolean, val steer: Vec3d)

	private var target: Double? = null
	private var plan: Plan? = null
	private val pushTimer = Timer()
	private var lastWhy: String? = null

	init {
		setDefaultAutomationConfig()
			.withEdits {
				hotbarConfig::tickStageMask.editSetting { defaultValue(TickEvent.ALL_STAGES.toMutableSet()) }
				hotbarConfig::swapsPerTick.editSetting { defaultValue(10) }
				hideAllExcept(::hotbarConfig)
			}

		onEnable {
			target = player.y.roundToInt() + 0.03
			lastWhy = null
		}

		onDisable { plan = null }

		listen<TickEvent.Pre> {
			if (!player.isGliding) {
				plan = null
				target = player.y.roundToInt() + 0.03
				if (autoTakeoff && GlideHandler.takeoff()) target = player.y + 30.0
				return@listen
			}

			val y = player.y
			if (findItems(y) == null) {
				plan = null
				target = null
				return@listen
			}

			val vy = player.velocity.y
			val climb = player.input.verticalMovement.toInt()
			val goal =
				if (climb != 0) y
				else target
					?: when {
						vy > 0.0 -> ceil(y + ((vy * vy) / 0.12) - 0.03) + 0.03
						vy < -0.1 -> floor(y + (1.5 * vy) + 0.03) + 0.03
						else -> floor(y + 0.5) + 0.03
					}
			target = goal.takeIf { climb == 0 }

			val moveYaw = inputMoveYaw()
			if (!hover || moveYaw != null || climb != 0) {
				steerTick(y, goal, climb, moveYaw?.takeIf { hover } ?: player.yaw, moveYaw != null)
				return@listen
			}
			HoverHandler.hover(keepLook = true)
			plan = null
		}

		listen<MovementEvent.InputUpdate> { event ->
			if (autoTakeoff && player.needsTakeoffJump) event.input.jump()
		}
	}

	private fun why(reason: String): Nothing? {
		if (reason != lastWhy) warn("No push: $reason")
		lastWhy = reason
		return null
	}

	private fun SafeContext.steerTick(
		y: Double,
		goal: Double,
		climb: Int,
		steerYaw: Float,
		keys: Boolean
	) {
		val velo = player.velocity
		val strength = riptideStrength()
		val planned = plan
		plan = null
		if (planned != null && firePush(planned, y, strength)) return

		val slow = underCap(velo.horizontalLength())
		val speed = velo.horizontalLength() + (if (keys && slow) strength else 0.0)
		val steer = (Vec3d.fromPolar(0f, steerYaw) * speed).add(0.0, vyStar(y, goal, climb), 0.0)
		val level = pitchFor(velo, steerYaw, steer.y)

		val seek =
			if (!pushReady(50L)) null
			else {
				val coast = glide(velo, steerYaw, level)
				val coastYaw = glideYaw(coast, steer)
				val waitCost =
					cost(
						glide(
							coast,
							coastYaw,
							pitchFor(coast, coastYaw, steer.y)
						),
						steer,
						true
					)

				val up = pushPathClear(velo + pushVec(steerYaw, -15f, strength))
				val dropped = glide(velo, steerYaw, 90f)
				val best = bestPush(dropped, steer, strength, up)
				if (best == null || best.cost >= waitCost) null
				else if (planColumn(y + dropped.y) == null) bandSeekPitch(velo, y, steerYaw, steer.y)
				else {
					plan =
						Plan(
							steerYaw,
							up,
							if (climb == 0) Vec3d(steer.x, vyStar(y + dropped.y, goal, climb), steer.z)
							else steer
						)
					return look(steerYaw, 90f, false)
				}
			}

		val holding =
			climb == 0 &&
				abs(goal - y) < 0.1 &&
				inWaterBand(y) &&
				pushReady(100L) &&
				slow
		look(
			steerYaw,
			if (holding) pitchFor(velo, steerYaw, (goal - y + 0.0784) / 1.98)
			else seek ?: level,
			false
		)
	}

	private fun SafeContext.firePush(
		planned: Plan,
		y: Double,
		strength: Double
	): Boolean {
		val m = player.velocity
		val best = bestPush(m, planned.steer, strength, planned.up) ?: return false
		val yaw = planned.yaw + Rotation.wrap(best.yaw - planned.yaw)
		val column = planColumn(y) ?: return false
		if (!levelLookClear(yaw, best.pitch) ||
			!sendBurst(column, yaw, best.pitch) ||
			!release(column.items, yaw, best.pitch)
		) return false
		look(yaw, best.pitch, true)
		return true
	}

	private fun SafeContext.look(yaw: Float, pitch: Float, pushTick: Boolean) {
		val jitter = max(0.001f, Math.ulp(yaw) * 4.0f) * (if (player.age % 2 == 0) 1 else -1)
		rotationRequest { rotation(if (pushTick) yaw else yaw + jitter, pitch) }.submit()
	}

	private fun hold(slot: Int, keepTicks: Int = 0) =
		hotbarRequest(slot, nowOrNothing = true) { keepTicks(keepTicks) }.submit().done

	private fun SafeContext.useItem(yaw: Float, pitch: Float) =
		interaction.sendSequencedPacket(world) { sequence: Int ->
			PlayerInteractItemC2SPacket(Hand.MAIN_HAND, sequence, yaw, pitch)
		}

	private fun SafeContext.planColumn(y: Double): Column? {
		if (!inWaterBand(y)) return null
		val items = findItems(y) ?: return null
		val pos = BlockPos.ofFloored(player.x, y - 1.889, player.z)
		if (!blockState(pos.up()).isAir) return why("something where the water goes")

		val carpet = blockState(pos)
		val fullBlock =
			carpet.isSideSolidFullSquare(world, pos, Direction.UP) &&
				carpet.block.defaultState.isFullCube(world, BlockPos.ORIGIN)
		if (!carpet.isAir && !fullBlock) return why("a block under you the water can't go on")
		return Column(items, pos, !carpet.isAir)
	}

	private fun SafeContext.sendBurst(column: Column, yaw: Float, pitch: Float): Boolean {
		val sent = RotationManager.serverRotation
		if (!column.real) {
			if (!hold(column.items.block)) return false
			repeat(FILLERS) { useItem(sent.yawF, sent.pitchF) }
			val hit =
				BlockHitResult(
					column.pos.getHitVec(Direction.UP),
					Direction.UP,
					column.pos,
					false
				)
			interaction.sendSequencedPacket(world) { sequence: Int ->
				PlayerInteractBlockC2SPacket(Hand.MAIN_HAND, hit, sequence)
			}
		}

		if (!hold(column.items.bucket)) return false
		if (column.real) useItem(yaw, pitch) else useItem(sent.yawF, sent.pitchF)
		return true
	}

	private fun SafeContext.release(items: HotbarItems, yaw: Float, pitch: Float): Boolean {
		if (useTrick && items.useItem >= 0) {
			if (!hold(items.useItem)) return false
			useItem(yaw, pitch)
		}
		if (!hold(items.trident, 1)) return false
		connection.sendPacket(
			PlayerActionC2SPacket(
				PlayerActionC2SPacket.Action.RELEASE_USE_ITEM,
				BlockPos.ORIGIN,
				Direction.DOWN
			)
		)

		val strength =
			EnchantmentHelper.getTridentSpinAttackStrength(
				player.inventory.getStack(items.trident),
				player
			)
		val yawRad = yaw * (Math.PI.toFloat() / 180f)
		val pitchRad = pitch * (Math.PI.toFloat() / 180f)
		val x = -OldTrig.sin(yawRad) * OldTrig.cos(pitchRad)
		val yy = -OldTrig.sin(pitchRad)
		val z = OldTrig.cos(yawRad) * OldTrig.cos(pitchRad)
		val multiplier = strength / sqrt((x * x) + (yy * yy) + (z * z))
		val vyAdd = if (player.verticalCollision) 0.0 else yy.toDouble() * multiplier.toDouble()
		player.addVelocity((x * multiplier).toDouble(), vyAdd, (z * multiplier).toDouble())
		pushTimer.reset()
		return true
	}

	private fun SafeContext.riptide() =
		stackSelection {
			predicate { stack, _ ->
				stack.isOf(Items.TRIDENT) && EnchantmentHelper.getTridentSpinAttackStrength(stack, player) > 0f
			}
		}

	private fun SafeContext.riptideStrength() =
		findSlot(riptide(), HotbarContainer.select())
			?.let { EnchantmentHelper.getTridentSpinAttackStrength(it.stack, player).toDouble() }
			?: 3.0

	private fun SafeContext.findItems(y: Double): HotbarItems? {
		val hotbar = HotbarContainer.select()
		fun slot(selection: StackSelection) = findSlot(selection, hotbar)?.index ?: -1
		val found =
			HotbarItems(
				slot(riptide()),
				slot(BUCKET),
				slot(USE_ITEMS),
				slot(FULL_CUBES)
			)
		return when {
			(y - 1.889).floorToInt() >= world.topYInclusive -> why("above the build limit")
			found.trident < 0 -> why("no Riptide trident in the hotbar")
			useTrick && found.useItem < 0 -> why("no spyglass, shield or goat horn in the hotbar")
			found.bucket < 0 -> why("no water bucket in the hotbar")
			found.block < 0 -> why("no full block in the hotbar")
			else -> found
		}
	}

	private fun pushReady(leadMs: Long) = pushTimer.timePassed((MIN_PUSH_MS - leadMs).milliseconds)

	private fun underCap(horizontalSpeed: Double) =
		horizontalSpeed <= (maxSpeed / 20.0) + 1.0E-6

	private fun inWaterBand(y: Double): Boolean {
		val over = y - floor(y - 1.889)
		return over in 1.895..<2.09
	}

	private fun levelLookClear(yaw: Float, pitch: Float): Boolean {
		val hit =
			Rotation(yaw, pitch)
				.rayCast(
					6.0,
					mask = InteractionMask.Block,
					fluidHandling = RaycastContext.FluidHandling.SOURCE_ONLY
				)
		if (hit == null) return true
		why("a block in front of you")
		return false
	}

	private fun SafeContext.pushPathClear(after: Vec3d): Boolean {
		val len = after.length()
		if (len < 0.001) return true
		val box = player.boundingBox
		return listOf(box.minY + 0.05, box.maxY - 0.05).all {
			val from = Vec3d(player.x, it, player.z)
			rayCast(
				from,
				after / len,
				(len * 20.0) + 4.0,
				InteractionMask.Block,
				RaycastContext.ShapeType.COLLIDER
			) == null
		}
	}

	private fun vyStar(y: Double, goal: Double, climb: Int): Double {
		if (climb > 0) return 0.6
		if (climb < 0) return -0.8
		val e = goal - y
		return if (e >= 0.0) min(0.6, min(sqrt(0.12 * e), 0.5 * e))
		else -min(0.8, min(sqrt(0.5 * -e), 0.5 * -e))
	}

	private fun cost(v: Vec3d, steer: Vec3d, vertical: Boolean): Double {
		val sp = steer.horizontalLength()
		val ex = steer.x - v.x
		val ez = steer.z - v.z
		val along = if (sp > 1.0E-9) ((ex * steer.x) + (ez * steer.z)) / sp else hypot(ex, ez)
		val across = if (sp > 1.0E-9) ((ez * steer.x) - (ex * steer.z)) / sp else 0.0
		val slow = max(0.0, 1.5 - v.horizontalLength())
		val ey = if (vertical) steer.y - v.y else 0.0
		return (4.0 * across * across) +
				(if (along > 0.0) 1.5 * along * along else 0.0) +
				(50.0 * slow * slow) +
				(4.0 * ey * ey)
	}

	private inline fun searchYaw(fine: Float, cost: (Float) -> Double): Float {
		val coarse = (0..359).map { it.toFloat() }.minBy(cost)
		return (0..(2f / fine).roundToInt()).map { coarse - 1f + (it * fine) }.minBy(cost)
	}

	private fun glideYaw(v: Vec3d, steer: Vec3d): Float {
		val hs = v.horizontalLength()
		return searchYaw(0.05f) { yaw ->
			val next = ((v * 0.9) + (Vec3d.fromPolar(0f, yaw) * (0.1 * hs))) * 0.99
			if (next.horizontalLength() < (hs * 0.96) - 1.0E-9) Double.MAX_VALUE
			else cost(next, steer, false)
		}
	}

	private fun pitchFor(v: Vec3d, yaw: Float, want: Double) =
		(0..600).map { -60f + (it * 0.25f) }.minBy { pitch ->
			val err = glide(v, yaw, pitch).y - want
			(err * err) + (1.0E-7 * abs(pitch))
		}

	private fun bestPush(v: Vec3d, steer: Vec3d, strength: Double, up: Boolean): Push? {
		val topSpeed = if (underCap(v.horizontalLength())) Double.MAX_VALUE else v.horizontalLength()
		return PUSH_PITCHES.filter { up || it >= SMALL_TILT }.map { pitch ->
			fun costOf(yaw: Float): Double {
				val after = glide(v + pushVec(yaw, pitch, strength), yaw, pitch)
				return if (after.y < -0.8 || after.horizontalLength() > topSpeed) Double.MAX_VALUE
				else cost(after, steer, true)
			}
			val yaw = searchYaw(0.1f) { costOf(it) }
			Push(yaw, pitch, costOf(yaw))
		}.minBy { it.cost }.takeIf { it.cost < Double.MAX_VALUE }
	}

	private fun pushVec(yaw: Float, pitch: Float, strength: Double) = Vec3d.fromPolar(pitch, yaw) * strength

	private fun bandSeekPitch(m: Vec3d, y: Double, yaw: Float, wantVy: Double) =
		(y.floorToInt() - 3..y.floorToInt() + 4)
			.map { (it + 0.995 - y + 0.0784) / 1.98 }
			.sortedBy { abs(it - wantVy) }
			.firstNotNullOfOrNull { want ->
				pitchFor(m, yaw, want).takeIf { abs(glide(m, yaw, it).y - want) < 0.04 }
			}

	private fun glide(v: Vec3d, yaw: Float, pitch: Float): Vec3d {
		val pr = pitch.toDouble().toRadian()
		val ahead = Vec3d.fromPolar(0f, yaw)
		val hs = v.horizontalLength()
		val cp = cos(pr).sq
		val fall = v.y + (0.08 * (-1.0 + (cp * 0.75)))
		val dive = if (fall < 0.0) fall * -0.1 * cp else 0.0
		val lift = if (pr < 0.0) hs * -sin(pr) * 0.04 else 0.0
		val flown = (v + (ahead * (dive - lift))).withAxis(Direction.Axis.Y, fall + dive + (lift * 3.2))
		return (flown + ((ahead * hs) - flown).multiply(0.1, 0.0, 0.1)).multiply(0.99, 0.98, 0.99)
	}

	private object OldTrig {
		private val TABLE = FloatArray(65536) { sin(it * Math.PI * 2.0 / 65536.0).toFloat() }

		fun sin(value: Float) = TABLE[(value * 10430.378f).toInt() and 0xFFFF]

		fun cos(value: Float) = TABLE[((value * 10430.378f) + 16384.0f).toInt() and 0xFFFF]
	}
}
