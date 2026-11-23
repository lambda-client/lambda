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

package com.lambda.gametest.pathing

import com.lambda.config.automation.AutomationConfig
import com.lambda.config.blocks.PathingConfig
import com.lambda.config.blocks.RotationConfig
import com.lambda.context.Automated
import com.lambda.gametest.framework.TestBed
import com.lambda.gametest.framework.expect
import com.lambda.gametest.framework.fail
import com.lambda.pathing.api.PathingService
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.search.plan.PublishedPath
import com.lambda.pathing.session.PathingRequest
import com.lambda.pathing.session.PathingSession.State
import com.lambda.pathing.session.Telemetry
import net.minecraft.util.math.Vec3d
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

internal const val STRICT_DRIFT = 2.0E-6
internal const val EXECUTOR_DRIFT = 1.7E-5

internal val NO_RECOVERY = 0..0
internal val ANY_RECOVERIES = 0..Int.MAX_VALUE

internal fun settings(
	rotation: RotationConfig = AutomationConfig.DEFAULT.rotationConfig,
	pathing: (PathingConfig) -> PathingConfig = { it },
): Automated = object : Automated by AutomationConfig.DEFAULT {
	override val pathingConfig = pathing(AutomationConfig.DEFAULT.pathingConfig)
	override val rotationConfig = rotation
}

internal fun horizon(frames: Int): Automated = settings { base ->
	object : PathingConfig by base {
		override val maxFrames = frames
	}
}

internal class BodySample(val position: Vec3d, val onGround: Boolean, val rising: Boolean)

internal class Walk(
	private val bed: TestBed,
	val goal: Stance,
	private val config: PathingConfig,
	private val request: PathingRequest,
	private val stale: PublishedPath?,
) {
	private val publications = ArrayList<PublishedPath>()
	private val samples = ArrayList<BodySample>()

	var ticks = 0
		private set

	val state: State get() = PathingService.status
	val telemetry: Telemetry get() = PathingService.telemetry
	val finished: Boolean get() = request.done

	init {
		observe()
	}

	fun step() {
		bed.tick()
		ticks++
		observe()
	}

	fun run(ticks: Int) {
		repeat(ticks) { if (!finished) step() }
	}

	fun await(limit: Int, what: String, condition: Walk.() -> Boolean) {
		repeat(limit) {
			if (condition()) return
			if (finished) fail("the walk ended before $what: ${describe()}")
			step()
		}
		expect(condition()) { "$what did not happen within $limit ticks: ${describe()}" }
	}

	fun finish(within: Int, drift: Double = STRICT_DRIFT, recoveries: IntRange = NO_RECOVERY): WalkResult {
		val limit = ticks + within
		while (!finished && ticks < limit) step()
		val result = WalkResult(goal, state, ticks, telemetry, publications.toList(), samples.toList())
		bed.note(result.summary())
		expect(finished) { "still walking after $within ticks: ${describe()}" }
		expect(result.state is State.Complete) { "ended ${result.state}: ${describe()}" }
		result.expectAtGoal(if (config.touchArrival) config.touchRestRadius else config.goalRadius)
		expect(result.telemetry.maxDeviation <= drift) { "replay deviated ${result.telemetry.maxDeviation}, allowed $drift" }
		expect(result.telemetry.recoveries in recoveries) { "recovered ${result.telemetry.recoveries} times, expected $recoveries" }
		return result
	}

	private fun observe() {
		telemetry.published?.let { published -> if (published !== stale && publications.none { it === published }) publications += published }
		samples += bed.player { BodySample(Vec3d(it.x, it.y, it.z), it.isOnGround, it.velocity.y > TAKEOFF_SPEED) }
	}

	private fun describe(): String = buildString {
		append("state=").append(state).append(" ticks=").append(ticks)
		samples.lastOrNull()?.let { append(" body=").append(it.position) }
		telemetry.published?.let {
			append(" tape=").append(it.plan.tape.frameCount)
			append(" routeGoal=").append(it.route.goal)
			append(" partial=").append(it.partial)
			append(" sequence=").append(it.publicationSequence)
		}
		PathingService.world?.let { append(" revision=").append(it.revision).append(" derived=").append(it.sectionsDerived) }
	}

	private companion object {
		const val TAKEOFF_SPEED = 0.2
	}
}

