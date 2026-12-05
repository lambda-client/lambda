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

package com.lambda.threading

import com.lambda.Lambda.mc
import com.lambda.context.Automated
import com.lambda.context.AutomatedSafeContext
import com.lambda.context.SafeContext
import com.lambda.event.EventFlow
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.future.await
import kotlinx.coroutines.launch
import java.util.PriorityQueue
import java.util.concurrent.CompletableFuture

/**
 * Runs the [block] in a safe context.
 *
 * A context is considered safe when all the following properties are not null:
 * - [SafeContext.world]
 * - [SafeContext.player]
 * - [SafeContext.interaction]
 * - [SafeContext.connection]
 */
inline fun <T> runSafe(block: SafeContext.() -> T): T? =
    SafeContext.create()?.run(block)

/**
 * Runs the [block] in an automated context, using the [SafeContext] already in scope.
 *
 * The context contains various settings for various systems.
 */
context(safeContext: SafeContext)
inline fun <T> Automated.withSafeAutomated(automated: Automated = this, block: AutomatedSafeContext.() -> T): T =
    AutomatedSafeContext.create(safeContext, automated).run(block)

/**
 * Runs the [block] in an automated context, creating a [SafeContext] first.
 *
 * The context contains various settings for various systems.
 */
inline fun <T> Automated.runSafeAutomated(block: AutomatedSafeContext.() -> T): T? {
    return AutomatedSafeContext.create(SafeContext.create() ?: return null, this).run(block)
}

/**
 * Runs the [block] in a coroutine.
 *
 * Writing to game data is discouraged as it may cause race conditions.
 */
inline fun runConcurrent(scheduler: CoroutineDispatcher = Dispatchers.Default, crossinline block: suspend CoroutineScope.() -> Unit) =
    EventFlow.lambdaScope.launch(scheduler) {
        block()
    }

inline fun runIO(crossinline block: suspend CoroutineScope.() -> Unit) =
    runConcurrent(Dispatchers.IO) {
        block()
    }

inline fun taskContext(crossinline block: suspend CoroutineScope.() -> Unit) =
    EventFlow.lambdaScope.launch {
        block()
    }

/**
 * Runs the [block] within a safe context in a coroutine.
 *
 * A context is considered safe when all the following properties are not null:
 * - [SafeContext.world]
 * - [SafeContext.player]
 * - [SafeContext.interaction]
 * - [SafeContext.connection]
 *
 * Writing to game data is discouraged as it may cause race conditions.
 */
inline fun runSafeConcurrent(crossinline block: suspend SafeContext.() -> Unit) {
    EventFlow.lambdaScope.launch {
        runSafe { block() }
    }
}

/**
 * Executes a given task before a new render tick begins.
 *
 * This function should only be used for synchronization of threads that wish to dispatch
 * to OpenGL.
 */
inline fun recordRenderCall(crossinline block: () -> Unit) {
    mc.execute { block() }
}

/**
 * Schedules or executes the [block] on the main thread.
 */
inline fun runGameScheduled(crossinline block: () -> Unit) {
    if (isOnRenderThread()) {
        block()
        return
    }

    mc.execute { block() }
}

/**
 * Schedules a task on the main thread within a safe context.
 *
 * A context is considered safe when all the following properties are not null:
 * - [SafeContext.world]
 * - [SafeContext.player]
 * - [SafeContext.interaction]
 * - [SafeContext.connection]
 */
inline fun runSafeGameScheduled(crossinline block: SafeContext.() -> Unit) {
    runGameScheduled { runSafe { block() } }
}

/**
 * Executes a given task on the game's main thread within a safe context
 * and blocks the coroutine until the task is completed.
 *
 * A context is considered safe when all the following properties are not null:
 * - [SafeContext.world]
 * - [SafeContext.player]
 * - [SafeContext.interaction]
 * - [SafeContext.connection]
 *
 * This function blocks until the task is completed.
 */
suspend inline fun <T> awaitMainThread(noinline block: SafeContext.() -> T) =
    CompletableFuture.supplyAsync({ runSafe { block() } }, mc).await() ?: throw IllegalStateException("Unsafe")

/**
 * Runs the [block] on the main thread within a safe context after [ticks] client ticks.
 *
 * Pending blocks are dropped when the world is left.
 */
fun runSafeInTicks(ticks: Int, block: SafeContext.() -> Unit) = TickScheduler.schedule(ticks, block)

private object TickScheduler {
    private class Scheduled(val due: Long, val order: Long, val block: SafeContext.() -> Unit)

    private val queue = PriorityQueue<Scheduled>(compareBy<Scheduled> { it.due }.thenBy { it.order })
    private var order = 0L

    init {
        listen<TickEvent.Post>({ Int.MIN_VALUE }) {
            while (queue.peek()?.let { it.due <= mc.uptimeInTicks } == true) queue.poll().block(this)
        }
        listenUnsafe<WorldEvent.Leave> { queue.clear() }
    }

    fun schedule(ticks: Int, block: SafeContext.() -> Unit) {
        queue += Scheduled(mc.uptimeInTicks + ticks, order++, block)
    }
}
