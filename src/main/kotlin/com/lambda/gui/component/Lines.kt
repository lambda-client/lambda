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

package com.lambda.gui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp

data class ScreenLine(
	val start: Offset,
	val end: Offset,
	val startColor: Color,
	val endColor: Color,
	val width: Dp
)

@Composable
fun ScreenLines(modifier: Modifier = Modifier, lines: () -> List<ScreenLine>) =
	Canvas(modifier.fillMaxSize()) {
		lines().forEach { line ->
			if (line.startColor == line.endColor) drawLine(line.startColor, line.start, line.end, line.width.toPx())
			else drawLine(Brush.linearGradient(listOf(line.startColor, line.endColor), line.start, line.end), line.start, line.end, line.width.toPx())
		}
	}
