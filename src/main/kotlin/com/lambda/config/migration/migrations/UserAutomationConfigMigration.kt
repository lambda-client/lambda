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

package com.lambda.config.migration.migrations

import com.lambda.Lambda.LOG
import com.lambda.config.categories.UserAutomationCategory
import com.lambda.config.migration.MigrationUtils
import com.lambda.config.migration.StepConfigMigration

@Suppress("unused")
object UserAutomationConfigMigration : StepConfigMigration() {
	override val category = UserAutomationCategory
	override val latestVersion = 4

	init {
		step(1, 2) { root ->
			val count = MigrationUtils.locateAndMoveMisplacedSettings(category, root)
			LOG.info("Migrated User Automation config category schema v1 -> v2: $count settings moved")
		}

		step(2, 3) { root ->
			val count = MigrationUtils.convertLineWidthsToDp(category, root)
			LOG.info("Migrated User Automation config category schema v2 -> v3: $count line widths converted")
		}

		step(3, 4) { root ->
			val count = MigrationUtils.millisToTicks(root, "Limit Timeframe", 1..30)
			LOG.info("Migrated User Automation config category schema v3 -> v4: $count settings converted to ticks")
		}
	}
}