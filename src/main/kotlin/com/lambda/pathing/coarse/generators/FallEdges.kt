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

package com.lambda.pathing.coarse.generators

import com.lambda.pathing.coarse.PackedStance
import com.lambda.pathing.coarse.SimpleMoveLibrary
import com.lambda.pathing.coarse.SpeedClass
import com.lambda.pathing.coarse.edges.StanceMemo
import com.lambda.pathing.core.CellBox
import com.lambda.pathing.core.MovementId
import com.lambda.pathing.core.Stance
import com.lambda.pathing.core.VoxelPos
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.movement.CoarseMoveRates
import com.lambda.pathing.movement.MeasuredMotion
import com.lambda.pathing.movement.MotionTemplate
import com.lambda.pathing.movement.MotionTemplateId
import com.lambda.pathing.movement.families.fall.FallMovement
import com.lambda.pathing.movement.launch.ArcSample
import com.lambda.pathing.movement.launch.BallisticProfile
import com.lambda.pathing.movement.launch.FallReach
import com.lambda.pathing.movement.launch.LaunchMode
import com.lambda.pathing.physics.Exhaustion
import com.lambda.pathing.physics.FallRule
import com.lambda.pathing.physics.Vanilla
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.ColumnOccupancy
import com.lambda.pathing.world.Medium
import com.lambda.pathing.world.TerrainWatch
import com.lambda.pathing.world.WaterCells
import it.unimi.dsi.fastutil.longs.Long2BooleanOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap
import net.minecraft.util.math.ChunkSectionPos
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal class FallEdge(
	val dx: Int,
	val dy: Int,
	val dz: Int,
	val ticks: Double,
	val standingStart: Boolean,
	val water: Boolean,
	val jumps: Boolean,
)

internal class FallArrival(val origin: Stance, val edge: FallEdge)

