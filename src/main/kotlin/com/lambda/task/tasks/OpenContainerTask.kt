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

package com.lambda.task.tasks

import baritone.api.pathing.goals.GoalNear
import com.lambda.context.Automated
import com.lambda.event.events.InventoryEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.PlacedContainer
import com.lambda.interaction.handler.handlers.BaritoneHandler
import com.lambda.interaction.handler.handlers.ContainerHandler.accessedPlacedContainer
import com.lambda.interaction.manager.managers.rotating.rotationRequest
import com.lambda.task.Task
import com.lambda.task.TaskMarker
import com.lambda.threading.withSafeAutomated
import com.lambda.util.TickTimer
import com.lambda.util.player.RotationUtils.lookAtBlock
import com.lambda.util.world.raycast.RayCastUtils.blockResult
import net.minecraft.screen.ScreenHandler
import net.minecraft.util.Hand
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction

@TaskMarker
context(automated: Automated)
fun openContainer(
    blockPos: BlockPos,
    sides: Set<Direction> = Direction.entries.toSet()
) = OpenContainerTask(blockPos, sides, automated) { it }

@TaskMarker
@JvmName("openTypedContainer")
context(automated: Automated)
inline fun <reified T : PlacedContainer> openContainer(
    blockPos: BlockPos,
    sides: Set<Direction> = Direction.entries.toSet()
) = OpenContainerTask(blockPos, sides, automated) {
    accessedPlacedContainer?.takeIf { blockPos in it.positions } as? T
}

// TODO: Open containers found in the world (built with empty stacks until they're opened) instead of a position and a
//  result callback, once PlacedContainer is generic over an enum of types
class OpenContainerTask<R : Any> @TaskMarker @PublishedApi internal constructor(
    private val blockPos: BlockPos,
    private val sides: Set<Direction>,
    automated: Automated,
    private val result: (ScreenHandler) -> R?
) : Task<R>(), Automated by automated {
    override val name get() = "${containerState.description()} at ${blockPos.toShortString()}"

    private var screenHandler: ScreenHandler? = null
    private var containerState = State.Scoping

    private val retryTimer = TickTimer()
    private var interactions = 0

    enum class State {
        Pathing,
        Scoping,
        Opening,
        SlotLoading;

        fun description() = when (this) {
            Pathing -> "Pathing closer"
            Scoping -> "Waiting for scope"
            Opening -> "Opening container"
            SlotLoading -> "Waiting for slots to load"
        }
    }

    init {
        onCompletion { BaritoneHandler.cancel(this@OpenContainerTask) }

        listen<InventoryEvent.Open> {
            if (containerState != State.Opening) return@listen

            screenHandler = it.screenHandler
            containerState = State.SlotLoading
        }

        listen<InventoryEvent.Close> {
            if (screenHandler != it.screenHandler) return@listen

            containerState = State.Scoping
            screenHandler = null
        }

        listen<InventoryEvent.FullUpdate> {
            if (containerState != State.SlotLoading) return@listen

            screenHandler?.let { handler ->
                result(handler)?.let { success(it) }
                    ?: failure("No matching container was indexed at ${blockPos.toShortString()}")
            }
        }

        listen<TickEvent.Pre> {
            if (containerState == State.Opening) {
                retryTimer.tick()
                if (retryTimer.hasSurpassed(10)) {
                    retryTimer.reset()
                    containerState = State.Scoping
                }
                return@listen
            }

            if (containerState != State.Scoping && containerState != State.Pathing) return@listen

            val checkedHit = withSafeAutomated { lookAtBlock(blockPos, sides) }
                ?: run {
                    containerState = State.Pathing
                    if (!BaritoneHandler.isActive) BaritoneHandler.setGoalAndPath(GoalNear(blockPos, 3), this@OpenContainerTask)
                    return@listen
                }
            if (interactConfig.rotate && !rotationRequest { rotation(checkedHit.rotation) }.submit().done) return@listen

            interaction.interactBlock(player, Hand.MAIN_HAND, checkedHit.hit.blockResult ?: return@listen)
            player.swingHand(Hand.MAIN_HAND)

            containerState = State.Opening
            if (++interactions > MAX_OPEN_ATTEMPTS) {
                failure("Failed to open container at ${blockPos.toShortString()} after $interactions attempts")
                return@listen
            }
        }
    }

    companion object {
        private const val MAX_OPEN_ATTEMPTS = 20
    }
}
