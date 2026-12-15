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

package com.lambda.pathing.movement.launch

import com.lambda.pathing.core.DEGENERATE_LENGTH
import com.lambda.pathing.core.Stance
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.CollisionClass
import com.lambda.pathing.world.Medium
import it.unimi.dsi.fastutil.doubles.DoubleArrayList
import it.unimi.dsi.fastutil.longs.LongOpenHashSet
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.MathHelper
import kotlin.math.hypot

class Probed<S>(val solution: S, val reads: () -> LongOpenHashSet)

internal inline fun <S : Any> probed(crossinline solve: (LongOpenHashSet?) -> S?): Probed<S>? {
	val solution = solve(null) ?: return null
	return Probed(solution) { LongOpenHashSet().also { solve(it) } }
}

internal sealed interface Sweep {
	data object Clear : Sweep
	data object Blocked : Sweep
	data object Partial : Sweep
	class Clipped(val x: Int, val z: Int) : Sweep
}

internal class ArcPath(
	private val launchX: Double,
	private val launchZ: Double,
	private val unitX: Double,
	private val unitZ: Double,
	val bendAt: Double = Double.POSITIVE_INFINITY,
	private val bendX: Double = launchX,
	private val bendZ: Double = launchZ,
	private val turnedX: Double = unitX,
	private val turnedZ: Double = unitZ,
) {
	fun x(distance: Double): Double = if (distance <= bendAt) launchX + unitX * distance else bendX + turnedX * (distance - bendAt)

	fun z(distance: Double): Double = if (distance <= bendAt) launchZ + unitZ * distance else bendZ + turnedZ * (distance - bendAt)

	fun offset(x: Double, z: Double) = ArcPath(launchX + x, launchZ + z, unitX, unitZ, bendAt, bendX + x, bendZ + z, turnedX, turnedZ)

	companion object {
		fun through(originX: Double, originZ: Double, viaX: Double, viaZ: Double, toX: Double, toZ: Double, launchOffset: Double): ArcPath? {
			val legX = viaX - originX
			val legZ = viaZ - originZ
			val leg = hypot(legX, legZ)
			val turnX = toX - viaX
			val turnZ = toZ - viaZ
			val turn = hypot(turnX, turnZ)
			if (leg <= DEGENERATE_LENGTH || turn <= DEGENERATE_LENGTH) return null
			if (launchOffset >= leg) {
				val past = launchOffset - leg
				return ArcPath(viaX + turnX / turn * past, viaZ + turnZ / turn * past, turnX / turn, turnZ / turn)
			}
			return ArcPath(
				originX + legX / leg * launchOffset, originZ + legZ / leg * launchOffset, legX / leg, legZ / leg,
				bendAt = leg - launchOffset, bendX = viaX, bendZ = viaZ, turnedX = turnX / turn, turnedZ = turnZ / turn,
			)
		}
	}
}

