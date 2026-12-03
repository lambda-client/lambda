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
import com.lambda.config.categories.ModuleCategory
import com.lambda.config.migration.MigrationUtils
import com.lambda.config.migration.StepConfigMigration
import tools.jackson.databind.node.ObjectNode

@Suppress("unused")
object ModuleConfigMigration : StepConfigMigration() {
	override val category = ModuleCategory
	override val latestVersion = 5

	init {
		step(1, 2) { root ->
			val count = MigrationUtils.locateAndMoveMisplacedSettings(category, root)
			LOG.info("Migrated Module config category schema v1 -> v2: $count settings moved")
		}

		step(2, 3) { root ->
			val autoUpdater = root.get("AutoUpdater") ?: return@step
			if (!autoUpdater.isObject) return@step
			val settings = autoUpdater.get("Settings") ?: return@step
			val loaderPromptHandled = settings.get("Loader Prompt Handled") ?: return@step
			if (!loaderPromptHandled.isBoolean) return@step
			val properties = autoUpdater.asObject().objectOrCreate("Properties")
			properties.put("loaderPromptHandled", loaderPromptHandled.asString())
			LOG.info("Module config category schema v2 -> v3")
		}

		step(2, 3) { root ->
			val autoUpdater = root.get("AutoUpdater") ?: return@step
			if (!autoUpdater.isObject) return@step
			val settings = autoUpdater.get("Settings") ?: return@step
			if (!settings.isObject) return@step
			val loaderBranch = settings.get("Loader Branch") ?: return@step
			if (!loaderBranch.isString) return@step
			if (loaderBranch.asString() != "Snapshot") return@step
			settings.asObject().put("Loader Branch", "Dev")
		}

		step(3, 4) { root ->
			var count = 0
			root.propertyStream().forEach { (_, module) ->
				val settings = module.get("Settings") as? ObjectNode ?: return@forEach
				val shown = settings.remove("Show In ClickGui") ?: return@forEach
				if (!settings.has("Show In Click GUI")) settings.set("Show In Click GUI", shown)
				count++
			}
			LOG.info("Migrated Module config category schema v3 -> v4: $count settings renamed")
		}

		step(4, 5) { root ->
			var count = 0
			root.propertyStream().forEach { (_, module) ->
				val settings = module.get("Settings") as? ObjectNode ?: return@forEach
				val shown = settings.remove("Show In ClickGui") ?: return@forEach
				if (!settings.has("Show In Click GUI")) settings.set("Show In Click GUI", shown)
				count++
			}
			val ticks = MigrationUtils.millisToTicks(root, "Sign Write Delay", 2..20)
			LOG.info("Migrated Module config category schema v4 -> v5: $count settings renamed, $ticks settings converted to ticks")
		}
	}
}
