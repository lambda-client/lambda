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

package com.lambda.config.settings.collections

import tools.jackson.databind.JsonNode

class SettingSet<R : Any>(
	private val entries: SettingEntries<R>
) : AbstractMutableSet<R>(), SettingCollection by entries {
	override val size get() = entries.current.items.size

	override fun contains(element: R) = element in entries.current.selected

	override fun add(element: R): Boolean {
		val node = entries.node(element)
		if (node in entries.nodes) return false
		entries.nodes = entries.nodes.plusElement(node)
		return true
	}

	override fun remove(element: R) = entries.remove(element)

	override fun iterator() = entries.iterator()
}

class SettingList<R : Any>(
	private val entries: SettingEntries<R>
) : AbstractMutableList<R>(), SettingCollection by entries {
	override val size get() = entries.current.items.size

	override fun get(index: Int) = entries.current.items[index]

	override fun add(index: Int, element: R) {
		val current = entries.current
		val slot = current.slots.getOrElse(index) { current.nodes.size }
		entries.nodes = current.nodes.toMutableList().apply { add(slot, entries.node(element)) }
	}

	override fun removeAt(index: Int): R {
		val current = entries.current
		val item = current.items[index]
		entries.nodes = current.nodes.toMutableList().apply { removeAt(current.slots[index]) }
		return item
	}

	override fun set(index: Int, element: R): R {
		val current = entries.current
		val item = current.items[index]
		entries.nodes = current.nodes.toMutableList().apply { set(current.slots[index], entries.node(element)) }
		return item
	}
}

class SettingEntries<R : Any>(
	@Volatile override var nodes: List<JsonNode>,
	val node: (R) -> JsonNode,
	private val options: () -> SettingOptions<R>
) : SettingCollection {

	@Volatile
	private var resolved: Resolved<R>? = null

	internal val current: Resolved<R>
		get() {
			val nodes = nodes
			val options = options()
			val current = resolved
				?.takeIf { it.nodes === nodes && it.options === options }
				?: Resolved(nodes, options)
			resolved = current
			return current
		}

	override val missing get() = current.missing

	fun remove(item: R): Boolean {
		val current = current
		val gone = current.slots.filterIndexed { index, _ -> current.items[index] == item }
		if (gone.isEmpty()) return false
		nodes = current.nodes.filterIndexed { index, _ -> index !in gone }
		return true
	}

	fun iterator() =
		object : MutableIterator<R> {
			private val items = current.items.iterator()
			private var last: R? = null

			override fun hasNext() = items.hasNext()

			override fun next() = items.next().also { last = it }

			override fun remove() {
				last?.let { this@SettingEntries.remove(it) }
				last = null
			}
		}
}

internal class Resolved<R : Any>(
	val nodes: List<JsonNode>,
	val options: SettingOptions<R>
) {
	val slots: List<Int>
	val items: List<R>
	val missing: List<JsonNode>
	val selected by lazy { items.toHashSet() }

	init {
		val slots = mutableListOf<Int>()
		val items = mutableListOf<R>()
		val missing = mutableListOf<JsonNode>()
		nodes.forEachIndexed { index, node ->
			val item = options.resolve(node)
			if (item == null) missing.add(node)
			else {
				slots.add(index)
				items.add(item)
			}
		}
		this.slots = slots
		this.items = items
		this.missing = missing
	}
}

class SettingOptions<R : Any>(
	private val source: Collection<R>,
	val resolve: (JsonNode) -> R?
) {
	private val size = source.size

	fun matches(now: Collection<R>) = now.size == size && (now === source || now == source)
}

interface SettingCollection {
	var nodes: List<JsonNode>
	val missing: List<JsonNode>
}