internal class WalkResult(
	val goal: Stance,
	val state: State,
	val ticks: Int,
	val telemetry: Telemetry,
	val publications: List<PublishedPath>,
	val samples: List<BodySample>,
) {
	val rest: Vec3d get() = samples.last().position

	val movements: Map<MovementId, Int>
		get() = publications.flatMap { it.route.edges }.map { Triple(it.from, it.to, it.movement) }.distinct().groupingBy { it.third }.eachCount()

	val jumps: Int
		get() = samples.zipWithNext().count { (before, after) -> before.onGround && !after.onGround && after.rising }

	fun summary(): String {
		val last = publications.lastOrNull()
		return "ticks=$ticks frames=${last?.plan?.tape?.frameCount ?: 0} firstPlan=${publications.firstOrNull()?.planMillis ?: 0}ms " +
			"drift=${"%.1e".format(telemetry.maxDeviation)} recoveries=${telemetry.recoveries} holds=${telemetry.holds} " +
			"pushes=${telemetry.pushes} jumps=$jumps moves=${movements.mapKeys { it.key.key }}"
	}

	fun expectAtGoal(restRadius: Double) {
		val entered = samples.any {
			floor(it.position.x).toInt() == goal.x && floor(it.position.z).toInt() == goal.z && abs(it.position.y - goal.y) <= HEIGHT_SLACK
		}
		expect(entered) { "the body never entered the goal block $goal, it rests at $rest" }
		val offset = hypot(rest.x - (goal.x + 0.5), rest.z - (goal.z + 0.5))
		expect(offset <= restRadius + REST_SLACK && abs(rest.y - goal.y) <= HEIGHT_SLACK) {
			"the body rests at $rest, %.2f blocks from the goal $goal".format(offset)
		}
	}

	fun expectJumpEdge(rise: Int) = apply {
		val jumps = publications.flatMap { it.route.edges }.filter { it.movement == MovementId.JUMP }
		expect(jumps.any { it.to.y - it.from.y == rise }) { "no route used a jump rising $rise, jumps were ${jumps.map { "${it.from}->${it.to}" }.distinct()}" }
	}

	fun expectJumps(atLeast: Int) = apply {
		expect(jumps >= atLeast) { "the body jumped $jumps times, expected at least $atLeast" }
	}

	fun expectMovement(movement: MovementId) = apply {
		expect(movement in movements) { "no route used ${movement.key}, used ${movements.keys.map { it.key }}" }
	}

	fun expectMovingSplices() = apply {
		expect(publications.any { it.spliceFrames.isNotEmpty() }) { "no tape was spliced from several control segments" }
		for (publication in publications) {
			val stopped = publication.spliceFrames.filter { publication.plan.frames[it - 1].state.velocity.horizontalLength() <= MOVING_SPEED }
			expect(stopped.isEmpty()) { "a splice discarded momentum at frames $stopped" }
		}
	}

	private companion object {
		const val HEIGHT_SLACK = 1.0
		const val REST_SLACK = 0.05
		const val MOVING_SPEED = 0.012
	}
}

internal fun TestBed.startWalk(goal: Stance, settings: Automated = AutomationConfig.DEFAULT, fresh: Boolean = true): Walk {
	val stale = PathingService.telemetry.published
	val request = client {
		if (fresh) PathingService.clear()
		PathingRequest(settings, goal).also { it.submit() }
	}
	return Walk(this, goal, settings.pathingConfig, request, stale)
}

internal fun TestBed.walk(
	goal: Stance,
	within: Int,
	settings: Automated = AutomationConfig.DEFAULT,
	drift: Double = STRICT_DRIFT,
	recoveries: IntRange = NO_RECOVERY,
): WalkResult = startWalk(goal, settings).finish(within, drift, recoveries)

internal fun TestBed.standOnDeck(yaw: Float = 0f, pitch: Float = 0f) = stand(0.5, 100.0, 0.5, yaw, pitch)
