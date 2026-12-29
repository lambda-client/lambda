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

package com.lambda.config.migration

import com.lambda.config.Config
import com.lambda.config.ConfigBlock
import com.lambda.config.ConfigCategory
import com.lambda.config.EntryLayer
import com.lambda.config.blocks.ScreenLineSettings
import com.lambda.config.blocks.WorldLineSettings
import com.lambda.config.entries.Setting
import com.lambda.util.CommunicationUtils.logError
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode
import kotlin.reflect.KClass

object MigrationUtils {
	fun millisToTicks(node: ObjectNode, settingName: String, ticks: IntRange): Int {
		var converted = 0
		node.propertyStream().toList().forEach { (key, value) ->
			when {
				value.isObject -> converted += millisToTicks(value.asObject(), settingName, ticks)
				key == settingName && value.isNumber && value.asLong() > ticks.last -> {
					node.put(key, ((value.asLong() + MILLIS_PER_TICK / 2) / MILLIS_PER_TICK).toInt().coerceIn(ticks))
					converted++
				}
			}
		}
		return converted
	}

	fun locateAndMoveMisplacedSettings(category: ConfigCategory, rootNode: ObjectNode): Int {
		var settingsMoved = 0
		category.configs.forEach { config ->
			val configNode = rootNode.get(config.name) ?: return@forEach
			if (!configNode.isObject) return@forEach
			val objNode = configNode.asObject()
			moveContentsIntoSettings(objNode)
			settingsMoved += locateAndMoveMisplacedSettings(config, objNode.get("Settings") as? ObjectNode ?: return@forEach)
		}
		return settingsMoved
	}

	fun convertLineWidthsToDp(category: ConfigCategory, rootNode: ObjectNode) =
		scaleBlockSetting(category, rootNode, WorldLineSettings::class, "Screen Width", 0.025f) +
			scaleBlockSetting(category, rootNode, ScreenLineSettings::class, "Width", 0.025f)

	fun mergeLineColors(category: ConfigCategory, rootNode: ObjectNode) =
		listOf(WorldLineSettings::class, ScreenLineSettings::class).sumOf { blockClass ->
			var colorsMerged = 0
			forEachBlockSetting(category, rootNode, blockClass, "Color") { parentNode ->
				val group = (parentNode.get("Color") as? ObjectNode)?.takeIf { it.has("Start Color") || it.has("End Color") } ?: return@forEachBlockSetting
				val startColor = group.get("Start Color")
				if (startColor != null) parentNode.set("Color", startColor) else parentNode.remove("Color")
				colorsMerged++
			}
			colorsMerged
		}

	private fun scaleBlockSetting(
		category: ConfigCategory,
		rootNode: ObjectNode,
		blockClass: KClass<out ConfigBlock>,
		settingName: String,
		factor: Float
	): Int {
		var settingsScaled = 0
		forEachBlockSetting(category, rootNode, blockClass, settingName) { parentNode ->
			val value = parentNode.get(settingName)?.takeIf { it.isNumber } ?: return@forEachBlockSetting
			parentNode.put(settingName, value.asInt() * factor)
			settingsScaled++
		}
		return settingsScaled
	}

	private fun forEachBlockSetting(
		category: ConfigCategory,
		rootNode: ObjectNode,
		blockClass: KClass<out ConfigBlock>,
		settingName: String,
		action: (ObjectNode) -> Unit
	) {
		category.configs.forEach { config ->
			val settingsNode = rootNode.get(config.name)?.get("Settings") ?: return@forEach
			config.configBlockLayers.forEachConfigBlock(onBlock = { _, block ->
				if (!blockClass.isInstance(block.blockWrapper?.configBlock)) return@forEachConfigBlock
				val single = block.settingLayers.firstOrNull { it.name == settingName } ?: return@forEachConfigBlock
				val path = generateSequence(single.parent) { it.parent }.toList().asReversed().drop(1)
				val parentNode = path.fold<EntryLayer.Multiple<Setting<*>>, JsonNode?>(settingsNode) { node, layer -> node?.get(layer.name) } as? ObjectNode
					?: return@forEachConfigBlock
				action(parentNode)
			})
		}
	}

	fun moveContentsIntoSettings(configNode: ObjectNode) {
		val settingsNode = configNode.objectNode()
		configNode.propertyStream().forEach { (key, value) ->
			settingsNode.set(key, value)
		}

		configNode.removeAll()
		configNode.set("Settings", settingsNode)
	}

	private fun locateAndMoveMisplacedSettings(config: Config, rootNode: ObjectNode): Int {
		var settingsMoved = 0
		fun walk(multiple: EntryLayer.Multiple<Setting<*>>, obj: ObjectNode) {
			multiple.forEachEntry(
				false,
				{ _, childMultiple ->
					val existing = obj.get(childMultiple.name)
					val nestedObj: ObjectNode = when {
						existing != null && existing.isObject -> existing.asObject()
						existing == null || existing.isNull -> obj.putObject(childMultiple.name)
						else -> return@forEachEntry
					}
					try {
						walk(childMultiple, nestedObj)
					} catch (e: Throwable) {
						logError("Failed to relocate settings in ${childMultiple.multipleType.toString().lowercase()} '${childMultiple.name}' in '${config.name}'", e)
					}
				}
			) { path, single ->
				if (obj.has(single.name)) return@forEachEntry

				val fallbackValue = locateAndRemove(single.name, path, rootNode) ?: return@forEachEntry
				try {
					obj.set(single.name, fallbackValue)
					settingsMoved++
				} catch (e: Throwable) {
					logError("Failed to relocate setting '${single.name}' in '${config.name}'", e)
				}
			}
		}

		walk(config.settingLayers, rootNode)
		return settingsMoved
	}

	private fun locateAndRemove(
		settingName: String,
		parentLayers: List<EntryLayer.Multiple<Setting<*>>>,
		rootObj: ObjectNode
	): JsonNode? {
		var bestMatch: JsonNode? = null
		var bestMatchKey: String? = null
		var bestMatchParent: ObjectNode? = null
		var bestMatchScore = 0

		fun search(currentObj: ObjectNode, jsonPath: List<String>) {
			currentObj.propertyStream().forEach { (key, element) ->
				if (key.endsWith(settingName, ignoreCase = true)) {
					var score = 0
					if (key.equals(settingName, ignoreCase = true)) {
						score += 10
					}

					val fullPathString = (jsonPath + key).joinToString("")
					parentLayers.forEach { layer ->
						if (fullPathString.contains(layer.name, ignoreCase = true)) {
							score += 5
						}
					}

					if (score > bestMatchScore) {
						bestMatchScore = score
						bestMatch = element
						bestMatchKey = key
						bestMatchParent = currentObj
					}
				}

				if (element.isObject) {
					search(element.asObject(), jsonPath + key)
				}
			}
		}

		search(rootObj, emptyList())

		if (bestMatch != null && bestMatchParent != null && bestMatchKey != null) {
			bestMatchParent.remove(bestMatchKey)
		}

		return bestMatch
	}

	private const val MILLIS_PER_TICK = 50L
}
