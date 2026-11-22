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

package com.lambda.pathing.rollout

import com.lambda.pathing.core.PathingSection
import com.lambda.pathing.core.Stance
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Vec3d

sealed interface TrajectoryDiagnostic {
	val frame: Int

	data class HorizontalCollision(
		override val frame: Int,
		val position: Vec3d,
	) : TrajectoryDiagnostic

	data class HeadBonk(
		override val frame: Int,
		val position: Vec3d,
	) : TrajectoryDiagnostic

	data class FellBelowRoute(
		override val frame: Int,
		val depth: Double,
	) : TrajectoryDiagnostic

	data class RepeatedCoarseStance(override val frame: Int, val stance: Stance) : TrajectoryDiagnostic

	data class UnknownTerrain(override val frame: Int, val section: PathingSection) : TrajectoryDiagnostic

	data class Drowning(
		override val frame: Int,
		val air: Int,
	) : TrajectoryDiagnostic

	data class HarmfulFall(
		override val frame: Int,
		val fallDistance: Double,
	) : TrajectoryDiagnostic

	data class NoStop(
		override val frame: Int,
		val goalError: Double,
		val speed: Double,
	) : TrajectoryDiagnostic

	data class UnsupportedPhysics(
		override val frame: Int,
		val reason: String,
	) : TrajectoryDiagnostic

	data class OutsideSnapshot(
		override val frame: Int,
		val position: BlockPos,
	) : TrajectoryDiagnostic
}
