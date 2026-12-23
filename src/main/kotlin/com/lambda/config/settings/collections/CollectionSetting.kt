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

@file:Suppress("unused")

package com.lambda.config.settings.collections

import androidx.compose.runtime.Composable
import com.lambda.Lambda.mapper
import com.lambda.Lambda.typeFactory
import com.lambda.config.Config
import com.lambda.config.ConfigEditorD5l
import com.lambda.config.EntryCore
import com.lambda.config.SettingEditBuilder
import com.lambda.config.entries.ConfigEntryDsl
import com.lambda.config.entries.Setting
import com.lambda.config.entries.SettingEntryLayer
import com.lambda.context.SafeContext
import com.lambda.gui.settings.CollectionButton
import com.lambda.threading.runSafe
import net.minecraft.item.ItemStack
import tools.jackson.databind.JavaType
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.StringNode
import kotlin.reflect.KProperty

@ConfigEntryDsl
@JvmName("setSetting4")
inline fun <reified T : Any> Config.setSetting(
	name: String,
	defaultValue: Set<T>,
	immutableList: Collection<T> = defaultValue,
	description: String = "",
	displayClassName: Boolean = false,
	serialize: Boolean = false,
	noinline visibility: () -> Boolean = { true }
) = typedCollectionSetting<T, MutableSet<T>>(name, defaultValue.toMutableSet(), { immutableList }, { SettingSet(it) }, description, displayClassName, serialize, visibility)

@ConfigEntryDsl
@JvmName("setSetting5")
inline fun <reified T : Any> Config.setSetting(
	name: String,
	defaultValue: Set<T>,
	noinline options: () -> Collection<T>,
	description: String = "",
	displayClassName: Boolean = false,
	serialize: Boolean = false,
	noinline visibility: () -> Boolean = { true }
) = typedCollectionSetting<T, MutableSet<T>>(name, defaultValue.toMutableSet(), options, { SettingSet(it) }, description, displayClassName, serialize, visibility)

@ConfigEntryDsl
@JvmName("listSetting4")
inline fun <reified T : Any> Config.listSetting(
	name: String,
	defaultValue: List<T>,
	immutableList: Collection<T> = defaultValue,
	description: String = "",
	displayClassName: Boolean = false,
	serialize: Boolean = false,
	noinline visibility: () -> Boolean = { true }
) = typedCollectionSetting<T, MutableList<T>>(name, defaultValue.toMutableList(), { immutableList }, { SettingList(it) }, description, displayClassName, serialize, visibility)

@ConfigEntryDsl
@JvmName("listSetting5")
inline fun <reified T : Any> Config.listSetting(
	name: String,
	defaultValue: List<T>,
	noinline options: () -> Collection<T>,
	description: String = "",
	displayClassName: Boolean = false,
	serialize: Boolean = false,
	noinline visibility: () -> Boolean = { true }
) = typedCollectionSetting<T, MutableList<T>>(name, defaultValue.toMutableList(), options, { SettingList(it) }, description, displayClassName, serialize, visibility)

@ConfigEntryDsl
inline fun <reified T : Any, C : MutableCollection<T>> Config.typedCollectionSetting(
	name: String,
	defaultValue: C,
	noinline options: () -> Collection<T>,
	noinline wrap: (SettingEntries<T>) -> C,
	description: String = "",
	displayClassName: Boolean = false,
	serialize: Boolean = false,
	noinline visibility: () -> Boolean = { true }
) = setting(name) { layer ->
	if (displayClassName) ClassCollectionSetting(name, description, this, layer, visibility, options, defaultValue, wrap)
	else CollectionSetting(name, description, this, layer, visibility, defaultValue, options, typeFactory.constructCollectionType(Collection::class.java, T::class.java), serialize, wrap)
}

/**
 * This generic collection settings handles all [Comparable] values (i.e., not classes). Unless [serialize] is set,
 * its values are saved by their [key] and loaded by looking that key up in the [options].
 * This behavior is by design. If you wish to store collections of non-comparable values you must use [ClassCollectionSetting].
 *
 * The [options] are read again every time they are needed, so they may change between launches or while the
 * client runs. The saved entries are stored as they are and matched against the options on every read. An entry
 * that names nothing is listed in [SettingCollection.missing] and saved again, so it comes back together with what it names.
 *
 * If you wish to use a different codec or simply display values differently, you must create your own
 * collection setting.
 *
 * @see [com.lambda.config.Config]
 */
