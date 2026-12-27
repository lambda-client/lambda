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

@file:Suppress("unused")

package com.lambda.task

import com.lambda.config.ClientConfig.verboseDebug
import com.lambda.context.SafeContext
import com.lambda.event.EventFlow.unsubscribe
import com.lambda.event.EventFlow.updateListenerSorting
import com.lambda.event.Muteable
import com.lambda.event.OwnerPriority
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.task.tasks.wrappers.withRecovery
import com.lambda.threading.runSafe
import com.lambda.util.CommunicationUtils.logError
import com.lambda.util.Nameable
import kotlin.time.DurationUnit
import kotlin.time.toDuration

@DslMarker
annotation class TaskMarker

abstract class Task<R> : Nameable, Muteable, OwnerPriority {
	var state =
		if (this is RootTask) State.Running
		else State.Init
		private set
	var age = 0
		private set

	var parent: Task<*>? = null
		private set
	private var owner: OwnerPriority? = null
	override val ownerPriority: Int
		get() = owner?.ownerPriority ?: parent?.ownerPriority ?: 0
	val subTasks = mutableListOf<Task<*>>()
	private var pausesParent = false
	private var pausingSubTasks = 0
		set(value) {
			field = value.coerceAtLeast(0)
			if (field > 0 && state == State.Running) state = State.Paused
			else if (field == 0 && state == State.Paused) state = State.Running
		}
	private val depth: Int get() = parent?.depth?.plus(1) ?: 0
	val size: Int get() = subTasks.sumOf { it.size } + 1

	override val isMuted
		get() = state == State.Paused || state == State.Init
	val isActive
		get() = state == State.Running || state == State.Paused
	val isRunning: Boolean
		get() = state == State.Running || subTasks.any { it.isRunning }

	open val isInvisible = false

	private val successCallbacks = mutableListOf<SafeContext.(R) -> Unit>()
	private val completionCallbacks = mutableListOf<SafeContext.() -> Unit>()
	private val failureCallbacks = mutableListOf<SafeContext.(Throwable) -> Unit>()

	val duration: String
		get() =
			(age * 50).toDuration(DurationUnit.MILLISECONDS).toComponents { days, hours, minutes, seconds, nanoseconds ->
				"${"%03d".format(days)}:${"%02d".format(hours)}:${"%02d".format(minutes)}:${"%02d".format(seconds)}.${"${nanoseconds / 1_000_000}".take(2)}"
			}

	enum class State {
		Init,
		Running,
		Paused,
		Cancelled,
		Failed,
		Completed;
	}

	init {
		listen<TickEvent.Pre>({ Int.MAX_VALUE }) { age++ }
	}

	@TaskMarker
	context(parentTask: Task<*>)
	fun start(pauseParent: Boolean = true) =
		this.execute(parentTask, pauseParent)

	/**
	 * Executes the current task as a subtask of the specified owner task.
	 *
	 * This method adds the current task to the owner's subtasks, sets the parent relationship,
	 * logs the execution details, and invokes the necessary lifecycle hooks. Additionally,
	 * it manages the state of the parent task and starts any required listeners for execution.
	 *
	 * @param parent The parent task that will execute this task as a sub task. Must not be the same as this task.
	 * @param pauseParent Defines whether the parent task should be paused during the execution of this task. Defaults to `true`.
	 * @return The current task instance as a `Task<Result>` to support chaining or further configuration.
	 * @throws IllegalArgumentException if the owner task is the same as the task being executed.
	 */
	@TaskMarker
	fun execute(
		parent: Task<*>,
		pauseParent: Boolean = true,
		owner: OwnerPriority? = null
	): Task<R> =
		apply {
	    	require(parent != this) { "Cannot execute a task as a sub task of itself" }
	    	if (state != State.Init) return@apply
			if (this@Task is RootTask) return@apply
	    	parent.subTasks.add(this)
	    	this@Task.parent = parent
			this@Task.owner = owner
			if (ownerPriority != 0) updateListenerSorting()
	    	if (pauseParent && parent !is RootTask) {
				pausesParent = true
				parent.pausingSubTasks++
		    }
			state = State.Running
	    	runSafe {
				runCatching {
					onStart()
				}.onFailure {
					failure(it)
				}
			}
	    }

	/**
	 * Invoked when the task starts execution.
	 *
	 * This method serves as a lifecycle hook and can be overridden to define
	 * custom behavior or initialization steps necessary before the task begins.
	 * It provides a `SafeContext` to access relevant context-sensitive properties
	 * or actions safely.
	 *
	 * By default, this method does not contain any logic. Subclasses may override
	 * it to implement specific functionality, such as logging, resource allocation,
	 * or preparing preconditions for task execution.
	 */
	@TaskMarker
	protected open fun SafeContext.onStart() {}

	/**
	 * This function is called when the task is canceled.
	 * It can be overridden for tasks that need to perform cleanup operations,
	 * such as cancelling a block breaking progress, releasing resources,
	 * or stopping any ongoing operations that were started by the task.
	 */
	@TaskMarker
	protected open fun SafeContext.onCancel() {}

	@TaskMarker
	protected fun success(result: R) {
		if (state != State.Running && state != State.Paused) return
		if (this is RootTask) return
		unsubscribe()
		state = State.Completed
		cancelSubTasks()

		parent?.onSubTaskSuccess(this)
		parent?.onSubTaskCompletion(this)

		runSafe {
			successCallbacks.forEach { it.invoke(this, result) }
			completionCallbacks.forEach { it.invoke(this) }
		}

		parent?.subTasks?.remove(this)
	}

