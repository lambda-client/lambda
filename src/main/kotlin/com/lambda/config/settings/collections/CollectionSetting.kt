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
) = typedCollectionSetting<T, MutableSet<T>>(name, defaultValue.toMutableSet(), { immutableList }, { items, missing -> SettingSet(items, missing) }, description, displayClassName, serialize, visibility)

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
) = typedCollectionSetting<T, MutableSet<T>>(name, defaultValue.toMutableSet(), options, { items, missing -> SettingSet(items, missing) }, description, displayClassName, serialize, visibility)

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
) = typedCollectionSetting<T, MutableList<T>>(name, defaultValue.toMutableList(), { immutableList }, { items, missing -> SettingList(items, missing) }, description, displayClassName, serialize, visibility)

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
) = typedCollectionSetting<T, MutableList<T>>(name, defaultValue.toMutableList(), options, { items, missing -> SettingList(items, missing) }, description, displayClassName, serialize, visibility)

@ConfigEntryDsl
inline fun <reified T : Any, C : MutableCollection<T>> Config.typedCollectionSetting(
	name: String,
	defaultValue: C,
	noinline options: () -> Collection<T>,
	noinline wrap: (Collection<T>, List<JsonNode>) -> SettingCollection<C>,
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
 * client runs. A saved entry that cannot be loaded, because what it names is gone, is kept in the value's
 * [SettingCollection.missing] and saved again, so it comes back together with what it names.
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
	private val wrap: (Collection<R>, List<JsonNode>) -> SettingCollection<C>
) : Setting<C>(
	name,
	description,
	wrap(defaultValue, emptyList()).collection,
	wrap(defaultValue, emptyList()).collection,
	layer,
	config,
	visibility
) {
	override var value: C
		get() = super.value
		set(newVal) {
			super.value = build(newVal, newVal.missing)
		}

	val immutableCollection get() = options()
	val missing get() = value.missing

	val selectListeners = mutableListOf<SafeContext.(R) -> Unit>()
	val unsafeSelectListeners = mutableListOf<(R) -> Unit>()
	val deselectListeners = mutableListOf<SafeContext.(R) -> Unit>()
	val unsafeDeselectListeners = mutableListOf<(R) -> Unit>()

	override fun isModified(core: EntryCore<C>) =
		with(core) {
			value.missing.isNotEmpty() || value.size != defaultValue.size || defaultValue.any { !value.contains(it) }
		}

	@Composable
	override fun Gui() = CollectionButton(this)

	private fun build(items: Collection<R>, missing: List<JsonNode>) = wrap(items, missing).collection

	private fun owned(): C {
		if (core.value === core.defaultValue) core.value = build(core.value, core.value.missing)
		return core.value
	}

	open fun label(item: R): String = item.toString()

	open fun key(item: R): String = item.toString()

	open fun icon(item: R): ItemStack? = null

	fun select(item: R) {
		if (item in value) return
		owned().add(item)
		unsafeSelectListeners.forEach { it(item) }
		runSafe { selectListeners.forEach { it(item) } }
	}

	fun deselect(item: R) {
		if (item !in value) return
		owned().remove(item)
		unsafeDeselectListeners.forEach { it(item) }
		runSafe { deselectListeners.forEach { it(item) } }
	}

	fun forget(entry: JsonNode) {
		core.value = build(value, missing.minusElement(entry))
	}

	fun load(items: Collection<R>, missing: List<JsonNode>) {
		originalCore.value = build(items, missing)
	}

	fun invertSelection() {
		val selected = value.toSet()
		immutableCollection.forEach { if (it in selected) deselect(it) else select(it) }
	}
}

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
