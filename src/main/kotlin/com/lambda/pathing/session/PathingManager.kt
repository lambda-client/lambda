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

package com.lambda.pathing.session

import com.lambda.Lambda
import com.lambda.Lambda.LOG
import com.lambda.config.automation.AutomationConfig
import com.lambda.config.blocks.PathingRenderConfig
import com.lambda.context.Automated
import com.lambda.context.AutomatedSafeContext
import com.lambda.context.SafeContext
import com.lambda.event.events.ConnectionEvent
import com.lambda.event.events.MovementEvent
import com.lambda.event.events.PacketEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.interaction.manager.Manager
import com.lambda.interaction.manager.managers.interacting.InteractManager
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.pathing.coarse.Heading
import com.lambda.pathing.find.BlockFinder
import com.lambda.pathing.goal.GoalWalker
import com.lambda.pathing.core.Stance
import com.lambda.pathing.goal.Goal
import com.lambda.pathing.debug.PlanningDiagnostics
import com.lambda.pathing.debug.ServerCorrections
import com.lambda.pathing.planning.PathingWorlds
import com.lambda.pathing.planning.resolveGoalStance
import com.lambda.pathing.session.PathingSession.State
import com.lambda.pathing.world.store.TerrainStores
import com.lambda.pathing.world.streaming.PathingWorld
import com.lambda.util.player.MovementUtils.update
import com.lambda.util.world.ChunkPacketLoadContext
import net.minecraft.network.packet.s2c.play.DeathMessageS2CPacket
import net.minecraft.util.Formatting
import net.minecraft.client.network.ClientPlayerEntity

object PathingManager : Manager<PathingRequest>(0) {

	private var session: PathingSession? = null

	private var leaseHolder: PathingSession? = null

	private var body: ClientPlayerEntity? = null

	@Volatile
	var renderConfig: PathingRenderConfig = AutomationConfig.DEFAULT.pathingRenderConfig
		private set

	val status: State get() = session?.state ?: State.Idle

	val telemetry: Telemetry get() = session?.telemetry() ?: Telemetry.EMPTY

	val diagnostics: PlanningDiagnostics? get() = session?.diagnostics

	@Volatile
	var hudWatching = false

	val isRouting: Boolean
		get() = session?.active == true || queuedRequest != null || waypointRoute.queuedWaypoints > 0

	private val spares = SpareJourneys()

	private val waypointRoute = WaypointRoute(spares)


	private var dead = false

	@Volatile
	private var deathMessage: String? = null

	private fun SafeContext.handleDeath(): Boolean {
		val message = deathMessage
		if (message == null && !player.isDead && player.health > 0f) {
			dead = false
			return false
		}
		deathMessage = null
		if (dead) return true
		dead = true
		val cause = listOfNotNull(message, player.damageTracker.deathMessage.string, player.recentDamageSource?.name?.let { "last damage: $it" })
			.mapNotNull { Formatting.strip(it)?.trim()?.ifBlank { null } }.distinct().joinToString("; ").ifBlank { "unknown cause" }
		val walk = session?.takeIf { it.active }
		if (walk != null) with(walk) { died(cause) }
		else LOG.info("The player died at {} with no walk running: {}", player.blockPos, cause)
		GoalWalker.cancel()
		BlockFinder.cancel()
		waypointRoute.drop()
		spares.dropWarm()
		spares.dropParked()
		return true
	}

	private fun SafeContext.followBody() {
		val previous = body
		if (previous === player) return
		body = player
		if (previous == null) return
		spares.dropParked()
		session?.takeIf { it.active }?.let { with(it) { fail("the player respawned or changed dimension") } }
		waypointRoute.drop()
	}

	fun SafeContext.retarget(request: PathingRequest, goal: Stance): Boolean {
		val walk = session?.takeIf { it.request === request } ?: return false
		return with(walk) { retarget(goal) }
	}

	val world: PathingWorld? get() = session?.journey?.world

	fun isFinished(request: PathingRequest): Boolean = queuedRequest !== request && session?.isFinished(request) ?: true

	internal fun stateOf(request: PathingRequest): State? = when {
		queuedRequest === request -> State.Settling(request.goal.toString())
		else -> session?.takeIf { it.request === request }?.state
	}

	val displayGoal: Goal? get() = session?.request?.display

	val requestedGoal: Stance? get() = session?.takeIf { it.active }?.request?.goal

