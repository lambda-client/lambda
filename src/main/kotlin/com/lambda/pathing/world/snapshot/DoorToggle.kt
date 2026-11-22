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

data class DoorToggle(val closed: SnapshotBlockPhysics, val opened: SnapshotBlockPhysics, val pairedY: Int, val open: Boolean) {
	fun physics(open: Boolean): SnapshotBlockPhysics = (if (open) opened else closed).copy(toggle = copy(open = open))

	val toggled: SnapshotBlockPhysics by lazy(LazyThreadSafetyMode.PUBLICATION) { physics(!open) }

	val current: SnapshotBlockPhysics get() = if (open) opened else closed
}
