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

package com.lambda.module.modules.hud

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment

private class Kept<T>(val key: String, var item: T, val visibility: MutableTransitionState<Boolean>)

@Composable
internal fun <T> ModuleListRows(
	rows: List<T>,
	keyOf: (T) -> String,
	animated: Boolean,
	spacing: Arrangement.Vertical,
	alignment: Alignment.Horizontal,
	row: @Composable (T) -> Unit
) {
	val kept =
		remember {
			rows.mapTo(ArrayList()) {
				Kept(keyOf(it), it, MutableTransitionState(true))
			}
		}
	val present = rows.map(keyOf).toSet()
	val previous = kept.associateBy { it.key }
	val next =
		rows.map { item ->
			val key = keyOf(item)
			previous[key]
				?.also { it.item = item }
				?: Kept(key, item, MutableTransitionState(false))
		}.toMutableList()
	if (animated) {
		kept.forEachIndexed { index, entry ->
			val leaving = entry.key !in present && (entry.visibility.currentState || !entry.visibility.isIdle)
			if (leaving) next.add(index.coerceAtMost(next.size), entry)
		}
	}
	kept.clear()
	kept.addAll(next)

	val edge =
		if (alignment == Alignment.End) 1
		else -1

	Column(verticalArrangement = spacing, horizontalAlignment = alignment) {
		next.forEach { entry ->
			key(entry.key) {
				if (!animated) Column(horizontalAlignment = alignment) { row(entry.item) }
				else {
					entry.visibility.targetState = entry.key in present
					AnimatedVisibility(
						visibleState = entry.visibility,
						enter = slideInHorizontally { it * edge } + expandVertically() + fadeIn(),
						exit = slideOutHorizontally { it * edge } + shrinkVertically() + fadeOut()
					) {
						Column(horizontalAlignment = alignment) { row(entry.item) }
					}
				}
			}
		}
	}
}
