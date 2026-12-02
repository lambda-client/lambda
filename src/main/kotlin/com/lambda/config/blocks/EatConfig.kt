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

package com.lambda.config.blocks

import com.lambda.config.blocks.EatConfig.Companion.reasonEating
import com.lambda.context.Automated
import com.lambda.context.AutomatedSafeContext
import com.lambda.interaction.container.selection.StackAndSlot
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.task.TaskMarker
import com.lambda.task.tasks.eat
import com.lambda.threading.runSafe
import com.lambda.util.Describable
import com.lambda.util.NamedEnum
import com.lambda.util.item.ItemUtils.nutrition
import net.minecraft.entity.effect.StatusEffects
import net.minecraft.item.Item
import net.minecraft.item.ItemStack

interface EatConfig {
    val eatOnHunger: Boolean
    val minFoodLevel: Int
    val nutritiousFood: Collection<Item>
    val saturated: Saturation

    val eatOnFire: Boolean
    val resistanceFood: Collection<Item>

    val eatOnDamage: Boolean
    val minDamage: Int
    val regenerationFood: Collection<Item>

    val selectionPriority: SelectionPriority
    val ignoreBadFood: Boolean
    val badFood: Collection<Item>

    enum class Saturation(
        override val displayName: String,
        override val description: String
    ): NamedEnum, Describable {
        EatSmart("Eat Smart", "Eats until the next food would exceed the hunger limit."),
        EatUntilFull("Eat Until Full", "Eats food until the hunger bar is completely full. May waste some food."),
    }

    @Suppress("unused")
    enum class SelectionPriority(
        val comparator: Comparator<StackAndSlot<*>>,
        override val displayName: String,
        override val description: String
    ): NamedEnum, Describable {
        LeastNutritious(
            compareBy { it.stack.item.nutrition },
            "Least Nutritious",
            "Eats food items with the least nutritional value."
        ),
        MostNutritious(
            compareByDescending { it.stack.item.nutrition },
            "Most Nutritious",
            "Eats food items with the most nutritional value."
        )
    }

    enum class Reason(
        val message: (ItemStack) -> String,
        val reason: AutomatedSafeContext.() -> Boolean
    ) {
        Fire(
            { "Eating ${it.item.name.string} due to Fire" },
            { eatConfig.eatOnFire && player.isOnFire && !player.hasStatusEffect(StatusEffects.FIRE_RESISTANCE) }
        ),
        Damage(
            { "Eating ${it.item.name.string} due to Damage" },
            { eatConfig.eatOnDamage && player.health <= eatConfig.minDamage && !player.hasStatusEffect(StatusEffects.REGENERATION) }
        ),
        Hunger(
            { "Eating ${it.item.name.string} due to Hunger" },
            { eatConfig.eatOnHunger && player.hungerManager.foodLevel <= eatConfig.minFoodLevel }
        );

        context(automated: Automated)
        fun shouldKeepEating(stack: ItemStack?) = runSafe {
            if (stack == null || stack.isEmpty) return@runSafe false
            when(this@Reason) {
                Hunger -> when(automated.eatConfig.saturated) {
                    Saturation.EatSmart -> stack.item.nutrition + player.hungerManager.foodLevel <= 20
                    Saturation.EatUntilFull -> player.hungerManager.isNotFull
                }
                Damage -> !player.hasStatusEffect(StatusEffects.REGENERATION)
                Fire -> !player.hasStatusEffect(StatusEffects.FIRE_RESISTANCE)
            }
        } ?: false

        context(automated: Automated)
        fun selector() =
            with(automated) {
                stackSelection {
                    when(this@Reason) {
                        Fire -> ofAnyItems(eatConfig.resistanceFood)
                        Damage -> ofAnyItems(eatConfig.regenerationFood)
                        Hunger -> ofAnyItems(eatConfig.nutritiousFood)
                    }
                    if (eatConfig.ignoreBadFood) noneOfItems(eatConfig.badFood)
					predicate { stack, _ -> shouldKeepEating(stack) }
                    sortedWith(eatConfig.selectionPriority.comparator)
                }
            }
    }

    companion object {
        fun AutomatedSafeContext.reasonEating() =
            buildList {
                Reason.entries.forEach {
                    if (it.reason(this@reasonEating)) add(it)
                }
            }
    }
}

@TaskMarker
fun AutomatedSafeContext.checkEat() =
	if (reasonEating().isNotEmpty()) eat(failOnNoStack = false)
	else null