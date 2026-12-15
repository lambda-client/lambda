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

package com.lambda.pathing.fixtures

import com.lambda.pathing.coarse.SimpleMoveLibrary
import com.lambda.pathing.core.Stance
import com.lambda.pathing.movement.CoarseEdge
import com.lambda.pathing.physics.WaterPhysics
import com.lambda.pathing.world.CoarseVoxel
import com.lambda.pathing.world.CoarseVoxelView
import com.lambda.pathing.world.block.BlockPhysicsCapture
import com.lambda.pathing.world.block.SnapshotBlockPhysics
import com.lambda.pathing.world.snapshot.ImmutableSnapshotSection
import com.lambda.pathing.world.snapshot.SimulationSnapshotBounds
import com.lambda.pathing.world.snapshot.SnapshotSimulationEnvironment
import net.minecraft.util.math.Vec3d
import net.minecraft.util.shape.VoxelShape
import net.minecraft.util.shape.VoxelShapes

internal fun streamedSnapshot(
    bounds: SimulationSnapshotBounds,
    sections: Map<Long, ImmutableSnapshotSection>,
): SnapshotSimulationEnvironment =
    SnapshotSimulationEnvironment.streaming(bounds) { error("exact simulation must never consume unstreamed terrain") }
        .apply { sections.forEach { (key, section) -> install(key, section) } }

internal fun SnapshotBlockPhysics.Companion.of(
    shape: VoxelShape,
    slipperiness: Double = DEFAULT_SLIPPERINESS,
    velocityMultiplier: Double = 1.0,
    jumpVelocityMultiplier: Double = 1.0,
    fenceLike: Boolean = false,
    bounceFactor: Double = 0.0,
    dampensSteppingSpeed: Boolean = false,
) = SnapshotBlockPhysics(
    collisionShape = shape,
    slipperiness = slipperiness,
    velocityMultiplier = velocityMultiplier,
    jumpVelocityMultiplier = jumpVelocityMultiplier,
    coarseVoxel = BlockPhysicsCapture.coarseVoxelOf(shape, bouncy = bounceFactor >= 1.0),
    fenceLike = fenceLike,
    bounceFactor = bounceFactor,
    dampensSteppingSpeed = dampensSteppingSpeed,
)

/** A still water cell as capture records it; a surface cell is 8/9 full, one under water is full. */
internal fun SnapshotBlockPhysics.Companion.water(height: Float = SURFACE_WATER_HEIGHT, flow: Vec3d = Vec3d.ZERO) =
    SnapshotBlockPhysics(VoxelShapes.empty(), coarseVoxel = CoarseVoxel.WATER, water = WaterPhysics(height, flow))

internal const val SURFACE_WATER_HEIGHT = 0.8888889f

internal fun SimpleMoveLibrary.edgesFrom(view: CoarseVoxelView, origin: Stance): List<CoarseEdge> =
    if (!isStance(view, origin)) emptyList() else templates(view, origin).mapNotNull { it.edge(view, origin) }
