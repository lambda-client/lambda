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

package com.lambda.module.modules.render

import com.lambda.Lambda.mc
import com.lambda.config.Group
import com.lambda.config.blocks.WorldLineSettings
import com.lambda.config.editSetting
import com.lambda.config.hide
import com.lambda.config.settings.collections.setSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.builder.polyline
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.graphics.util.DynamicAABB.Companion.interpolatedBox
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.EntityUtils.projectileEntityMap
import com.lambda.util.ProjectilePath
import com.lambda.util.ProjectileSimulator.launches
import com.lambda.util.ProjectileSimulator.mobLaunch
import com.lambda.util.ProjectileSimulator.simulate
import com.lambda.util.extension.prevPos
import com.lambda.util.extension.tickDelta
import com.lambda.util.extension.tickDeltaF
import com.lambda.util.math.lerp
import com.lambda.util.math.minus
import com.lambda.util.math.plus
import com.lambda.util.math.setAlpha
import com.lambda.util.math.times
import net.minecraft.entity.LivingEntity
import net.minecraft.entity.mob.MobEntity
import net.minecraft.entity.projectile.FireworkRocketEntity
import net.minecraft.entity.projectile.FishingBobberEntity
import net.minecraft.entity.projectile.LlamaSpitEntity
import net.minecraft.entity.projectile.ProjectileEntity
import net.minecraft.entity.projectile.ShulkerBulletEntity
import net.minecraft.util.Arm
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import java.awt.Color

