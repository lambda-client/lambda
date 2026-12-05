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

package com.lambda.interaction.container.selection

import com.lambda.Lambda.mc
import com.lambda.interaction.container.Container
import com.lambda.interaction.container.ContainerDslMarker
import com.lambda.interaction.container.SlotIdentity
import com.lambda.interaction.container.SlotPrediction
import com.lambda.interaction.container.identity
import com.lambda.interaction.container.stackIn
import com.lambda.interaction.manager.managers.inventory.InventoryManager
import com.lambda.threading.runSafe
import com.lambda.util.EnchantmentUtils.getEnchantment
import com.lambda.util.item.ItemStackUtils.shulkerBoxStacks
import com.lambda.util.item.ItemUtils
import net.minecraft.block.Block
import net.minecraft.block.BlockState
import net.minecraft.component.ComponentType
import net.minecraft.component.DataComponentTypes
import net.minecraft.enchantment.Enchantment
import net.minecraft.item.Item
import net.minecraft.item.ItemStack
import net.minecraft.item.consume.UseAction
import net.minecraft.registry.RegistryKey
import net.minecraft.registry.tag.TagKey
import net.minecraft.screen.slot.Slot
import net.minecraft.util.math.BlockPos
import java.util.*
import kotlin.math.min
import kotlin.time.Instant

@ContainerDslMarker
fun Item.select(count: Int = 1) = stackSelection(count) { isItem(this@select) }

@ContainerDslMarker
fun ItemStack.select(count: Int = 1) = stackSelection(count) { isItemStack(this@select) }

@ContainerDslMarker
fun SlotIdentity.select(count: Int = resolve()?.stack?.count ?: 1) = stackSelection(count) { isSlot(this@select) }

fun stackSelection(
	count: Int = 1,
	builder: StackSelectionBuilder.() -> Unit = {}
) = StackSelectionBuilder(count).apply(builder).build()

fun StackSelection.mutate(
	count: Int = this.count,
	builder: StackSelectionBuilder.() -> Unit = {}
) = StackSelectionBuilder(this, count).apply(builder).build()

