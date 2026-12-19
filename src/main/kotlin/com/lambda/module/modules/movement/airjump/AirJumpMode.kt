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

package com.lambda.module.modules.movement.airjump

import com.lambda.config.ConfigBlock
import com.lambda.context.Automated
import com.lambda.event.Muteable
import com.lambda.event.OwnerPriority

abstract class AirJumpMode(
	private val mode: AirJump.Mode
) : Muteable, OwnerPriority by AirJump, Automated by AirJump, ConfigBlock {
	val isEnabled get() = AirJump.isEnabled && AirJump.mode == mode
	override val isMuted get() = !isEnabled

	open fun reset() {}
}