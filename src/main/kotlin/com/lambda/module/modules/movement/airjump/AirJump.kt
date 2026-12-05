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

import com.lambda.config.automation.setDefaultAutomationConfig
import com.lambda.config.editSetting
import com.lambda.config.entries.onValueChangeUnsafe
import com.lambda.config.forEachSetting
import com.lambda.config.hideAllExcept
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.withEdits
import com.lambda.event.events.TickEvent
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.module.modules.movement.airjump.modes.GhostBlockAirJump

object AirJump : Module(
	name = "AirJump",
	description = "Lets you jump mid air",
	tag = ModuleTag.MOVEMENT,
) {
	val mode by enumSetting("Mode", Mode.GhostBlock)
		.onValueChangeUnsafe { from, _ -> from.airJump.reset() }

//	private val standardMode by configBlock(StandardAirJump(this))
//		.withEdits { forEachSetting { visibility { old -> old() && mode == Mode.Standard } } }
	private val ghostBlockMode by configBlock(GhostBlockAirJump(this))
		.withEdits { forEachSetting { visibility { old -> { old() && mode == Mode.GhostBlock } } } }

	enum class Mode(private val airJumpGetter: () -> AirJumpMode) {
//		Standard({ standardMode }),
		GhostBlock({ ghostBlockMode });

		val airJump get() = airJumpGetter()
	}

	init {
		setDefaultAutomationConfig()
			.withEdits {
				hotbarConfig::tickStageMask.editSetting { defaultValue(TickEvent.ALL_STAGES.toMutableList()) }
				hideAllExcept(::hotbarConfig)
			}

		onDisableUnsafe { mode.airJump.reset() }
	}
}