internal class ArcSweep(
	private val view: CoarseVoxelView,
	private val from: Stance,
	private val dx: Int,
	private val dz: Int,
	private val reads: LongOpenHashSet?,
) {
	private val length = hypot(dx.toDouble(), dz.toDouble())
	private val unitX = dx / length
	private val unitZ = dz / length
	private val stoppers = DoubleArrayList()
	private val cellKeys = LongArray(CELL_SLOTS)
	private val cellClasses = arrayOfNulls<CollisionClass>(CELL_SLOTS)

	fun path(launchOffset: Double, lateralOffset: Double = 0.0) = ArcPath(
		from.x + 0.5 + unitX * launchOffset - unitZ * lateralOffset,
		from.z + 0.5 + unitZ * launchOffset + unitX * lateralOffset,
		unitX, unitZ,
	)

	fun sweep(
		arc: ArcSample,
		launchOffset: Double,
		launchHeight: Double,
		lateralOffset: Double = 0.0,
		halfWidth: Double = CORE_HALF_WIDTH,
		runUp: Double = 0.0,
	): Sweep = sweep(arc, path(launchOffset, lateralOffset), launchHeight, halfWidth, stoppers, runUp)

	fun clearOf(arc: ArcSample, path: ArcPath, launchHeight: Double, halfWidth: Double, runUp: Double = 0.0): Boolean =
		!hitsAny(arc, path, launchHeight, halfWidth, stoppers, runUp) && sweep(arc, path, launchHeight, halfWidth, stoppers, runUp) == Sweep.Clear

	private fun collisionClass(x: Int, y: Int, z: Int): CollisionClass {
		val key = BlockPos.asLong(x, y, z)
		val slot = (key xor (key ushr 21) xor (key ushr 42)).toInt() and (CELL_SLOTS - 1)
		val cached = cellClasses[slot]
		if (cached != null && cellKeys[slot] == key) return cached
		return view.collisionClass(x, y, z).also {
			cellKeys[slot] = key
			cellClasses[slot] = it
		}
	}

	fun sweep(arc: ArcSample, path: ArcPath, launchHeight: Double, halfWidth: Double = CORE_HALF_WIDTH, culprits: DoubleArrayList? = null, runUp: Double = 0.0): Sweep {
		forEachSweptCell(arc, path, launchHeight, halfWidth, runUp) { x, y, z, swept ->
			reads?.add(BlockPos.asLong(x, y, z))
			when (collisionClass(x, y, z)) {
				CollisionClass.EMPTY -> {}
				CollisionClass.UNKNOWN -> {
					culprits?.addBox(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0 + TALL_SHAPE_REACH, z + 1.0)
					return Sweep.Blocked
				}
				CollisionClass.FULL ->
					if (swept.intersects(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0)) {
						culprits?.addBox(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0)
						return Sweep.Clipped(x, z)
					}
				CollisionClass.PARTIAL -> {
					val boxes = view.collisionBoxes(x, y, z) ?: return Sweep.Blocked
					for (box in 0 until boxes.size / 6) {
						val b = 6 * box
						if (swept.intersects(x + boxes[b], y + boxes[b + 1], z + boxes[b + 2], x + boxes[b + 3], y + boxes[b + 4], z + boxes[b + 5])) {
							culprits?.addBox(x + boxes[b], y + boxes[b + 1], z + boxes[b + 2], x + boxes[b + 3], y + boxes[b + 4], z + boxes[b + 5])
							return Sweep.Partial
						}
					}
				}
			}
		}
		return if (grips(arc, path, launchHeight)) Sweep.Blocked else Sweep.Clear
	}

	fun hitsAny(arc: ArcSample, path: ArcPath, launchHeight: Double, halfWidth: Double, culprits: DoubleArrayList, runUp: Double = 0.0): Boolean {
		if (culprits.isEmpty) return false
		val boxes = culprits.elements()
		val count = culprits.size / 6
		forEachSweptBox(arc, path, launchHeight, halfWidth, runUp) { swept ->
			for (index in 0 until count) {
				val b = 6 * index
				if (swept.intersects(boxes[b], boxes[b + 1], boxes[b + 2], boxes[b + 3], boxes[b + 4], boxes[b + 5])) return true
			}
		}
		return false
	}

	private fun DoubleArrayList.addBox(minX: Double, minY: Double, minZ: Double, maxX: Double, maxY: Double, maxZ: Double) {
		add(minX); add(minY); add(minZ); add(maxX); add(maxY); add(maxZ)
	}

	private fun grips(arc: ArcSample, path: ArcPath, launchHeight: Double): Boolean {
		for (index in -1 until arc.heights.size) {
			val along = if (index < 0) 0.0 else arc.distances[index]
			val x = MathHelper.floor(path.x(along))
			val y = MathHelper.floor(launchHeight + if (index < 0) 0.0 else arc.heights[index])
			val z = MathHelper.floor(path.z(along))
			if (x == from.x + dx && z == from.z + dz) continue
			reads?.add(BlockPos.asLong(x, y, z))
			if (view.medium(x, y, z) == Medium.CLIMBABLE) return true
		}
		return false
	}
}

internal inline fun forEachSweptCell(
	arc: ArcSample,
	path: ArcPath,
	launchHeight: Double,
	halfWidth: Double,
	runUp: Double,
	visit: (x: Int, y: Int, z: Int, swept: Box) -> Unit,
) = forEachSweptBox(arc, path, launchHeight, halfWidth, runUp) { swept -> visitSwept(swept, visit) }

