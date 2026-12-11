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

package com.lambda.graphics.mc

data class TubeMotion(
	val head: Float = 0f,
	val aheadSpan: Float = 1f,
	val tailStart: Float = 0f,
	val front: Float = FAR,
	val now: Float = 0f,
	val firmSeconds: Float = 1f,
	val springHeld: Float = 0f,
	val springDrift: Float = 0f,
	val startFade: Float = 1f,
	val aheadFade: Float = 0f,
	val faintAlpha: Float = 1f,
	val faintWidth: Float = 1f,
	val frontSoft: Float = 1f,
	val pulseShift: Float = 0f,
	val fades: FloatArray = FloatArray(0),
) {
	companion object {
		const val FAR = 1.0e30f
		const val FIRM = -1.0e30f
		const val FADE_SLOTS = 32
		val STILL = TubeMotion()
	}
}

class CachedTubes(val revision: () -> Any?, val build: RenderBuilder.() -> Unit)

enum class TubeKind(val code: Float) {
	STATIC(0f),
	AHEAD(1f),
	WALKED(2f),
	FADED(3f),
}

class TubeTrack(
	val kind: TubeKind,
	val progress: DoubleArray,
	val born: FloatArray,
	val offsets: FloatArray,
	val drifts: FloatArray,
) {
	companion object {
		fun faded(slot: Int, points: Int): TubeTrack =
			TubeTrack(TubeKind.FADED, DoubleArray(points) { slot.toDouble() }, FloatArray(points), FloatArray(points * 3), FloatArray(points * 3))
	}

	internal fun segment(from: Int, to: Int): FloatArray = floatArrayOf(
		progress[from].toFloat(), progress[to].toFloat(), born[from], born[to], kind.code,
		offsets[from * 3], offsets[from * 3 + 1], offsets[from * 3 + 2],
		offsets[to * 3], offsets[to * 3 + 1], offsets[to * 3 + 2],
		drifts[from * 3], drifts[from * 3 + 1], drifts[from * 3 + 2],
		drifts[to * 3], drifts[to * 3 + 1], drifts[to * 3 + 2],
	)
}