class StackSelection @ContainerDslMarker internal constructor(
	val count: Int = 1,
	val whitelistedSlots: Collection<SlotIdentity> = emptyList(),
	val blacklistedSlots: Collection<SlotIdentity> = emptyList(),
	val item: Item? = null,
	val itemStack: ItemStack? = null,
	val shulkerBoxScope: ShulkerBoxScope = ShulkerBoxScope.Both,
	val countEmptyAsOne: Boolean = false,
	val alwaysWholeStacks: Boolean = false,
	val predictFutureStates: Boolean = false,
	val comparator: Comparator<StackAndSlot<*>>? = null,
	val selector: (ItemStack, Slot?) -> Boolean,
) {
	val optimalStack = itemStack ?: item?.let { ItemStack(it, it.maxCount) }

	val isUnbounded: Boolean get() = count < 0

	@ContainerDslMarker
	fun bestMatch(stacks: Iterable<ItemStack>) = filter(stacks).firstOrNull()

	@ContainerDslMarker
	fun bestMatch(slots: Iterable<Slot>) = filter(slots).firstOrNull()

	@ContainerDslMarker
	fun bestMatch(stackAndSlots: Iterable<StackAndSlot<*>>) = filter(stackAndSlots).firstOrNull()

	@ContainerDslMarker
	fun match(stacks: Iterable<ItemStack>) = stacks.find(::matches)

	@ContainerDslMarker
	fun match(slots: Iterable<Slot>) = slots.find(::matches)

	@ContainerDslMarker
	fun match(stackAndSlots: Iterable<StackAndSlot<*>>) = stackAndSlots.find(::matches)

	@ContainerDslMarker
	fun matches(stack: ItemStack) = matches(stack, null)

	@ContainerDslMarker
	fun matches(slot: Slot) = matches(slot.stack, slot)

	@ContainerDslMarker
	fun matches(stackAndSlot: StackAndSlot<*>) = matches(stackAndSlot.stack, stackAndSlot.slot)

	@ContainerDslMarker
	fun matches(stack: ItemStack, slot: Slot?): Boolean {
		val matchesSelf = selector(stack, slot)
		return when (shulkerBoxScope.inShulkerBox) {
			true -> stack.shulkerBoxStacks.any { selector(it, null) }
			false -> matchesSelf
			null -> matchesSelf || stack.shulkerBoxStacks.any { selector(it, null) }
		}
	}

	@ContainerDslMarker
	@JvmName("filter1")
	fun filter(
		stacks: Iterable<ItemStack>,
		sorted: Boolean = true
	) = stacks
		.let { if (whitelistedSlots.isNotEmpty()) emptyList() else it }
		.asSequence()
		.filter(::matches)
		.let {
			if (sorted && comparator != null)
				it.map { StackAndSlot(it, null) }
					.sortedWith(comparator)
					.map { it.stack }
			else it
		}
		.toList()

	@ContainerDslMarker
	@JvmName("filter2")
	fun filter(
		slots: Iterable<Slot>,
		sorted: Boolean = true,
		prediction: SlotPrediction? = null
	) = slots
		.let { slots ->
			if (whitelistedSlots.isNotEmpty()) {
				slots.filter { it.identity() in whitelistedSlots }
			} else slots
		}
		.filter { it.identity() !in blacklistedSlots }
		.filter { matches(prediction.stackIn(it), it) }
		.let {
			if (sorted && comparator != null)
				it.map { StackAndSlot(prediction.stackIn(it), it) }
					.sortedWith(comparator)
					.map { it.slot }
			else it
		}
		.toList()

	@ContainerDslMarker
	@JvmName("filter3")
	fun filter(
		stackAndSlots: Iterable<StackAndSlot<*>>,
		sorted: Boolean = true
	) = stackAndSlots
		.asSequence()
		.let { stackAndSlots ->
			if (whitelistedSlots.isNotEmpty()) stackAndSlots.filter { it.slot?.identity() in whitelistedSlots }
			else stackAndSlots
		}
		.filter { it.slot?.identity() !in blacklistedSlots }
		.filter(::matches)
		.let {
			if (sorted && comparator != null) it.sortedWith(comparator)
			else it
		}
		.toList()

	@ContainerDslMarker
	infix fun isIn(container: Container) =
		container.count(this) >= count

	@ContainerDslMarker
	fun isIn(vararg containers: Container) =
		containers.sumOf { it.count(this) } >= count

	@ContainerDslMarker
	infix fun isIn(containers: Iterable<Container>) =
		containers.sumOf { it.count(this) } >= count

	@ContainerDslMarker
	infix fun spaceIn(container: Container) =
		container.spaceLeft(this) >= count

	@ContainerDslMarker
	fun spaceIn(vararg containers: Container) =
		containers.sumOf { it.spaceLeft(this) } >= count

	@ContainerDslMarker
	infix fun spaceIn(containers: Iterable<Container>) =
		containers.sumOf { it.spaceLeft(this) } >= count

	@ContainerDslMarker
	fun canInsert(slot: Slot) =
		optimalStack?.let { !it.isEmpty && slot.canInsert(it) } ?: true

	@ContainerDslMarker
	fun emptySpace(slots: Iterable<Slot>, prediction: SlotPrediction? = null) =
		slots.sumOf { slot ->
			if (prediction.stackIn(slot).isEmpty && canInsert(slot)) {
				optimalStack?.let {
					min(it.maxCount, slot.maxItemCount)
				} ?: slot.maxItemCount.coerceAtMost(64)
			} else 0
		}

	companion object {
		const val UNBOUNDED = -1

		val EVERYTHING = StackSelection(UNBOUNDED) { _, _ -> true }
		val NOTHING = StackSelection { _, _ -> false }
		val ALL_EMPTY = stackSelection(UNBOUNDED) { isEmpty(); countEmptyAsOne() }
		val ALL_NOT_EMPTY = stackSelection(UNBOUNDED) { notEmpty() }
		val ALL_PREDICTED = stackSelection(UNBOUNDED) { predictFutureStates() }
	}
}

