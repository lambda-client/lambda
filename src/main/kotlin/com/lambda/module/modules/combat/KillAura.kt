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

package com.lambda.module.modules.combat

import com.lambda.config.Tab
import com.lambda.config.automation.setDefaultAutomationConfig
import com.lambda.config.blocks.TargetingSettings
import com.lambda.config.editSetting
import com.lambda.config.hide
import com.lambda.config.hideAllExcept
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.InventoryEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.interaction.container.containers.HotbarContainer
import com.lambda.interaction.container.selection.StackAndSlot
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlot
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.interaction.manager.managers.rotating.rotationRequest
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.withSafeAutomated
import com.lambda.util.NamedEnum
import com.lambda.util.item.ItemStackUtils.attackDamage
import com.lambda.util.item.ItemStackUtils.attackSpeed
import com.lambda.util.math.random
import com.lambda.util.player.RotationUtils.lookAtEntity
import net.minecraft.entity.Entity
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.network.packet.c2s.play.PlayerInteractEntityC2SPacket
import net.minecraft.registry.tag.ItemTags
import net.minecraft.util.Hand
import net.minecraft.world.GameMode

object KillAura : Module(
    name = "KillAura",
    description = "Attacks entities",
    tag = ModuleTag.COMBAT,
    modulePriority = 90
) {
    private const val GENERAL_TAB = "General"
    private const val TARGETING_TAB = "Targeting"

    @Tab(GENERAL_TAB) private val rotationMode by enumSetting("Rotation Mode", RotationMode.Minimal)
    @Tab(GENERAL_TAB) private val swap by boolSetting("Swap", true, "Swap to the item with the highest damage")
    @Tab(GENERAL_TAB) private val weaponPreference by enumSetting("Weapon Preference", WeaponPreference.Any, "Preferred weapon type to use when swapping") { swap }
    @Tab(GENERAL_TAB) private val onlyPreferredWeapon by boolSetting("Only Preferred Weapon", false, "Only swap to and attack with the preferred weapon type") { swap && weaponPreference != WeaponPreference.Any }
    @Tab(GENERAL_TAB) private val disableWhileGliding by boolSetting("Disable While Gliding", false, "Disables when gliding with an elytra")
    @Tab(GENERAL_TAB) private val damageMode by enumSetting("Damage Mode", DamageMode.Dps)
    @Tab(GENERAL_TAB) private val attackMode by enumSetting("Attack Mode", AttackMode.Cooldown)
    @Tab(GENERAL_TAB) private val cooldownShrink by intSetting("Cooldown Offset", 0, 0..5, 1) { attackMode == AttackMode.Cooldown }
    @Tab(GENERAL_TAB) private val hitDelay1 by doubleSetting("Hit Delay 1", 2.0, 0.0..20.0, 1.0) { attackMode == AttackMode.Delay }
    @Tab(GENERAL_TAB) private val hitDelay2 by doubleSetting("Hit Delay 2", 6.0, 0.0..20.0, 1.0) { attackMode == AttackMode.Delay }

    @Tab(TARGETING_TAB) private val targetingSettings by configBlock(TargetingSettings.CombatSettings(this))

    @Suppress("unused")
    private enum class RotationMode {
        Full,
        Minimal,
        None
    }

    private enum class AttackMode {
        Cooldown,
        Delay
    }

    val target: Entity?
        get() = targetingSettings.target<Entity>()

    private var lastAttackTime = 0L
    private var hitDelay = 100.0
    private var cooldownFromSwap = false

    @Suppress("unused")
    enum class DamageMode(
        override val displayName: String,
        val block: SafeContext.(ItemStack) -> Double
    ) : NamedEnum {
        Dps("Damage Per Second", { player.attackDamage(stack = it) * player.attackSpeed(stack = it) }),
        Total("Hit Damage", { player.attackDamage(stack = it) })
    }

    @Suppress("unused")
    enum class WeaponPreference(
        override val displayName: String,
        val matches: (ItemStack) -> Boolean
    ) : NamedEnum {
        Any("Any", { false }),
        Sword("Sword", { it.isIn(ItemTags.SWORDS) }),
        Axe("Axe", { it.isIn(ItemTags.AXES) }),
        Trident("Trident", { it.item == Items.TRIDENT }),
        Mace("Mace", { it.item == Items.MACE }),
        Pickaxe("Pickaxe", { it.isIn(ItemTags.PICKAXES) }),
        Shovel("Shovel", { it.isIn(ItemTags.SHOVELS) }),
        Hoe("Hoe", { it.isIn(ItemTags.HOES) })
    }

    private fun SafeContext.attackReady(ticks: Int) =
        when (attackMode) {
            AttackMode.Cooldown -> cooldownFromSwap || player.getAttackCooldownProgress(0.5f + ticks) + cooldownShrink / 20f >= 1f
            AttackMode.Delay -> System.currentTimeMillis() - lastAttackTime + ticks * 50 >= hitDelay
        }

    init {
        setDefaultAutomationConfig()
            .withEdits {
                hideAllExcept(::buildConfig, ::hotbarConfig, ::rotationConfig)
                buildConfig.apply {
                    hide(
                        ::pathing,
                        ::spleefEntities, ::maxPendingActions, ::actionTimeout,
                        ::maxBuildDependencies, ::blockReach
                    )
                }
                hotbarConfig::tickStageMask.editSetting { defaultValue(mutableSetOf(TickEvent.Pre)) }
            }

        listen<InventoryEvent.HotbarSlot.Update> { cooldownFromSwap = true }

        listen<TickEvent.Pre> {
            if (disableWhileGliding && player.isGliding) return@listen

            target?.let { entity ->
                val rotated = rotationMode == RotationMode.None ||
                        withSafeAutomated {
                            if (rotationMode == RotationMode.Minimal && !attackReady(1)) return@withSafeAutomated false
                            val rotation = lookAtEntity(entity)?.rotation ?: return@listen
                            rotationRequest { rotation(rotation) }.submit().done &&
                                (entity.boundingBox.contains(player.eyePos) ||
                                    RotationManager.serverRotation.castBox(entity.boundingBox, buildConfig.entityReach) != null)
                        }

                if (swap) {
                    val selection =
                        stackSelection {
                            if (onlyPreferredWeapon && weaponPreference != WeaponPreference.Any) {
                                predicate { stack, _ -> weaponPreference.matches(stack) }
                            }
                            sortedWith {
                                compareByDescending<StackAndSlot<*>> {
                                    weaponPreference.matches(it.stack)
                                }.thenByDescending {
                                    damageMode.block(this@listen, it.stack)
                                }
                            }
                        }

                    val slot =
                        findSlot(
                            selection,
                            HotbarContainer.select()
                        ) ?: return@listen
                    if (!hotbarRequest(slot.index).submit().done) return@listen
                }

                if (!rotated || !attackReady(0)) return@listen

                cooldownFromSwap = false

                // Attack
                connection.sendPacket(PlayerInteractEntityC2SPacket.attack(target, player.isSneaking))
                if (interaction.gameMode != GameMode.SPECTATOR) {
                    player.attack(target)
                    player.resetTicksSince()
                }
                if (interactConfig.swing) player.swingHand(Hand.MAIN_HAND)

                lastAttackTime = System.currentTimeMillis()
                hitDelay = (hitDelay1..hitDelay2).random() * 50
            }
        }
    }
}
