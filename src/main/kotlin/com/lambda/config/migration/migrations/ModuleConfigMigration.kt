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
import com.lambda.module.HudModule
import com.lambda.module.ModuleRegistry
import tools.jackson.databind.node.ObjectNode

@Suppress("unused")
object ModuleConfigMigration : StepConfigMigration() {
	override val category = ModuleCategory
	override val latestVersion = 11

	init {
		step(1, 2) { root ->
			val count = MigrationUtils.locateAndMoveMisplacedSettings(category, root)
			LOG.info("Migrated Module config category schema v1 -> v2: $count settings moved")
		}

		step(2, 3) { root ->
			val autoUpdater = root.get("AutoUpdater") ?: return@step
			if (!autoUpdater.isObject) return@step
			val settings = autoUpdater.get("Settings") ?: return@step
			val loaderPromptHandled = settings.get("Loader Prompt Handled")
			if (loaderPromptHandled != null && loaderPromptHandled.isBoolean) {
				val properties = autoUpdater.asObject().objectOrCreate("Properties")
				properties.put("loaderPromptHandled", loaderPromptHandled.asString())
			}
			val loaderBranch = settings.get("Loader Branch")
			if (settings.isObject && loaderBranch != null && loaderBranch.isString && loaderBranch.asString() == "Snapshot") {
				settings.asObject().put("Loader Branch", "Dev")
			}
			LOG.info("Module config category schema v2 -> v3")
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
			root.remove("TaskFlowHud")?.let { taskFlow ->
				if (!root.has("TaskFlow")) root.set("TaskFlow", taskFlow)
			}
			val nametags = root.get("Nametags")?.get("Settings")?.get("General") as? ObjectNode
			nametags?.remove("Text Size")
			LOG.info("Migrated Module config category schema v4 -> v5: TaskFlowHud renamed to TaskFlow, Nametags Text Size reset")
		}

		step(5, 6) { root ->
			val count = MigrationUtils.convertLineWidthsToDp(category, root)
			LOG.info("Migrated Module config category schema v5 -> v6: $count line widths converted")
		}

		step(6, 7) { root ->
			val count = MigrationUtils.mergeLineColors(category, root)
			LOG.info("Migrated Module config category schema v6 -> v7: $count line colors merged")
		}

		step(7, 8) { root ->
			val coordinates = root.get("Coordinates")?.get("Settings") as? ObjectNode
			coordinates?.remove("Current Dimension")?.let { format ->
				if (!coordinates.has("Number Format")) coordinates.set("Number Format", format)
			}
			LOG.info("Migrated Module config category schema v7 -> v8: Coordinates Current Dimension tab renamed to the Number Format group")
		}

		step(8, 9) { root ->
			val hud = ModuleRegistry.modules.filterIsInstance<HudModule>().map { it.name }.toSet()
			val hidden = mutableListOf<String>()
			root.propertyStream().forEach { (name, module) ->
				val settings = module.get("Settings") as? ObjectNode ?: return@forEach
				val draw = settings.remove("Draw") ?: return@forEach
				if (draw.isBoolean && !draw.asBoolean() && name !in hud) hidden += name
			}
			if (hidden.isNotEmpty()) {
				val list = root.objectOrCreate("ModuleList").objectOrCreate("Settings").putArray("Hidden Modules")
				hidden.forEach(list::add)
			}
			LOG.info("Migrated Module config category schema v8 -> v9: ${hidden.size} hidden modules moved from Draw to ModuleList's Hidden Modules")
		}

		step(9, 10) { root ->
			val newChunks = root.get("NewChunks")?.get("Settings") as? ObjectNode
			newChunks?.remove("Liquid")?.let { liquid ->
				if (!newChunks.has("Fluid")) newChunks.set("Fluid", liquid)
			}
			val fluid = newChunks?.get("Fluid") as? ObjectNode
			var count = 0
			listOf("New", "New Color", "Old", "Old Color", "Scale").forEach { name ->
				val value = fluid?.remove("Liquid $name") ?: return@forEach
				if (!fluid.has("Fluid $name")) fluid.set("Fluid $name", value)
				count++
			}
			LOG.info("Migrated Module config category schema v9 -> v10: NewChunks Liquid group renamed to Fluid, $count settings renamed")
		}

		step(10, 11) { root ->
			val merged = MigrationUtils.mergeLineColors(category, root)
			val count = MigrationUtils.millisToTicks(root, "Sign Write Delay", 2..20)
			LOG.info("Migrated Module config category schema v10 -> v11: $merged line colors merged, $count settings converted to ticks")
		}
	}
}