	@TaskMarker
	protected fun Task<Unit>.success() {
		success(Unit)
	}

	@TaskMarker
	protected fun failure(
		e: Throwable,
		stacktrace: MutableList<Task<*>> = mutableListOf(),
	) {
		if (state != State.Running && state != State.Paused) return
		if (this is RootTask) return
		unsubscribe()
		state = State.Failed
		cancelSubTasks()
		stacktrace.add(this)

		parent?.onSubTaskFailure(this, e)
			?: run {
				if (!verboseDebug) return@run
				logError(
					buildString {
						val first = stacktrace.firstOrNull() ?: return@buildString
						append("${first.name} failed: ${e.message}\n")
						stacktrace.drop(1).forEach {
							append("  -> ${it.name}\n")
						}
					}
				)
			}
		parent?.onSubTaskCompletion(this)

		runSafe {
			failureCallbacks.forEach { it.invoke(this, e) }
			completionCallbacks.forEach { it.invoke(this) }
		}

		parent?.subTasks?.remove(this)
	}

	@TaskMarker
	protected fun failure(message: String) = failure(IllegalStateException(message))

	@TaskMarker
	fun cancel() = internalCancel(true)

	@TaskMarker
	private fun internalCancel(removeFromParent: Boolean = true) {
		if (state != State.Running && state != State.Paused) return
		cancelSubTasks()
		if (this is RootTask) return
		unsubscribe()
		state = State.Cancelled
		runSafe {
			onCancel()
			completionCallbacks.forEach { it.invoke(this) }
		}

		parent?.onSubTaskCompletion(this)
		if (removeFromParent) parent?.subTasks?.remove(this)
	}

	@TaskMarker
	private fun cancelSubTasks() {
		subTasks.toList().forEach { it.internalCancel(removeFromParent = false) }
		subTasks.clear()
	}

	@TaskMarker
	fun pause() {
		subTasks.forEach { it.pause() }
		if (state == State.Running) state = State.Paused
	}

	@TaskMarker
	fun activate() {
		subTasks.forEach { it.activate() }
		if (state == State.Paused && pausingSubTasks == 0) state = State.Running
	}

	private fun releaseParent() {
		if (!pausesParent) return
		pausesParent = false
		parent?.pausingSubTasks--
	}

	@TaskMarker
	protected open fun onSubTaskSuccess(subTask: Task<*>) {}

	@TaskMarker
	protected open fun onSubTaskFailure(subTask: Task<*>, cause: Throwable) {
		failure(cause)
	}

	@TaskMarker
	protected open fun onSubTaskCompletion(subTask: Task<*>) {
		subTask.releaseParent()
	}

	/**
	 * Registers a callback for if the task succeeds.
	 */
	@TaskMarker
	fun onSuccess(callback: SafeContext.(R) -> Unit): Task<R> {
		successCallbacks.add(callback)
		return this
	}

	/**
	 * Registers a callback for if the task fails.
	 *
	 * This could be mistaken for [withRecovery] which is used to wrap the given task with another task that runs a recovery task if this one fails.
	 */
	@TaskMarker
	fun onFailure(callback: SafeContext.(Throwable) -> Unit): Task<R> {
		failureCallbacks.add(callback)
		return this
	}

	/**
	 * Registers a callback for when the task completes.
	 *
	 * This is called regardless of whether the task succeeds or fails.
	 */
	@TaskMarker
	fun onCompletion(callback: SafeContext.() -> Unit): Task<R> {
		completionCallbacks.add(callback)
		return this
	}

	override fun toString() = taskTree()

	fun taskTree(showInvisible: Boolean = false) =
		buildString { appendTaskTree(this@Task, showInvisible = showInvisible) }

	private fun StringBuilder.appendTaskTree(
		task: Task<*>,
		level: Int = 0,
		maxEntries: Int = 10,
		showInvisible: Boolean = false
	) {
		if (task.state == State.Cancelled) return
		if (!showInvisible && task.isInvisible) {
			task.displaySubTasks(false).forEach {
				appendTaskTree(it, level, maxEntries, false)
			}
			return
		}
		appendLine("${" ".repeat(level * 4)}${task.name}" + if (task !is RootTask) " [${task.state.name}] $duration" else "")
		val subTasks = task.displaySubTasks(showInvisible)
		val left = subTasks.size - maxEntries
		if (left > 0) {
			appendLine("${" ".repeat((level + 1) * 4)}...and $left more tasks")
		}
		subTasks.takeLast(maxEntries).forEach {
			appendTaskTree(it, level + 1, maxEntries, showInvisible)
		}
	}

	private fun Task<*>.displaySubTasks(showInvisible: Boolean): List<Task<*>> =
		subTasks.flatMap { subTask ->
			when {
				subTask.state == State.Cancelled -> emptyList()
				!showInvisible && subTask.isInvisible -> subTask.displaySubTasks(false)
				else -> listOf(subTask)
			}
		}
}

typealias TaskGenerator<R, R2> = SafeContext.(R) -> Task<R2>
typealias TaskOrNullGenerator<R, R2> = SafeContext.(R) -> Task<R2>?

typealias TaskSupplier<R> = SafeContext.() -> Task<R>
typealias TaskOrNullSupplier<R> = SafeContext.() -> Task<R>?