@ContainerDslMarker
class StackSelectionBuilder @ContainerDslMarker internal constructor(
	private var count: Int = 1
) {
	private val whitelistedSlots = mutableListOf<SlotIdentity>()
	private val blacklistedSlots = mutableListOf<SlotIdentity>()
	private var selector: (ItemStack, Slot?) -> Boolean = { _, _ -> true }
	private var item: Item? = null
	private var itemStack: ItemStack? = null
	private var comparator: Comparator<StackAndSlot<*>>? = null
	private var shulkerBoxScope: ShulkerBoxScope = ShulkerBoxScope.NotInShulkerBox
	private var countEmptyAsOne = false
	private var alwaysWholeStacks = false
	private var predictFutureStates = false

	@ContainerDslMarker
	internal constructor(
		selection: StackSelection,
		count: Int = selection.count
	) : this(count) {
		this.whitelistedSlots.addAll(selection.whitelistedSlots)
		this.blacklistedSlots.addAll(selection.blacklistedSlots)
		this.selector = selection.selector
		this.item = selection.item
		this.itemStack = selection.itemStack
		this.comparator = selection.comparator
		this.shulkerBoxScope = selection.shulkerBoxScope
		this.countEmptyAsOne = selection.countEmptyAsOne
		this.alwaysWholeStacks = selection.alwaysWholeStacks
		this.predictFutureStates = selection.predictFutureStates
	}

	fun withSelector(selection: StackSelection) {
		appendSelector(selection.selector)
		whitelistedSlots.addAll(selection.whitelistedSlots)
		blacklistedSlots.addAll(selection.blacklistedSlots)
	}

	fun withoutSelector(selection: StackSelection) {
		appendSelector { stack, slot -> !selection.selector(stack, slot) }
		whitelistedSlots.addAll(selection.blacklistedSlots)
		blacklistedSlots.addAll(selection.whitelistedSlots)
	}

	fun isSlot(slot: SlotIdentity) {
		whitelistedSlots.add(slot)
		appendSelector { _, s -> s?.identity() == slot }
	}

	fun notSlot(slot: SlotIdentity) {
		blacklistedSlots.add(slot)
		appendSelector { _, s -> s?.identity() != slot }
	}

	fun ofAnySlots(vararg slots: SlotIdentity) {
		whitelistedSlots.addAll(slots)
		appendSelector { _, slot -> slot?.identity() in slots }
	}

	fun noneOfSlots(vararg slots: SlotIdentity) {
		blacklistedSlots.addAll(slots)
		appendSelector { _, slot -> slot?.identity() !in slots }
	}

	fun isItem(item: Item) {
		this.item = item
		appendSelector { stack, _ -> stack.item == item }
	}

	fun notItem(item: Item) {
		appendSelector { stack, _ -> stack.item != item }
	}

	inline fun <reified T : Item> isItem() {
		val kClass = T::class
		appendSelector { stack, _ -> stack.item::class == kClass }
	}

	inline fun <reified T : Item> notItem() {
		val kClass = T::class
		appendSelector { stack, _ -> stack.item::class != kClass }
	}

	fun isItemStack(stack: ItemStack) {
		this.itemStack = stack
		appendSelector { s, _ -> ItemStack.areEqual(s, stack) }
	}

	fun notItemStack(stack: ItemStack) {
		appendSelector { s, _ -> !ItemStack.areEqual(s, stack) }
	}

	fun isItemStackByRef(stack: ItemStack) {
		this.itemStack = stack
		appendSelector { s, _ -> s === stack }
	}

	fun notItemStackByRef(stack: ItemStack) {
		appendSelector { s, _ -> s !== stack }
	}

	fun alsoInShulkerBoxes() {
		shulkerBoxScope = ShulkerBoxScope.Both
	}

	fun onlyInShulkerBoxes() {
		shulkerBoxScope = ShulkerBoxScope.InShulkerBox
	}

	fun ofAnyItems(vararg items: Item) {
		appendSelector { stack, _ -> stack.item in items }
	}

	fun ofAnyItems(items: Iterable<Item>) {
		appendSelector { stack, _ -> items.contains(stack.item) }
	}

	fun noneOfItems(vararg items: Item) {
		appendSelector { stack, _ -> stack.item !in items }
	}

	fun noneOfItems(items: Iterable<Item>) {
		appendSelector { stack, _ -> !items.contains(stack.item) }
	}

	fun isShulkerBox() {
		appendSelector { stack, _ -> stack.item in ItemUtils.SHULKER_BOXES }
	}

	fun notShulkerBox() {
		appendSelector { stack, _ -> stack.item !in ItemUtils.SHULKER_BOXES }
	}

	fun withName(name: String) {
		appendSelector { stack, _ -> stack.name.string == name }
	}

	fun withoutName(name: String) {
		appendSelector { stack, _ -> stack.name.string != name }
	}

	fun ofAnyStacks(stacks: Iterable<ItemStack>) {
		appendSelector { stack, _ -> stacks.contains(stack) }
	}

	fun noneOfStacks(stacks: Iterable<ItemStack>) {
		appendSelector { stack, _ -> !stacks.contains(stack) }
	}

	fun isEfficientForBreaking(blockState: BlockState) {
		appendSelector { itemStack, _ ->
			!hasEfficientTool(blockState) || itemStack.item.getMiningSpeed(itemStack, blockState) > 1f
		}
	}

	fun notEfficientForBreaking(blockState: BlockState) {
		appendSelector { itemStack, _ ->
			!hasEfficientTool(blockState) || itemStack.item.getMiningSpeed(itemStack, blockState) <= 1f
		}
	}

	private fun hasEfficientTool(blockState: BlockState) =
		efficientToolCache.getOrPut(blockState) {
			ItemUtils.TOOLS.any { it.getMiningSpeed(it.defaultStack, blockState) > 1f }
		}

	fun isSuitableForBreaking(blockState: BlockState) {
		appendSelector { itemStack, _ ->
			!blockState.isToolRequired || itemStack.isSuitableFor(blockState)
		}
	}

	fun notSuitableForBreaking(blockState: BlockState) {
		appendSelector { itemStack, _ ->
			blockState.isToolRequired && !itemStack.isSuitableFor(blockState)
		}
	}

	fun canMine(blockState: BlockState, pos: BlockPos) {
		appendSelector { itemStack, _ ->
			runSafe { itemStack.canMine(blockState, world, pos, player) } == true
		}
	}

	fun cannotMine(blockState: BlockState, pos: BlockPos) {
		appendSelector { itemStack, _ ->
			runSafe { itemStack.canMine(blockState, world, pos, player) } == false
		}
	}

	fun withTag(tag: TagKey<Item>) {
		appendSelector { stack, _ -> stack.isIn(tag) }
	}

	fun withoutTag(tag: TagKey<Item>) {
		appendSelector { stack, _ -> !stack.isIn(tag) }
	}

	fun withUseAction(action: UseAction) {
		appendSelector { stack, _ -> stack.useAction == action }
	}

	fun withoutUseAction(action: UseAction) {
		appendSelector { stack, _ -> stack.useAction != action }
	}

	fun isTool() = withComponent(DataComponentTypes.TOOL)

	fun notTool() = withoutComponent(DataComponentTypes.TOOL)

	fun isFood() = withComponent(DataComponentTypes.FOOD)

	fun notFood() = withoutComponent(DataComponentTypes.FOOD)

	fun withComponent(type: ComponentType<*>) {
		appendSelector { stack, _ -> stack.components.contains(type) }
	}

	fun withoutComponent(type: ComponentType<*>) {
		appendSelector { stack, _ -> !stack.components.contains(type) }
	}

	fun isBlock(block: Block) {
		item = block.asItem()
		appendSelector { stack, _ -> stack.item == block.asItem() }
	}

	fun notBlock(block: Block) {
		appendSelector { stack, _ -> stack.item != block.asItem() }
	}

	fun withDamage(damage: Int) {
		appendSelector { stack, _ -> stack.damage == damage }
	}

	fun withoutDamage(damage: Int) {
		appendSelector { stack, _ -> stack.damage != damage }
	}

	fun withEnchantment(enchantment: RegistryKey<Enchantment>, level: Int = -1) {
		appendSelector { stack, _ ->
			if (level < 0) stack.getEnchantment(enchantment) > 0
			else stack.getEnchantment(enchantment) == level
		}
	}

	fun withoutEnchantment(enchantment: RegistryKey<Enchantment>, level: Int = -1) {
		appendSelector { stack, _ ->
			if (level < 0) stack.getEnchantment(enchantment) <= 0
			else stack.getEnchantment(enchantment) != level
		}
	}

	fun isEmpty() {
		appendSelector { stack, _ -> stack.isEmpty }
	}

	fun countEmptyAsOne() {
		this.countEmptyAsOne = true
	}

	fun alwaysWholeStacks() {
		this.alwaysWholeStacks = true
	}

	fun predictFutureStates() {
		this.predictFutureStates = true
	}

	fun notEmpty() {
		appendSelector { stack, _ -> !stack.isEmpty }
	}

	fun predicate(predicate: (ItemStack, Slot?) -> Boolean) {
		appendSelector { stack, slot -> predicate(stack, slot) }
	}

	fun canInsert(stack: ItemStack) {
		appendSelector { _, slot -> slot?.canInsert(stack) == true }
	}

	fun cannotInsert(stack: ItemStack) {
		appendSelector { _, slot -> slot?.canInsert(stack) == false }
	}

	fun canInsert(selection: StackSelection) {
		selection.optimalStack?.let { canInsert(it) }
	}

	fun cannotInsert(selection: StackSelection) {
		selection.optimalStack?.let { cannotInsert(it) }
	}

	fun canInsert() {
		val optimal = itemStack ?: item?.let { ItemStack(it, count) }
		optimal?.let { canInsert(it) }
	}

	fun cannotInsert() {
		val optimal = itemStack ?: item?.let { ItemStack(it, count) }
		optimal?.let { cannotInsert(it) }
	}

	fun sortedWith(newComparator: Comparator<StackAndSlot<*>>) {
		comparator = comparator?.thenComparing(newComparator) ?: newComparator
	}

	fun sortedWith(comparatorSupplier: () -> Comparator<StackAndSlot<*>>) {
		sortedWith(comparatorSupplier())
	}

	fun sortedByMatches(stackSelection: StackSelection) {
		sortedWith {
			compareByDescending { stackSelection.matches(it) }
		}
	}

	fun sortedByMatches(stackSelectionSupplier: () -> StackSelection) {
		sortedWith {
			compareByDescending { stackSelectionSupplier().matches(it) }
		}
	}

	fun sortedByMismatches(stackSelection: StackSelection) {
		sortedWith {
			compareBy { stackSelection.matches(it) }
		}
	}

	fun sortedByMismatches(stackSelectionSupplier: () -> StackSelection) {
		sortedWith {
			compareBy { stackSelectionSupplier().matches(it) }
		}
	}

	fun sortedByBestContentMatch(expectedContents: List<ItemStack>) {
		val expectedFrequencies = expectedContents
			.filter { !it.isEmpty }
			.groupingBy { it.item }
			.eachCount()
		sortedWith(
			compareByDescending {
				val currentFrequencies = it.stack.shulkerBoxStacks
					.filter { !it.isEmpty }
					.groupingBy { it.item }
					.eachCount()
				expectedFrequencies.asSequence().fold(0) { acc, (item, count) ->
					 acc + minOf(count, currentFrequencies[item] ?: 0)
				}
			}
		)
	}

	fun sortedByWorstContentMatch(expectedContents: List<ItemStack>) {
		val expectedFrequencies = expectedContents
			.filter { !it.isEmpty }
			.groupingBy { it.item }
			.eachCount()
		sortedWith(
			compareBy {
				val currentFrequencies = it.stack.shulkerBoxStacks
					.filter { !it.isEmpty }
					.groupingBy { it.item }
					.eachCount()
				expectedFrequencies.asSequence().fold(0) { acc, (item, count) ->
					acc + minOf(count, currentFrequencies[item] ?: 0)
				}
			}
		)
	}

	fun sortedBySlotMatch(slot: SlotIdentity) {
		sortedWith {
			compareByDescending {
				it.slot?.identity() == slot
			}
		}
	}

	fun sortedBySlotMismatch(slot: SlotIdentity) {
		sortedWith {
			compareBy {
				it.slot?.identity() == slot
			}
		}
	}

	fun sortedByRecentChange() {
		sortedWith(
			compareByDescending {
				val syncId = mc.player?.currentScreenHandler?.syncId
				it.slot?.let { slot ->
					syncId?.let { id ->
						InventoryManager.lastSlotChange(id, slot.id)
					}
				} ?: Instant.DISTANT_PAST
			}
		)
	}

	fun sortedByOldestChange() {
		sortedWith {
			compareBy {
				val syncId = mc.player?.currentScreenHandler?.syncId
				it.slot?.let { slot ->
					syncId?.let { id ->
						InventoryManager.lastSlotChange(id, slot.id)
					}
				} ?: Instant.DISTANT_PAST
			}
		}
	}

	@PublishedApi
	internal fun appendSelector(selector: (ItemStack, Slot?) -> Boolean) {
		val currentSelector = this.selector
		this.selector = { stack, slot ->
			currentSelector(stack, slot) && selector(stack, slot)
		}
	}

	internal fun build() =
		StackSelection(
			count,
			whitelistedSlots,
			blacklistedSlots,
			item,
			itemStack,
			shulkerBoxScope,
			countEmptyAsOne,
			alwaysWholeStacks,
			predictFutureStates,
			comparator,
			selector
		)

	companion object {
		private val efficientToolCache = Collections.synchronizedMap<BlockState, Boolean>(mutableMapOf())
	}
}

data class StackAndSlot<T : Slot?>(val stack: ItemStack, val slot: T)

enum class ShulkerBoxScope(val inShulkerBox: Boolean?) {
	Both(null),
	InShulkerBox(true),
	NotInShulkerBox(false)
}