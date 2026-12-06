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

package com.lambda.gametest.pathing

import com.lambda.gametest.framework.expect
import com.lambda.gametest.framework.suite
import com.lambda.pathing.api.PathingService
import com.lambda.pathing.goal.DirectionGoal
import com.lambda.pathing.goal.GoalWalker
import net.minecraft.util.math.Vec3d
import kotlin.math.abs

internal val GoalTests = suite("goal") {
	scenario("direction-endless") {
		arena.fill(-3, 99, 4, 3, 99, 30, "stone")
		tick(SETTLE_TICKS)
		stand(0.5, 100.0, 5.5)
		client { PathingService.walk(DirectionGoal(Vec3d(0.5, 100.0, 5.5), 0f)) }
		repeat(WALK_TICKS) { tick() }
		val (x, z) = player { it.x to it.z }
		client { PathingService.cancel() }
		expect(z >= EXPECTED_Z) { "the endless walk south only reached z %.1f in $WALK_TICKS ticks".format(z) }
		expect(abs(x - 0.5) <= MAX_DRIFT) { "the walk drifted %.1f blocks sideways".format(abs(x - 0.5)) }
		expect(client { GoalWalker.goal } == null) { "cancelling did not end the endless walk" }
	}
}

private const val SETTLE_TICKS = 10
private const val WALK_TICKS = 300
private const val EXPECTED_Z = 60.0
private const val MAX_DRIFT = 8.0
