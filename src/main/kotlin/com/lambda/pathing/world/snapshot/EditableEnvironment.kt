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

package com.lambda.pathing.world.snapshot

import com.lambda.pathing.physics.SimulationEnvironment
import com.lambda.pathing.world.block.SnapshotBlockPhysics

interface EditableEnvironment : SimulationEnvironment {
	fun readBlock(x: Int, y: Int, z: Int): SnapshotBlockPhysics?

	fun edited(edits: Collection<CellEdit>): EditableEnvironment
}