open class CollectionSetting<R : Any, C : MutableCollection<R>>(
	name: String,
	description: String,
	config: Config,
	layer: SettingEntryLayer<CollectionSetting<R, C>, C>,
	visibility: () -> Boolean,
	defaultValue: C,
	var options: () -> Collection<R>,
	override val type: JavaType,
	val serialize: Boolean,
	private val wrap: (SettingEntries<R>) -> C
) : Setting<C>(
	name,
	description,
	defaultValue,
	layer,
	config,
	visibility
) {
	val immutableCollection get() = options()
	val saved get() = nodes(originalCore.value)
	val missing get() = (core.value as? SettingCollection)?.missing.orEmpty()

	open val option: (@Composable (R) -> Unit)? = null

	var acceptsAny = false

	@Volatile
	private var lookup: SettingOptions<R>? = null

	val selectListeners = mutableListOf<SafeContext.(R) -> Unit>()
	val unsafeSelectListeners = mutableListOf<(R) -> Unit>()
	val deselectListeners = mutableListOf<SafeContext.(R) -> Unit>()
	val unsafeDeselectListeners = mutableListOf<(R) -> Unit>()

	init {
		core.value = adopt(defaultValue)
		core.defaultValue = adopt(defaultValue)
	}

	override fun isModified(core: EntryCore<C>): Boolean {
		val value = nodes(core.value)
		val default = nodes(core.defaultValue)
		return value.size != default.size || !value.containsAll(default)
	}

	@Composable
	override fun Gui() = CollectionButton(this)

	override fun adopt(value: C): C = wrapped(nodes(value))

	override fun setValue(thisRef: Any?, property: KProperty<*>, newValue: C) =
		super.setValue(thisRef, property, adopt(newValue))

	private fun wrapped(nodes: List<JsonNode>) = wrap(SettingEntries(nodes, ::node, ::available))

	private fun nodes(stored: C) = (stored as? SettingCollection)?.nodes ?: stored.map(::node)

	private fun node(item: R): JsonNode =
		if (serialize) mapper.valueToTree(item)
		else StringNode.valueOf(key(item))

	private fun available(): SettingOptions<R> {
		val now = options()
		val current = lookup?.takeIf { it.matches(now) } ?: available(now)
		lookup = current
		return current
	}

	private fun available(source: Collection<R>): SettingOptions<R> {
		val keyed by lazy { buildMap { source.forEach { putIfAbsent(node(it), it) } } }
		val allowed by lazy { source as? Set<R> ?: source.toHashSet() }
		return SettingOptions(source) { entry ->
			keyed[entry]
				?: if (!serialize) null
				else runCatching { mapper.treeToValue<R>(entry, type.contentType) }.getOrNull()?.takeIf { acceptsAny || it in allowed }
		}
	}

	open fun label(item: R): String = item.toString()

	open fun key(item: R): String = item.toString()

	open fun icon(item: R): ItemStack? = null

	fun select(item: R) {
		if (item in value) return
		value.add(item)
		unsafeSelectListeners.forEach { it(item) }
		runSafe { selectListeners.forEach { it(item) } }
	}

	fun deselect(item: R) {
		if (item !in value) return
		value.remove(item)
		unsafeDeselectListeners.forEach { it(item) }
		runSafe { deselectListeners.forEach { it(item) } }
	}

	fun forget(entry: JsonNode) {
		(value as? SettingCollection)?.let { it.nodes = it.nodes.minusElement(entry) }
	}

	fun replace(item: R, replacement: R) {
		val view = value as? SettingCollection ?: return
		val stored = value.firstOrNull { it == item } ?: return
		val old = node(stored)
		view.nodes = view.nodes.map { if (it == old) node(replacement) else it }
	}

	fun load(nodes: List<JsonNode>) {
		originalCore.value = wrapped(nodes)
	}

	fun invertSelection() {
		val selected = value.toSet()
		immutableCollection.forEach { if (it in selected) deselect(it) else select(it) }
	}
}

@ConfigEntryDsl
fun <T : CollectionSetting<*, *>> T.acceptAny() =
	apply { acceptsAny = true }

@ConfigEntryDsl
fun <T : CollectionSetting<R, *>, R : Any> T.onSelect(block: SafeContext.(R) -> Unit) =
	apply { selectListeners.add(block) }

@ConfigEntryDsl
fun <T : CollectionSetting<R, *>, R : Any> T.onSelectUnsafe(block: (R) -> Unit) =
	apply { unsafeSelectListeners.add(block) }

@ConfigEntryDsl
fun <T : CollectionSetting<R, *>, R : Any> T.onDeselect(block: SafeContext.(R) -> Unit) =
	apply { deselectListeners.add(block) }

@ConfigEntryDsl
fun <T : CollectionSetting<R, *>, R : Any> T.onDeselectUnsafe(block: (R) -> Unit) =
	apply { unsafeDeselectListeners.add(block) }

@ConfigEditorD5l
fun <C : MutableCollection<R>, R : Any> SettingEditBuilder<C>.immutableCollection(collection: Collection<R>) =
	immutableCollection { collection }

@Suppress("unchecked_cast")
@ConfigEditorD5l
fun <C : MutableCollection<R>, R : Any> SettingEditBuilder<C>.immutableCollection(options: () -> Collection<R>) {
	(entries as Collection<CollectionSetting<R, C>>).forEach { it.options = options }
}