@Suppress("unused")
object Trajectories : Module(
	name = "Trajectories",
	description = "Shows where thrown items and projectiles will fly and land",
	tag = ModuleTag.RENDER
) {
	private const val SOURCE_GROUP = "Sources"
	private const val HIGHLIGHT_GROUP = "Entity Highlight"
	private const val COLOR_GROUP = "Colors"
	private const val LINE_GROUP = "Line"
	private const val MARKER_SIZE = 0.25
	private const val MARKER_THICKNESS = 0.01
	private const val HAND_OFFSET = 0.16
	private const val START_FRACTION = 0.25
	private const val MIN_START_DISTANCE = 0.25
	private val UNSUPPORTED_ENTITIES =
		setOf(
			FireworkRocketEntity::class.java.simpleName,
			FishingBobberEntity::class.java.simpleName,
			LlamaSpitEntity::class.java.simpleName,
			ShulkerBulletEntity::class.java.simpleName
		)
	private val FIRED_ENTITIES = (projectileEntityMap - UNSUPPORTED_ENTITIES).values.toSet()

	@Group(SOURCE_GROUP) private val held by boolSetting("Held Item", true, "Predicts the throw of the item you are holding")
	@Group(SOURCE_GROUP) private val others by boolSetting("Other Players", false, "Predicts the throws of the items other players are holding")
	@Group(SOURCE_GROUP) private val mobs by boolSetting("Mobs", false, "Predicts the shots mobs are about to take at players with bows, crossbows and tridents")
	@Group(SOURCE_GROUP) private val fired by boolSetting("Fired Projectiles", true, "Predicts projectiles that are already flying")
	@Group(SOURCE_GROUP) private val firedEntities by setSetting("Fired Entities", FIRED_ENTITIES, FIRED_ENTITIES, "Which flying projectiles to predict") { fired }
	@Group(SOURCE_GROUP) private val maxTicks by intSetting("Max Ticks", 300, 20..1000, 10, "How far ahead to simulate")

	@Group(HIGHLIGHT_GROUP) private val highlightEntities by boolSetting("Highlight Entities", true, "Draws the hitbox of the entity a projectile will hit")
	@Group(HIGHLIGHT_GROUP) private val highlightSelf by boolSetting("Self", false, "Also draws your own hitbox when a projectile will hit you") { highlightEntities }

	@Group(COLOR_GROUP) private val heldColor by colorSetting("Held Color", Color(255, 90, 135)) { held }
	@Group(COLOR_GROUP) private val othersColor by colorSetting("Other Players Color", Color(255, 170, 80)) { others }
	@Group(COLOR_GROUP) private val mobsColor by colorSetting("Mobs Color", Color(255, 225, 100)) { mobs }
	@Group(COLOR_GROUP) private val firedColor by colorSetting("Fired Color", Color(190, 120, 255)) { fired }
	@Group(COLOR_GROUP) private val entityColor by colorSetting("Entity Hit Color", Color(255, 60, 60))
	@Group(COLOR_GROUP) private val fillAlpha by doubleSetting("Fill Alpha", 0.15, 0.0..1.0, 0.05)

	private val depthTest by boolSetting("Depth Test", false, "Hides renders behind terrain")
	@Group(LINE_GROUP) private val lineConfig by configBlock(WorldLineSettings(this))
		.withEdits {
			::screenWidthSetting.editSetting { defaultValue(0.3f) }
			hide(::color)
		}

	private var flying = emptyList<ProjectilePath>()

	init {
		listen<TickEvent.Pre> {
			flying =
				if (!fired) emptyList()
				else world.entities
					.filterIsInstance<ProjectileEntity>()
					.filter { projectileEntityMap[it.javaClass.simpleName] in firedEntities }
					.mapNotNull { simulate(it, maxTicks) }
		}

		onDisableUnsafe { flying = emptyList() }

		immediateRenderer("Trajectories Renderer", depthTest = { depthTest }) {
			runSafe {
				if (held) throws(player).forEach { draw(it, heldColor) }
				if (others) {
					world.players
						.filter { it !== player }
						.flatMap { throws(it) }
						.forEach { draw(it, othersColor) }
				}
				if (mobs) {
					world.entities
						.filterIsInstance<MobEntity>()
						.forEach { mob ->
							val launch = mobLaunch(mob, mc.tickDeltaF) ?: return@forEach
							draw(simulate(launch, mob, maxTicks), mobsColor)
						}
				}
				flying.forEach { draw(it, firedColor) }
			}
		}
	}

	private fun SafeContext.throws(shooter: LivingEntity): List<ProjectilePath> {
		val mainLaunches = launches(shooter.mainHandStack, shooter)
		val launches = mainLaunches.ifEmpty { launches(shooter.offHandStack, shooter) }
		val arm =
			if (mainLaunches.isEmpty()) shooter.mainArm.opposite
			else shooter.mainArm
		val side =
			if (arm == Arm.RIGHT) HAND_OFFSET
			else -HAND_OFFSET
		val hand = shooter.getRotationVector(0f, shooter.yaw + 90f) * side
		val interpolation = lerp(mc.tickDelta, shooter.prevPos, shooter.pos) - shooter.pos
		return launches.map { launch ->
			val path = simulate(launch.copy(position = launch.position + interpolation), shooter, maxTicks)
			path.copy(points = path.points.startingFrom(hand))
		}
	}

	private fun List<Vec3d>.startingFrom(hand: Vec3d): List<Vec3d> {
		val travelled = zipWithNext { from, to -> from.distanceTo(to) }.runningFold(0.0, Double::plus)
		val length = travelled.last()
		if (length == 0.0) return this

		val shifted = mapIndexed { index, point -> point + (hand * (1.0 - (travelled[index] / length))) }
		val start = maxOf(START_FRACTION, MIN_START_DISTANCE / travelled[1]).coerceAtMost(1.0)
		return listOf(lerp(start, shifted[0], shifted[1])) + shifted.drop(1)
	}

	private fun RenderBuilder.draw(path: ProjectilePath, color: Color) {
		val entity = path.hitEntity
		val drawColor =
			if (entity != null) entityColor
			else color
		polyline(path.points, drawColor, lineConfig.width)

		val target = entity?.takeIf { highlightEntities && (highlightSelf || it !== mc.player) }?.interpolatedBox
			?: (path.hit as? BlockHitResult)?.let(::marker)
			?: return
		box(target, lineConfig) {
			colors(drawColor.setAlpha(fillAlpha), drawColor)
		}
	}

	private fun marker(hit: BlockHitResult): Box {
		fun extent(offset: Int) =
			if (offset == 0) MARKER_SIZE
			else MARKER_THICKNESS

		val side = hit.side
		return Box(hit.pos, hit.pos)
			.expand(extent(side.offsetX), extent(side.offsetY), extent(side.offsetZ))
	}
}