internal class FallEdges(
	private val view: CoarseVoxelView,
	moves: SimpleMoveLibrary,
	private val standable: StanceMemo,
) {
	private val limits = moves.catalog.options.fallLimits
	private val shallowWater = moves.catalog.options.allowSwimming
	private val sprint = moves.catalog.options.allowSprint
	private val jumpPenalty = moves.catalog.options.foodTicks * Exhaustion.jump(sprint)
	private val momentumSpeed = momentumSpeed(sprint)
	private val standingSpeed = standingSpeed(sprint)
	private val occupancy = ColumnOccupancy(view)
	private val watch = TerrainWatch(view)
	private val outgoing = ColumnCache<Array<FallEdge>>(CACHED_ORIGINS)
	private val incoming = ColumnCache<Array<FallArrival>>(CACHED_TARGETS)
	private var floorRead = 0
	private var ceilingRead = 0
	private val rimMemo = Long2ObjectOpenHashMap<LongArray>()
	private val gates = Long2BooleanOpenHashMap()
	private val wetness = Long2ByteOpenHashMap().apply { defaultReturnValue(UNKNOWN_WETNESS) }
	private val normalFloors = limits.maxFallOnto(FallRule.NORMAL) >= MIN_DROP
	private val swimSpeed by lazy(LazyThreadSafetyMode.NONE) { MeasuredMotion.swimBlocksPerTick(sprint) }
	private val contactArcs = arrayOfNulls<ArcSample>(4)

	fun synchronize() {
		occupancy.synchronize()
		watch.poll(::dropCaches, ::forget)
	}

	fun clear() {
		occupancy.clear()
		dropCaches()
	}

	private fun forget(box: CellBox) {
		outgoing.forget(box, MAX_REACH + 2)
		incoming.forget(box, MAX_REACH + 3)
		for (sectionX in ((box.xs.first - RIM_REACH) shr 4)..((box.xs.last + RIM_REACH) shr 4)) {
			for (sectionY in ((box.ys.first - RIM_REACH) shr 4)..((box.ys.last + RIM_REACH) shr 4)) {
				for (sectionZ in ((box.zs.first - RIM_REACH) shr 4)..((box.zs.last + RIM_REACH) shr 4)) {
					rimMemo.remove(ChunkSectionPos.asLong(sectionX, sectionY, sectionZ))
				}
			}
		}
		for (sectionX in ((box.xs.first - 1) shr 4)..((box.xs.last + 1) shr 4)) {
			for (sectionY in ((box.ys.first - 1) shr 4)..((box.ys.last + 1) shr 4)) {
				for (sectionZ in ((box.zs.first - 1) shr 4)..((box.zs.last + 1) shr 4)) {
					wetness.remove(ChunkSectionPos.asLong(sectionX, sectionY, sectionZ))
				}
			}
		}
		gates.clear()
	}

	private fun dropCaches() {
		outgoing.clear()
		incoming.clear()
		rimMemo.clear()
		gates.clear()
		wetness.clear()
	}

	private val idle: Boolean get() = !normalFloors && !view.maySoftLand

	fun from(origin: Stance): Array<FallEdge> {
		if (idle) return NONE
		synchronize()
		val hanging = hanging(origin)
		if (!hanging && !rim(origin)) return NONE
		val key = key(origin)
		outgoing[key]?.let { return it }
		floorRead = origin.y
		val edges = if (hanging) waterDrop(origin) else scan(origin)
		outgoing.put(key, edges, floorRead - READ_MARGIN, origin.y + HEADROOM_CELLS + READ_MARGIN)
		return edges
	}

	fun to(target: Stance): Array<FallArrival> {
		if (idle) return NO_ARRIVALS
		synchronize()
		val key = key(target)
		incoming[key]?.let { return it }
		ceilingRead = target.y
		val arrivals = discover(target)
		incoming.put(key, arrivals, target.y - READ_MARGIN, ceilingRead + READ_MARGIN)
		return arrivals
	}

	fun coarseEdge(origin: Stance, edge: FallEdge): CoarseEdge {
		val target = origin.offset(edge.dx, edge.dy, edge.dz)
		return CoarseEdge(
			template = TEMPLATE,
			from = origin,
			to = target,
			movement = MovementId.FALL,
			lowerBoundTicks = edge.ticks,
			readSet = lazyReads(origin, target),
			standingStart = edge.standingStart,
		)
	}

	private fun lazyReads(origin: Stance, target: Stance): Set<VoxelPos> = object : AbstractSet<VoxelPos>() {
		private val cells by lazy(LazyThreadSafetyMode.PUBLICATION) {
			buildSet {
				for (y in target.y - 2..maxOf(origin.y + HEADROOM_CELLS, target.y + 1)) add(VoxelPos(target.x, y, target.z))
				for (y in origin.y - 2..origin.y + HEADROOM_CELLS) add(VoxelPos(origin.x, y, origin.z))
				val dx = target.x - origin.x
				val dz = target.z - origin.z
				val steps = maxOf(abs(dx), abs(dz))
				val top = if (target.y >= origin.y) origin.y + HEADROOM_CELLS else origin.y + 1
				for (step in 1 until steps) {
					val x = origin.x + (dx.toDouble() * step / steps).roundToInt()
					val z = origin.z + (dz.toDouble() * step / steps).roundToInt()
					for (y in minOf(target.y, origin.y)..top) add(VoxelPos(x, y, z))
				}
			}
		}

		override val size: Int get() = cells.size

		override fun iterator(): Iterator<VoxelPos> = cells.iterator()

		override fun contains(element: VoxelPos): Boolean = element in cells
	}

	private fun rim(origin: Stance): Boolean {
		val section = ChunkSectionPos.asLong(origin.x shr 4, origin.y shr 4, origin.z shr 4)
		val bits = rimMemo.get(section) ?: LongArray(MEMO_WORDS * 2).also { rimMemo.put(section, it) }
		val index = ((origin.y and 15) shl 8) or ((origin.z and 15) shl 4) or (origin.x and 15)
		val word = index ushr 6
		val mask = 1L shl index
		if (bits[word] and mask != 0L) return bits[MEMO_WORDS + word] and mask != 0L
		val rim = view.medium(origin.x, origin.y, origin.z) == Medium.AIR && standable.isStance(origin) && (openSides(origin) != 0 || nearWater(origin))
		bits[word] = bits[word] or mask
		if (rim) bits[MEMO_WORDS + word] = bits[MEMO_WORDS + word] or mask
		return rim
	}

	private fun hanging(origin: Stance): Boolean {
		if (view.medium(origin.x, origin.y, origin.z) != Medium.WATER || !WaterCells.hangsOverAir(view, origin.x, origin.y, origin.z)) return false
		return standable.isStance(origin)
	}

	private fun waterDrop(origin: Stance): Array<FallEdge> {
		val down = straightDrop(origin)
		val exits = exits(origin) ?: return if (down == null) NONE else arrayOf(down)
		if (down != null) exits.add(0, down)
		return exits.toTypedArray()
	}

	private fun straightDrop(origin: Stance): FallEdge? {
		val hit = occupancy.highestAtOrBelow(origin.x, origin.y - 1, origin.z, origin.y - MAX_DEPTH)
		floorRead = minOf(floorRead, if (hit == Int.MIN_VALUE) origin.y - MAX_DEPTH else hit)
		if (hit == Int.MIN_VALUE) return null
		val water = when (view.medium(origin.x, hit, origin.z)) {
			Medium.WATER -> true
			Medium.SOLID -> false
			else -> return null
		}
		val target = Stance(origin.x, if (water) hit else hit + 1, origin.z)
		if (!standable.isStance(target)) return null
		val landingHeight = if (water) hit + 1.0 else target.y + view.surfaceOffset(origin.x, target.y - 1, origin.z)
		val drop = origin.y - landingHeight
		if (!water) {
			if (view.voxel(origin.x, hit, origin.z).bouncy) return null
			val rule = view.fallRule(origin.x, floor(landingHeight - LANDING_PROBE_DEPTH).toInt(), origin.z)
			if (drop > limits.maxFallOnto(rule)) return null
		}
		val flight = FallReach.flight(false, maxOf(drop - MeasuredMotion.sinkDescent, 0.0), sprint) ?: return null
		val settle = if (water) FallReach.plunge(flight.impactSpeed, waterCells(origin.x, hit, origin.z)).ticks.toDouble() else 0.0
		return FallEdge(0, target.y - origin.y, 0, flight.airTicks + MeasuredMotion.sinkTicks + settle, true, water, false)
	}

	private fun exits(origin: Stance): ArrayList<FallEdge>? {
		val feet = origin.y + SWIM_FEET
		var found: ArrayList<FallEdge>? = null
		for (index in LATTICE_DX.indices) {
			val dx = LATTICE_DX[index]
			val dz = LATTICE_DZ[index]
			if (dx * dx + dz * dz > EXIT_REACH_SQUARED) break
			val side = LATTICE_SIDE[index]
			if (!passable(origin.x + SIDE_DX[side], origin.y, origin.z + SIDE_DZ[side])) continue
			if (SIDE_DX[side] != 0 && SIDE_DZ[side] != 0 && (!passable(origin.x + SIDE_DX[side], origin.y, origin.z) || !passable(origin.x, origin.y, origin.z + SIDE_DZ[side]))) continue
			val edge = exit(origin, dx, dz, feet) ?: continue
			(found ?: ArrayList<FallEdge>().also { found = it }).add(edge)
		}
		return found
	}

	private fun exit(origin: Stance, dx: Int, dz: Int, feet: Double): FallEdge? {
		val x = origin.x + dx
		val z = origin.z + dz
		val hit = occupancy.highestAtOrBelow(x, origin.y, z, origin.y - EXIT_DEPTH)
		floorRead = minOf(floorRead, if (hit == Int.MIN_VALUE) origin.y - EXIT_DEPTH else hit)
		if (hit == Int.MIN_VALUE) return null
		val water = when (view.medium(x, hit, z)) {
			Medium.WATER -> true
			Medium.SOLID -> false
			else -> return null
		}
		val target = Stance(x, if (water) hit else hit + 1, z)
		if (target.y > origin.y || water && target.y == origin.y) return null
		if (!water && view.voxel(x, hit, z).bouncy) return null
		if (!standable.isStance(target)) return null
		val landingHeight = if (water) hit + 1.0 else target.y + view.surfaceOffset(x, target.y - 1, z)
		val drop = feet - landingHeight
		if (drop <= 0.0) return null
		if (!water && drop > limits.maxFallOnto(view.fallRule(x, floor(landingHeight - LANDING_PROBE_DEPTH).toInt(), z))) return null
		val length = hypot(dx.toDouble(), dz.toDouble())
		val unitX = dx / length
		val unitZ = dz / length
		val near = window(dx, dz, unitX, unitZ, far = false)
		val far = window(dx, dz, unitX, unitZ, far = true)
		if (far <= near) return null
		val flight = FallReach.flight(false, drop, sprint) ?: return null
		if (far <= flight.launchOffset || near > flight.reach(swimSpeed)) return null
		if (!clearChord(origin, unitX, unitZ, flight.launchOffset, feet, x, z, landingHeight)) return null
		val settle = if (water) FallReach.plunge(flight.impactSpeed, waterCells(x, hit, z)).ticks.toDouble() else 0.0
		val ticks = max((flight.airTicks + LAUNCH_TICKS).toDouble(), near / swimSpeed) + settle
		return FallEdge(dx, target.y - origin.y, dz, ticks, true, water, false)
	}

	private fun nearWater(origin: Stance): Boolean = shallowWater && wetWithin(
		origin.x - CONTACT_CELLS, origin.y, origin.z - CONTACT_CELLS,
		origin.x + CONTACT_CELLS, origin.y + CONTACT_RISE + 1, origin.z + CONTACT_CELLS, HANGING or EXPOSED,
	)

	private fun wetWithin(minX: Int, minY: Int, minZ: Int, maxX: Int, maxY: Int, maxZ: Int, mask: Int): Boolean {
		if (!view.mayContainWaterWithin(minX, minY, minZ, maxX, maxY, maxZ)) return false
		for (sectionX in (minX shr 4)..(maxX shr 4)) {
			for (sectionY in (minY shr 4)..(maxY shr 4)) {
				for (sectionZ in (minZ shr 4)..(maxZ shr 4)) {
					if (wetness(sectionX, sectionY, sectionZ) and mask != 0) return true
				}
			}
		}
		return false
	}

	private fun wetness(sectionX: Int, sectionY: Int, sectionZ: Int): Int {
		val key = ChunkSectionPos.asLong(sectionX, sectionY, sectionZ)
		val known = wetness.get(key)
		if (known != UNKNOWN_WETNESS) return known.toInt()
		val baseX = sectionX shl 4
		val baseY = sectionY shl 4
		val baseZ = sectionZ shl 4
		var bits = 0
		if (view.mayContainWaterWithin(baseX, baseY, baseZ, baseX + 15, baseY + 15, baseZ + 15)) {
			for (index in 0 until 4096) {
				val x = baseX + (index and 15)
				val y = baseY + (index ushr 8)
				val z = baseZ + ((index ushr 4) and 15)
				if (view.medium(x, y, z) != Medium.WATER) continue
				if (WaterCells.hangsOverAir(view, x, y, z)) bits = bits or HANGING
				if (bits and EXPOSED == 0 && (open(x + 1, y, z) || open(x - 1, y, z) || open(x, y, z + 1) || open(x, y, z - 1))) bits = bits or EXPOSED
				if (bits == HANGING or EXPOSED) break
			}
		}
		wetness.put(key, bits.toByte())
		return bits
	}

	private fun open(x: Int, y: Int, z: Int): Boolean = view.voxel(x, y, z).let { it.medium == Medium.AIR && it.centerPassable }

	private fun contacts(origin: Stance, open: Int, launch: Double, canJump: Boolean): ArrayList<FallEdge>? {
		if (!nearWater(origin)) return null
		var found: ArrayList<FallEdge>? = null
		for (index in LATTICE_DX.indices) {
			val dx = LATTICE_DX[index]
			val dz = LATTICE_DZ[index]
			if (dx * dx + dz * dz > CONTACT_REACH_SQUARED) break
			val edge = contact(origin, dx, dz, launch, canJump, open and (1 shl LATTICE_SIDE[index]) != 0) ?: continue
			(found ?: ArrayList<FallEdge>().also { found = it }).add(edge)
		}
		return found
	}

	private fun contact(origin: Stance, dx: Int, dz: Int, launch: Double, canJump: Boolean, dropSide: Boolean): FallEdge? {
		val x = origin.x + dx
		val z = origin.z + dz
		var wet = false
		for (y in origin.y..origin.y + CONTACT_RISE) if (view.medium(x, y, z) == Medium.WATER) wet = true
		if (!wet) return null
		val length = hypot(dx.toDouble(), dz.toDouble())
		val unitX = dx / length
		val unitZ = dz / length
		val near = window(dx, dz, unitX, unitZ, far = false, extent = 0.5)
		val far = window(dx, dz, unitX, unitZ, far = true, extent = 0.5)
		if (far <= near) return null
		for (wy in origin.y..origin.y + CONTACT_RISE) {
			if (view.medium(x, wy, z) != Medium.WATER) continue
			if (wy == origin.y && view.medium(x, wy + 1, z) != Medium.WATER) return null
			if (!standable.isStance(Stance(x, wy, z))) continue
			var bottom = wy
			while (bottom > wy - MAX_RUN && view.medium(x, bottom - 1, z) == Medium.WATER) bottom--
			var top = wy
			while (top < wy + MAX_RUN && view.medium(x, top + 1, z) == Medium.WATER) top++
			val surface = top + (if (top == wy + MAX_RUN) 1.0 else SURFACE_FLUID) - launch
			val floorY = occupancy.highestAtOrBelow(x, bottom - 1, z, bottom - 2)
			val caught = floorY != Int.MIN_VALUE && floorY + 1 + view.surfaceOffset(x, floorY, z) + Vanilla.PLAYER_HEIGHT > bottom + CONTACT_DEPTH
			var best = Double.POSITIVE_INFINITY
			var standing = false
			var jumped = false
			for (jumps in JUMP_ORDER) {
				if (if (jumps) !canJump else !dropSide) continue
				for (speed in 0..1) {
					val arc = contactArc(jumps, speed)
					for (offset in if (jumps) JUMP_OFFSETS else WALK_OFFSETS) {
						if (offset >= near) continue
						val tick = contactTick(origin, unitX, unitZ, arc, offset, launch, near, far, bottom - launch, surface, caught)
						if (tick < 0) continue
						val feet = launch + arc.heights[tick]
						if (!openBelow(x, z, floor(feet).toInt(), bottom)) continue
						if (!clearApproach(origin, unitX, unitZ, offset, launch + if (jumps) JUMP_APEX else 0.0, near, feet, x, z)) continue
						val ticks = max((tick + 1 + LAUNCH_TICKS).toDouble(), near / CoarseMoveRates.jumpBlocksPerTick(sprint)) + if (jumps) jumpPenalty else 0.0
						if (speed == 0) standing = true
						if (ticks < best) {
							best = ticks
							jumped = jumps
						}
						break
					}
				}
			}
			if (best == Double.POSITIVE_INFINITY) continue
			if (!standing && !runUpBehind(origin, unitX, unitZ)) continue
			return FallEdge(dx, wy - origin.y, dz, best, standing, true, jumped)
		}
		return null
	}

	private fun contactArc(jumps: Boolean, speed: Int): ArcSample {
		val index = (if (jumps) 2 else 0) + speed
		contactArcs[index]?.let { return it }
		val mode = LaunchMode.entries.first { it.jumps == jumps && it.sprint == sprint }
		val arc = requireNotNull(BallisticProfile.VANILLA.fly(mode, if (speed == 0) standingSpeed else momentumSpeed, CONTACT_ARC_FLOOR)) { "a contact arc must come down: $mode" }
		contactArcs[index] = arc
		return arc
	}

	private fun contactTick(origin: Stance, unitX: Double, unitZ: Double, arc: ArcSample, offset: Double, launch: Double, near: Double, far: Double, bottom: Double, surface: Double, caught: Boolean): Int {
		val heights = arc.heights
		val distances = arc.distances
		for (tick in heights.indices) {
			val along = offset + distances[tick]
			val height = heights[tick]
			if (along < near) {
				if (occupancy.occupied(floor(origin.x + 0.5 + unitX * along).toInt(), floor(launch + height).toInt(), floor(origin.z + 0.5 + unitZ * along).toInt())) return -1
				continue
			}
			if (along > far) return -1
			val head = height + Vanilla.PLAYER_HEIGHT
			if (height >= surface - CONTACT_DEPTH || head <= bottom + CONTACT_DEPTH) continue
			if (caught || head - FallReach.sink(if (tick > 0) height - heights[tick - 1] else height) > bottom + CONTACT_DEPTH) return tick
		}
		return -1
	}

	private fun openBelow(x: Int, z: Int, from: Int, water: Int): Boolean {
		for (y in from until water) if (occupancy.occupied(x, y, z)) return false
		return true
	}

	private fun clearApproach(origin: Stance, unitX: Double, unitZ: Double, offset: Double, startHeight: Double, along: Double, endHeight: Double, x: Int, z: Int): Boolean {
		val startX = origin.x + 0.5 + unitX * offset
		val startZ = origin.z + 0.5 + unitZ * offset
		val endX = origin.x + 0.5 + unitX * along
		val endZ = origin.z + 0.5 + unitZ * along
		val span = max(hypot(endX - startX, endZ - startZ), abs(startHeight - endHeight))
		val steps = max(1, ceil(span / CHORD_STEP).toInt())
		var lastX = floor(startX).toInt()
		var lastZ = floor(startZ).toInt()
		for (step in 1..steps) {
			val t = step.toDouble() / steps
			val px = floor(startX + (endX - startX) * t).toInt()
			val pz = floor(startZ + (endZ - startZ) * t).toInt()
			if (px == x && pz == z) return true
			val py = startHeight + (endHeight - startHeight) * t
			for (lift in BODY_SAMPLES) {
				val y = floor(py + lift).toInt()
				if (occupancy.occupied(px, y, pz)) return false
				if (px != lastX && pz != lastZ && occupancy.occupied(px, y, lastZ) && occupancy.occupied(lastX, y, pz)) return false
			}
			lastX = px
			lastZ = pz
		}
		return true
	}

	private fun window(dx: Int, dz: Int, unitX: Double, unitZ: Double, far: Boolean, extent: Double = LANDING_HALF_EXTENT): Double {
		var near = Double.NEGATIVE_INFINITY
		var farthest = Double.POSITIVE_INFINITY
		for (axis in 0..1) {
			val unit = if (axis == 0) unitX else unitZ
			val centre = (if (axis == 0) dx else dz).toDouble()
			val low = centre - extent
			val high = centre + extent
			if (abs(unit) < AXIS_EPSILON) {
				if (low > 0.0 || high < 0.0) return if (far) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
				continue
			}
			near = max(near, min(low / unit, high / unit))
			farthest = min(farthest, max(low / unit, high / unit))
		}
		return if (far) farthest else near
	}

	private fun dropsOnto(target: Stance, water: Boolean): FallArrival? {
		val highest = target.y + MAX_DEPTH
		val y = occupancy.lowestAbove(target.x, if (water) target.y else target.y - 1, target.z, highest)
		if (y > highest || view.medium(target.x, y, target.z) != Medium.WATER) return null
		val origin = Stance(target.x, y, target.z)
		val edge = from(origin).firstOrNull { it.dx == 0 && it.dz == 0 && origin.y + it.dy == target.y } ?: return null
		return FallArrival(origin, edge)
	}

	private fun openSides(origin: Stance): Int {
		var open = 0
		for (side in 0 until SIDES) {
			val x = origin.x + SIDE_DX[side]
			val z = origin.z + SIDE_DZ[side]
			val drops = !occupancy.occupied(x, origin.y - 1, z) && !occupancy.occupied(x, origin.y - 2, z) && passable(x, origin.y, z)
			if (!drops && !waterSide(x, origin.y, z)) continue
			if (SIDE_DX[side] != 0 && SIDE_DZ[side] != 0 && (!crossable(origin.x + SIDE_DX[side], origin.y, origin.z) || !crossable(origin.x, origin.y, origin.z + SIDE_DZ[side]))) continue
			open = open or (1 shl side)
		}
		return open
	}

	private fun passable(x: Int, y: Int, z: Int): Boolean = !occupancy.occupied(x, y, z) && !occupancy.occupied(x, y + 1, z)

	private fun crossable(x: Int, y: Int, z: Int): Boolean = passable(x, y, z) || waterSide(x, y, z)

	private fun waterSide(x: Int, y: Int, z: Int): Boolean {
		if (!shallowWater) return false
		val top = occupancy.highestAtOrBelow(x, y + 1, z, y - SHALLOW_WATER_DEPTH)
		return top != Int.MIN_VALUE && top <= y && view.medium(x, top, z) == Medium.WATER
	}

	private fun softBelow(origin: Stance): Boolean {
		val section = ChunkSectionPos.asLong(origin.x shr 4, origin.y shr 4, origin.z shr 4)
		if (gates.containsKey(section)) return gates.get(section)
		val baseX = (origin.x shr 4) shl 4
		val baseY = (origin.y shr 4) shl 4
		val baseZ = (origin.z shr 4) shl 4
		val soft = view.maySoftLandWithin(
			baseX - MAX_REACH, maxOf(baseY - MAX_DEPTH, view.simulableStanceY.first) - 1, baseZ - MAX_REACH,
			baseX + 15 + MAX_REACH, baseY + 15 - if (shallowWater) MIN_WATER_DROP else MIN_DROP, baseZ + 15 + MAX_REACH,
		)
		gates.put(section, soft)
		return soft
	}

	private fun scan(origin: Stance): Array<FallEdge> {
		val open = openSides(origin)
		val launch = origin.y + view.surfaceOffset(origin.x, origin.y - 1, origin.z)
		val canJump = (2..HEADROOM_CELLS).none { occupancy.occupied(origin.x, origin.y + it, origin.z) }
		var found = contacts(origin, open, launch, canJump)
		if (!normalFloors && !softBelow(origin)) {
			floorRead = origin.y - MAX_DEPTH
			return found?.toTypedArray() ?: NONE
		}
		for (index in LATTICE_DX.indices) {
			if (open and (1 shl LATTICE_SIDE[index]) == 0) continue
			val edge = landing(origin, LATTICE_DX[index], LATTICE_DZ[index], launch, canJump) ?: continue
			(found ?: ArrayList<FallEdge>().also { found = it }).add(edge)
		}
		return found?.toTypedArray() ?: NONE
	}

	private fun landing(origin: Stance, dx: Int, dz: Int, launch: Double, canJump: Boolean): FallEdge? {
		val x = origin.x + dx
		val z = origin.z + dz
		val hit = occupancy.highestAtOrBelow(x, origin.y + 1, z, origin.y - MAX_DEPTH)
		floorRead = minOf(floorRead, if (hit == Int.MIN_VALUE) origin.y - MAX_DEPTH else hit)
		if (hit == Int.MIN_VALUE) return null
		val water = when (view.medium(x, hit, z)) {
			Medium.WATER -> true
			Medium.SOLID -> false
			else -> return null
		}
		val target = Stance(x, if (water) hit else hit + 1, z)
		if (target.y - origin.y > -minimumDrop(water)) return null
		if (!water && view.voxel(x, hit, z).bouncy) return null
		if (!standable.isStance(target)) return null
		val landingHeight = if (water) hit + 1.0 else target.y + view.surfaceOffset(x, target.y - 1, z)
		val drop = launch - landingHeight
		if (drop < if (water && shallowWater) MIN_WATER_REAL_DROP else MIN_REAL_DROP) return null

		val length = hypot(dx.toDouble(), dz.toDouble())
		val unitX = dx / length
		val unitZ = dz / length
		val near = window(dx, dz, unitX, unitZ, far = false)
		val far = window(dx, dz, unitX, unitZ, far = true)
		if (far <= near) return null

		val waterCells = if (water) waterCells(x, hit, z) else 0
		val rule = if (water) FallRule.NONE else view.fallRule(x, floor(landingHeight - LANDING_PROBE_DEPTH).toInt(), z)
		if (!water && !acceptsDeepFalls(rule)) return null
		for (jumps in JUMP_ORDER) {
			if (jumps && !canJump) continue
			val flight = FallReach.flight(jumps, drop, sprint) ?: continue
			if (far <= flight.launchOffset || near > flight.reach(momentumSpeed)) continue
			if (!water && drop + (if (jumps) JUMP_APEX else 0.0) > limits.maxFallOnto(rule)) continue
			if (!clearChord(origin, unitX, unitZ, flight.launchOffset, launch + if (jumps) JUMP_APEX else 0.0, x, z, landingHeight)) continue
			val settle = if (water) FallReach.plunge(flight.impactSpeed, waterCells).ticks.toDouble() else 0.0
			val ticks = max((flight.airTicks + LAUNCH_TICKS).toDouble(), near / CoarseMoveRates.jumpBlocksPerTick(sprint)) + settle + if (jumps) jumpPenalty else 0.0
			val standing = near <= flight.reach(standingSpeed)
			if (!standing && !runUpBehind(origin, unitX, unitZ)) continue
			return FallEdge(dx, target.y - origin.y, dz, ticks, standing, water, jumps)
		}
		return null
	}

	private fun runUpBehind(origin: Stance, unitX: Double, unitZ: Double): Boolean {
		val x = floor(origin.x + 0.5 - unitX).toInt()
		val z = floor(origin.z + 0.5 - unitZ).toInt()
		return (-1..1).any { dy -> standable.isStance(Stance(x, origin.y + dy, z)) }
	}

	private fun waterCells(x: Int, top: Int, z: Int): Int {
		var cells = 0
		while (cells < FallReach.MAX_WATER_CELLS && view.medium(x, top - cells, z) == Medium.WATER) cells++
		return cells
	}

	private fun clearChord(origin: Stance, unitX: Double, unitZ: Double, offset: Double, startHeight: Double, x: Int, z: Int, landingHeight: Double): Boolean {
		val startX = origin.x + 0.5 + unitX * offset
		val startZ = origin.z + 0.5 + unitZ * offset
		val endX = x + 0.5
		val endZ = z + 0.5
		val endHeight = landingHeight + 1.0
		val span = max(hypot(endX - startX, endZ - startZ), abs(startHeight - endHeight))
		val steps = max(1, ceil(span / CHORD_STEP).toInt())
		var lastX = floor(startX).toInt()
		var lastZ = floor(startZ).toInt()
		for (step in 1..steps) {
			val t = step.toDouble() / steps
			val px = floor(startX + (endX - startX) * t).toInt()
			val pz = floor(startZ + (endZ - startZ) * t).toInt()
			val py = startHeight + (endHeight - startHeight) * t
			for (lift in BODY_SAMPLES) {
				val y = floor(py + lift).toInt()
				if (occupancy.occupied(px, y, pz)) return false
				if (px != lastX && pz != lastZ && occupancy.occupied(px, y, lastZ) && occupancy.occupied(lastX, y, pz)) return false
			}
			lastX = px
			lastZ = pz
		}
		return true
	}

	private fun landable(target: Stance): Boolean =
		standable.isStance(target) && when (view.medium(target.x, target.y, target.z)) {
			Medium.WATER -> true
			Medium.AIR -> {
				val floorY = floor(target.y + view.surfaceOffset(target.x, target.y - 1, target.z) - LANDING_PROBE_DEPTH).toInt()
				acceptsDeepFalls(view.fallRule(target.x, floorY, target.z))
			}
			else -> false
		}

	private fun acceptsDeepFalls(rule: FallRule): Boolean = normalFloors || limits.maxFallOnto(rule) >= MIN_DROP

	private fun minimumDrop(water: Boolean): Int = if (water && shallowWater) MIN_WATER_DROP else MIN_DROP

	private fun discover(target: Stance): Array<FallArrival> {
		val side = sideArrivals(target)
		if (!landable(target)) return side?.toTypedArray() ?: NO_ARRIVALS
		val water = view.medium(target.x, target.y, target.z) == Medium.WATER
		val dropped = dropsOnto(target, water)
		val clearFrom = if (water) target.y + 1 else target.y
		val ceiling = occupancy.lowestAbove(target.x, clearFrom - 1, target.z, target.y + MAX_DEPTH + 1)
		val highest = minOf(ceiling - 2, target.y + MAX_DEPTH, view.simulableStanceY.last)
		ceilingRead = maxOf(ceilingRead, minOf(ceiling, target.y + MAX_DEPTH + 1), highest + HEADROOM_CELLS)
		val lowest = target.y + minimumDrop(water)
		val found: ArrayList<FallArrival>? = dropped?.let { arrayListOf(it) }
		if (highest < lowest) return merge(found, side)
		return merge(landings(target, lowest, highest, found), side)
	}

	private fun landings(target: Stance, lowest: Int, highest: Int, dropped: ArrayList<FallArrival>?): ArrayList<FallArrival>? {
		var found = dropped
		for (index in LATTICE_DX.indices) {
			val dx = LATTICE_DX[index]
			val dz = LATTICE_DZ[index]
			val x = target.x - dx
			val z = target.z - dz
			val bottom = lowest - INTRUDING_FLOOR_DEPTH
			if (occupancy.top(x, z) < bottom) continue
			var probe = highest + 1
			while (true) {
				val floorY = occupancy.highestAtOrBelow(x, probe, z, bottom)
				if (floorY == Int.MIN_VALUE || floorY < bottom) break
				for (stanceY in floorY + 1..floorY + if (view.voxel(x, floorY, z).intrudesAbove) INTRUDING_FLOOR_DEPTH else 1) {
					if (stanceY !in lowest..highest) continue
					val origin = Stance(x, stanceY, z)
					for (edge in from(origin)) {
						if (edge.dx == dx && edge.dz == dz && stanceY + edge.dy == target.y) {
							(found ?: ArrayList<FallArrival>().also { found = it }).add(FallArrival(origin, edge))
						}
					}
				}
				val gap = occupancy.highestEmptyAtOrBelow(x, floorY, z, bottom)
				if (gap == Int.MIN_VALUE || gap >= probe) break
				probe = gap
			}
		}
		return found
	}

	private fun merge(found: ArrayList<FallArrival>?, side: ArrayList<FallArrival>?): Array<FallArrival> {
		if (side == null) return found?.toTypedArray() ?: NO_ARRIVALS
		if (found == null) return side.toTypedArray()
		for (arrival in side) if (found.none { it.edge === arrival.edge }) found.add(arrival)
		return found.toTypedArray()
	}

	private fun sideArrivals(target: Stance): ArrayList<FallArrival>? {
		if (!shallowWater) return null
		var found: ArrayList<FallArrival>? = null
		if (view.medium(target.x, target.y, target.z) == Medium.WATER && standable.isStance(target) &&
			wetWithin(target.x - 1, target.y - CONTACT_RISE - 1, target.z - 1, target.x + 1, target.y + 1, target.z + 1, HANGING or EXPOSED)
		) {
			for (index in LATTICE_DX.indices) {
				val dx = LATTICE_DX[index]
				val dz = LATTICE_DZ[index]
				if (dx * dx + dz * dz > CONTACT_REACH_SQUARED) break
				for (y in target.y - CONTACT_RISE..target.y) {
					if (view.medium(target.x - dx, y, target.z - dz) != Medium.AIR) continue
					found = collect(Stance(target.x - dx, y, target.z - dz), dx, dz, target, found)
				}
			}
		}
		if (wetWithin(target.x - EXIT_CELLS, target.y, target.z - EXIT_CELLS, target.x + EXIT_CELLS, target.y + EXIT_DEPTH, target.z + EXIT_CELLS, HANGING)) {
			ceilingRead = maxOf(ceilingRead, target.y + EXIT_DEPTH + HEADROOM_CELLS)
			for (index in LATTICE_DX.indices) {
				val dx = LATTICE_DX[index]
				val dz = LATTICE_DZ[index]
				if (dx * dx + dz * dz > EXIT_REACH_SQUARED) break
				for (y in target.y..target.y + EXIT_DEPTH) {
					if (view.medium(target.x - dx, y, target.z - dz) != Medium.WATER) continue
					found = collect(Stance(target.x - dx, y, target.z - dz), dx, dz, target, found)
				}
			}
		}
		return found
	}

	private fun collect(origin: Stance, dx: Int, dz: Int, target: Stance, found: ArrayList<FallArrival>?): ArrayList<FallArrival>? {
		var into = found
		for (edge in from(origin)) {
			if (edge.dx == dx && edge.dz == dz && origin.y + edge.dy == target.y) (into ?: ArrayList<FallArrival>().also { into = it }).add(FallArrival(origin, edge))
		}
		return into
	}

	private fun key(stance: Stance): Long = PackedStance.pack(stance, SpeedClass.STOPPED)

	companion object {
		const val MIN_DROP = FallMovement.MIN_DROP

		const val MAX_DEPTH = 4096

		const val MAX_REACH = 16

		val TEMPLATE = MotionTemplateId(Int.MAX_VALUE)

		private const val MIN_REAL_DROP = 3.0

		private const val MIN_WATER_DROP = 0

		private const val MIN_WATER_REAL_DROP = -1.0

		private const val SHALLOW_WATER_DEPTH = 3

		private const val HEADROOM_CELLS = 3

		private const val INTRUDING_FLOOR_DEPTH = 2

		private const val LAUNCH_TICKS = 1

		private const val CHORD_STEP = 0.5

		private const val LANDING_PROBE_DEPTH = Vanilla.LANDING_POS_OFFSET.toDouble()

		private const val AXIS_EPSILON = 1e-9

		private const val LANDING_HALF_EXTENT = 0.5 + Vanilla.PLAYER_HALF_WIDTH

		private const val CACHED_ORIGINS = 1 shl 19

		private const val CACHED_TARGETS = 1 shl 19

		private const val READ_MARGIN = FallReach.MAX_WATER_CELLS + 3

		private const val RIM_REACH = 5

		private const val MEMO_WORDS = 4096 / 64

		private const val SIDES = 8

		private val NONE = emptyArray<FallEdge>()

		private val NO_ARRIVALS = emptyArray<FallArrival>()

		private val JUMP_ORDER = booleanArrayOf(false, true)

		private const val CONTACT_CELLS = 5

		private const val CONTACT_REACH_SQUARED = CONTACT_CELLS * CONTACT_CELLS

		private const val CONTACT_RISE = 3

		private const val CONTACT_DEPTH = 0.3

		private const val SURFACE_FLUID = 0.4

		private const val MAX_RUN = 16

		private const val CONTACT_ARC_FLOOR = -3.0

		private val JUMP_OFFSETS = doubleArrayOf(0.0, 0.4, LANDING_HALF_EXTENT)

		private val WALK_OFFSETS = doubleArrayOf(LANDING_HALF_EXTENT)

		private const val EXIT_CELLS = 3

		private const val EXIT_REACH_SQUARED = EXIT_CELLS * EXIT_CELLS

		private const val EXIT_DEPTH = 4

		private const val SWIM_FEET = 0.4

		private const val UNKNOWN_WETNESS: Byte = -1

		private const val HANGING = 1

		private const val EXPOSED = 2

		private val BODY_SAMPLES = doubleArrayOf(0.0, 0.9, 1.75)

		private val JUMP_APEX = BallisticProfile.VANILLA.jumpApex

		private fun momentumSpeed(sprint: Boolean): Double = BallisticProfile.VANILLA.momentumSpeed(sprint)

		private fun standingSpeed(sprint: Boolean): Double = BallisticProfile.VANILLA.let {
			it.runUpSpeed(0.0, it.groundRunUpTicks(0.0, MotionTemplate.IN_CELL_RUN_UP, sprint, maxTicks = MotionTemplate.STANDING_RUN_UP_TICKS), sprint)
		}

		private val SIDE_DX = intArrayOf(1, 1, 0, -1, -1, -1, 0, 1)

		private val SIDE_DZ = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)

		private const val DENSE_REACH = 3

		private val RING_RADII = intArrayOf(4, 5, 6, 7, 8, 10, 12, 14, MAX_REACH)

		private const val WIDE_RING = 8

		private const val NARROW_HEADINGS = 16

		private const val WIDE_HEADINGS = 32

		private val LATTICE_DX: IntArray

		private val LATTICE_DZ: IntArray

		private val LATTICE_SIDE: IntArray

		init {
			val offsets = LinkedHashSet<Pair<Int, Int>>()
			for (dx in -DENSE_REACH..DENSE_REACH) for (dz in -DENSE_REACH..DENSE_REACH) if (dx != 0 || dz != 0) offsets += dx to dz
			for (radius in RING_RADII) {
				val headings = if (radius <= WIDE_RING) NARROW_HEADINGS else WIDE_HEADINGS
				for (heading in 0 until headings) {
					val angle = 2.0 * Math.PI * heading / headings
					offsets += (radius * cos(angle)).roundToInt() to (radius * sin(angle)).roundToInt()
				}
			}
			val sorted = offsets.sortedWith(compareBy({ hypot(it.first.toDouble(), it.second.toDouble()) }, { it.first }, { it.second }))
			LATTICE_DX = IntArray(sorted.size) { sorted[it].first }
			LATTICE_DZ = IntArray(sorted.size) { sorted[it].second }
			LATTICE_SIDE = IntArray(sorted.size) {
				val angle = atan2(sorted[it].second.toDouble(), sorted[it].first.toDouble())
				Math.floorMod((angle / (Math.PI / 4.0)).roundToInt(), SIDES)
			}
		}
	}
}