	fun route(automated: Automated, waypoints: List<Stance>, display: Goal? = null, heading: Heading? = null): PathingRequest? {
		val rehearsed = session?.takeIf { it.active && it.rehearsal?.waypoints == waypoints }
		if (rehearsed != null) {
			rehearsed.performPending = true
			return rehearsed.request
		}
		return waypointRoute.start(automated, waypoints, display = display, heading = heading)
	}

	fun rehearse(automated: Automated, waypoints: List<Stance>): PathingRequest? =
		waypointRoute.start(automated, waypoints, rehearse = true)

	fun cancel() {
		waypointRoute.drop()
		session?.cancel()
	}

	fun clear() {
		spares.dropParked()
		waypointRoute.drop()
		session?.release()
		session = null
		releaseLeases()
	}

	override fun AutomatedSafeContext.handleRequest(request: PathingRequest) {
		if (!request.fresh) return
		if (dead || player.isDead) {
			LOG.warn("Ignored a pathing request toward {}: the player is dead", request.goal)
			return
		}

		if (request.goal != waypointRoute.expectedLeg) waypointRoute.drop()

		val goal = resolveGoalStance(player, request.goal)
		val previous = session
		var journey = previous?.takeJourney()
		if (previous?.active != true) {
			journey?.cancel()
			journey = spares.takeParked()
		}

		spares.takeWarm(goal)?.let { warmed ->
			journey?.cancel()
			journey = warmed
		}

		previous?.takeIf { it.active }?.dumpEvent("superseded", "a new request toward $goal replaced the session")
		previous?.release()
		if (journey != null && journey.goal != goal && journey.retarget(goal) != true) {
			journey.cancel()
			journey = null
		}

		val walk = PathingSession(request, journey, waypointRoute, spares)
		session = walk
		renderConfig = request.pathingRenderConfig

		with(walk) { start() }
	}

	init {
		listenUnsafe<ConnectionEvent.Disconnect> { event ->
			session?.takeIf { it.active }?.let { LOG.warn("Pathing stopped toward {}: the connection closed ({})", it.goal, event.reason.string) }
			clear()
			body = null
			PathingWorlds.clear()
			TerrainStores.close()
		}
		listenUnsafe<WorldEvent.BlockUpdate.Client> { event ->
			if (event.world.isClient && event.oldState != event.newState &&
				!ChunkPacketLoadContext.isActive()
			) {
				PathingWorlds.onBlockChanged(event.pos)
			}
		}
		listenUnsafe<PacketEvent.Receive.Pre> { event ->
			ServerCorrections.record(event.packet, Lambda.mc.player?.id)
			val packet = event.packet
			if (packet is DeathMessageS2CPacket && packet.playerId() == Lambda.mc.player?.id) deathMessage = packet.message().string
		}
		listenUnsafe<WorldEvent.ChunkEvent.Load> { event ->
			val pos = event.chunk.pos
			PathingWorlds.onChunkLoaded(pos.x, pos.z)
		}
		listenUnsafe<WorldEvent.ChunkEvent.Unload> { event ->
			val pos = event.chunk.pos
			val sections = event.chunk.sectionArray
			PathingWorlds.onChunkUnloaded(pos.x, pos.z, sections)
		}
		listen<TickEvent.Pre> {
			PathingWorlds.expire()
			if (handleDeath()) return@listen
			followBody()
			session?.let { with(it) { stopIfHungry() } }
			spares.expire()
			val walk = session
			updateLeases(walk)
			if (walk != null) with(walk) { tick() }
		}

		listen<TickEvent.Input.Post> {
			val walk = session ?: return@listen
			with(walk) { useForThisTick() }
		}

		listen<MovementEvent.InputUpdate>({ Int.MAX_VALUE - 1 }) { event ->
			val walk = session ?: return@listen
			val input = with(walk) { inputForThisTick() } ?: return@listen
			event.input.update(
				forward = input.forward,
				strafe = input.strafe,
				jump = input.jump,
				sneak = input.sneak,
				sprint = input.sprint,
			)
		}
	}

	private fun updateLeases(walk: PathingSession?) {
		val steering = walk?.takeIf { it.steersRotation }
		if (leaseHolder !== steering) releaseLeases()
		if (steering == null) return
		leaseHolder = steering
		RotationManager.lease(steering)
		if (steering.request.pathingConfig.openDoors) InteractManager.lease(steering) else InteractManager.release(steering)
	}

	private fun releaseLeases() {
		val held = leaseHolder ?: return
		RotationManager.release(held)
		InteractManager.release(held)
		leaseHolder = null
	}
}
