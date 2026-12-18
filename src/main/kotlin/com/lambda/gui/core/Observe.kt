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

package com.lambda.gui.core

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SnapshotMutationPolicy
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.lambda.context.SafeContext
import com.lambda.threading.runSafe
import net.minecraft.item.ItemStack

val LocalShown = compositionLocalOf { true }
val LocalPresence = staticCompositionLocalOf { { 1f } }
internal val LocalObservations = staticCompositionLocalOf<Observations> { error("observe was called outside the interface") }

@Composable
fun <T> observe(
	equals: (T, T) -> Boolean = { a, b -> a == b },
	read: () -> T
): State<T> {
	val observations = LocalObservations.current
	val observation = remember { Observation(equals, read) }
	observation.equality = equals
	observation.read = read
	DisposableEffect(observations) {
		observations.active += observation
		onDispose { observations.active -= observation }
	}
	return observation.state
}

@Composable
fun <T> observeSafe(
	equals: (T?, T?) -> Boolean = { a, b -> a == b },
	read: SafeContext.() -> T
): State<T?> = observe(equals) { runSafe(read) }

@Composable
fun observeStack(read: () -> ItemStack): State<ItemStack> {
	val snapshot = remember { StackSnapshot() }
	return observe({ a, b -> a === b }) { snapshot.of(read()) }
}

@Composable
fun observeStacks(read: () -> List<ItemStack>): State<List<ItemStack>> {
	val snapshot = remember { StacksSnapshot() }
	return observe({ a, b -> a === b }) { snapshot.of(read()) }
}

private class StackSnapshot {
	private var last = ItemStack.EMPTY

	fun of(live: ItemStack): ItemStack =
		if (ItemStack.areEqual(live, last)) last
		else live.copy().also { last = it }
}

private class StacksSnapshot {
	private var last = emptyList<ItemStack>()

	fun of(live: List<ItemStack>) =
		if (live.size == last.size && live.indices.all { ItemStack.areEqual(live[it], last[it]) }) last
		else live.map { it.copy() }.also { last = it }
}

internal class Observation<T>(
	var equality: (T, T) -> Boolean = { a, b -> a == b },
	var read: () -> T
) {
	val state =
		mutableStateOf(
			read(),
			object : SnapshotMutationPolicy<T> {
				override fun equivalent(a: T, b: T) = equality(a, b)
			}
		)

	fun refresh() {
		state.value = read()
	}
}

internal class Observations {
	val active = ArrayList<Observation<*>>()

	fun refresh() = active.forEach { it.refresh() }
}