internal inline fun forEachSweptBox(
	arc: ArcSample,
	path: ArcPath,
	launchHeight: Double,
	halfWidth: Double,
	runUp: Double,
	visit: (swept: Box) -> Unit,
) {
	if (runUp > 0.0) visit(coreBox(path.x(-runUp), launchHeight, path.z(-runUp), halfWidth).union(coreBox(path.x(0.0), launchHeight, path.z(0.0), halfWidth)))
	val heights = arc.heights
	val distances = arc.distances
	val touchdown = heights.size - 1
	var previousAlong = 0.0
	var previousHeight = 0.0
	for (index in heights.indices) {
		val along = distances[index]
		val height = heights[index]
		val x = path.x(previousAlong)
		val z = path.z(previousAlong)
		val width = if (index == touchdown) maxOf(halfWidth, BODY_HALF_WIDTH) else halfWidth
		visit(Box(x - width, launchHeight + minOf(previousHeight, height), z - width, x + width, launchHeight + maxOf(previousHeight, height) + BODY_HEIGHT, z + width))
		if (index == touchdown) break
		var start = coreBox(x, launchHeight + height, z, halfWidth)
		if (previousAlong < path.bendAt && path.bendAt < along) {
			val bend = coreBox(path.x(path.bendAt), launchHeight + height, path.z(path.bendAt), halfWidth)
			visit(start.union(bend))
			start = bend
		}
		visit(start.union(coreBox(path.x(along), launchHeight + height, path.z(along), halfWidth)))
		previousAlong = along
		previousHeight = height
	}
}

internal fun sweepPoints(
	view: CoarseVoxelView,
	xs: DoubleArray,
	feet: DoubleArray,
	zs: DoubleArray,
	count: Int,
	reads: LongOpenHashSet?,
	halfWidth: Double = CORE_HALF_WIDTH,
): Sweep {
	var previous = coreBox(xs[0], feet[0], zs[0], halfWidth)
	for (index in 1 until count) {
		val box = coreBox(xs[index], feet[index], zs[index], halfWidth)
		visitSwept(previous.union(box)) { x, y, z, swept ->
			reads?.add(BlockPos.asLong(x, y, z))
			when (view.collisionClass(x, y, z)) {
				CollisionClass.EMPTY -> {}
				CollisionClass.UNKNOWN -> return Sweep.Blocked
				CollisionClass.FULL ->
					if (swept.intersects(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0)) return Sweep.Clipped(x, z)
				CollisionClass.PARTIAL -> {
					val boxes = view.collisionBoxes(x, y, z) ?: return Sweep.Blocked
					for (part in 0 until boxes.size / 6) {
						val b = 6 * part
						if (swept.intersects(x + boxes[b], y + boxes[b + 1], z + boxes[b + 2], x + boxes[b + 3], y + boxes[b + 4], z + boxes[b + 5])) return Sweep.Partial
					}
				}
			}
		}
		previous = box
	}
	return Sweep.Clear
}

internal inline fun visitSwept(swept: Box, visit: (x: Int, y: Int, z: Int, swept: Box) -> Unit) {
	for (y in MathHelper.floor(swept.minY - TALL_SHAPE_REACH) until MathHelper.ceil(swept.maxY)) {
		for (z in MathHelper.floor(swept.minZ) until MathHelper.ceil(swept.maxZ)) {
			for (x in MathHelper.floor(swept.minX) until MathHelper.ceil(swept.maxX)) visit(x, y, z, swept)
		}
	}
}

internal fun coreBox(x: Double, y: Double, z: Double, halfWidth: Double = CORE_HALF_WIDTH) = Box(
	x - halfWidth, y, z - halfWidth,
	x + halfWidth, y + BODY_HEIGHT, z + halfWidth,
)

private const val CELL_SLOTS = 128

internal const val CORE_HALF_WIDTH = 0.2
internal const val TALL_SHAPE_REACH = 0.5
internal const val BODY_HEIGHT = Vanilla.PLAYER_HEIGHT.toDouble()
internal const val BODY_HALF_WIDTH = Vanilla.PLAYER_HALF_WIDTH.toDouble()
internal const val CORNER_CLEARANCE = BODY_HALF_WIDTH + 0.1
