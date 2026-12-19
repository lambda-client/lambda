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

package com.lambda.module

import com.lambda.command.LambdaCommand
import com.lambda.config.ClientConfig
import com.lambda.config.Config
import com.lambda.config.ConfigCategory
import com.lambda.config.automation.IMutableAutomationConfig
import com.lambda.config.automation.MutableAutomationConfig
import com.lambda.config.categories.ModuleCategory
import com.lambda.config.entries.onValueChange
import com.lambda.config.entries.onValueChangeUnsafe
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.context.SafeContext
import com.lambda.event.EventFlow.post
import com.lambda.event.EventFlow.updateOwnerPrioritySorting
import com.lambda.event.Muteable
import com.lambda.event.OwnerPriority
import com.lambda.event.events.ClientEvent
import com.lambda.event.events.ConnectionEvent
import com.lambda.event.events.ModuleEvent
import com.lambda.event.listener.Listener
import com.lambda.event.listener.SafeListener
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener
import com.lambda.sound.LambdaSound
import com.lambda.sound.SoundHandler.play
import com.lambda.util.KeyCode
import com.lambda.util.Nameable

/**
 * A [Module] is a feature or tool for the utility mod.
 * It represents a [Config] component of the mod,
 * with its own set of behaviors and properties.
 *
 * Each [Module] has a [name], which is displayed in-game.
 * The [description] of the module is shown when hovering over
 * the [ModuleButton] in the GUI and in [LambdaCommand]s.
 * The [Module] can be associated with a [Set] of [ModuleTag]s to allow for
 * easier filtering and searching in the GUI.
 *
 * A [Module] can be activated by a [keybind], represented by a [KeyCode].
 * The default [keybind] is the key on which
 * the module will be activated by default.
 * If a module does not need to be activated by a key (like [ClickGui]),
 * the default [keybind] should not be set (using [KeyCode.Unbound]).
 *
 * [Module]s are [Config]s with [settingLayers] (see [EntryCore] for all setting types).
 * Example:
 * ```
 * private val foo by setting("Foo", true)
 * private val bar by setting("Bar", 0.0, 0.1..5.0, 0.1)
 * ```
 *
 * These settings are persisted in the `lambda/config/modules.json` config file.
 * See [ModuleCategory.primary] and [ConfigCategory] for more details.
 *
 * In the `init` block, you can add hooks like [onEnable], [onDisable], [onToggle] and add listeners.
 *
 * Example:
 * ```
 * init {
 *     onEnable { // runs on module activation
 *         LOG.info("I was enabled!")
 *     }
 *
 *     onToggle { to ->
 *          LOG.info("Module enabled: ${to}")
 *     }
 *
 *     onDisable {
 *          LOG.info("I was disable!")
 *     }
 *
 *     listener<TickEvent.Pre> { event ->
 *         LOG.info("I've ticked!")
 *     }
 * }
 * ```
 *
 * [Listener]s are only triggered if:
 * - [Module] is [isEnabled], otherwise it [isMuted] (see [Muteable])
 * - [Module] was configured to [alwaysListening]
 * - [Listener] was configured to [Listener.alwaysListen]
 *
 * Example:
 * ```
 * val bind1 = setting("Keybind", KeyCode.A)
 * val bind2 = setting("Keybind", Bind(KeyCode.A.code, 0, -1))
 *
 * listen<KeyboardEvent.Press>(alwaysListen = true) { event ->
 *     if (!event.satisfies(bind1) || !event.satisfies(bind2)) return@listen
 *
 *     if (event.isPressed) toggle()
 *     else if (event.isReleased) disable()
 * }
 * ```
 *
 * When modules are toggled, enabled or disabled, the corresponding [ModuleEvent] is posted to the event bus before the module state is changed.
 *
 * See [SafeListener] and [UnsafeListener] for more details.
 */
@Suppress("unused")
abstract class Module(
    name: String,
    val description: String = "",
    val tag: ModuleTag,
    private val alwaysListening: Boolean = false,
    enabledByDefault: Boolean = false,
    modulePriority: Int = 0,
    defaultKeybind: Bind = Bind.EMPTY,
	autoDisable: Boolean = false,
	val alwaysEnabled: Boolean = false,
) : Nameable, Muteable, OwnerPriority, Config(name, ModuleCategory),
    IMutableAutomationConfig by MutableAutomationConfig()
{
    private val isEnabledSetting = boolSetting("Enabled", enabledByDefault) { false }
    val prioritySetting = intSetting("Module Priority", modulePriority, -100..100, 1, "Priority over other modules") { false }
		.onValueChangeUnsafe { _, to -> ownerPriority = to }
    override var ownerPriority = modulePriority
        set(value) {
            val oldVal = field
            field = value
            if (value != oldVal) updateOwnerPrioritySorting()
        }
    val keybindSetting = bindSetting("Keybind", defaultKeybind, alwaysListening = true) { false }
        .onPress { toggle() }
        .onRelease { if (disableOnRelease) disable() }
    val disableOnReleaseSetting = boolSetting("Disable On Release", false) { false }
    val showInClickGui = boolSetting("Show In Click GUI", true, "Shows the module in the ClickGui layout") { false }
	val favoriteSetting = boolSetting("Favorite", false, "Marks the module with a star and lists it first in search results") { false }

	var isEnabled: Boolean
		get() = alwaysEnabled || isEnabledSetting.value
		private set(value) {
			isEnabledSetting.value = value
		}
    val isDisabled get() = !isEnabled

    val keybind by keybindSetting
    val disableOnRelease by disableOnReleaseSetting
	var isFavorite by favoriteSetting

    override val isMuted: Boolean
        get() = !isEnabled && !alwaysListening

    init {
		onEnableUnsafe { if (ClientConfig.clientSounds) LambdaSound.ModuleOn.play() }
		onDisableUnsafe { if (ClientConfig.clientSounds) LambdaSound.ModuleOff.play() }

        listen<ClientEvent.Shutdown> { if (autoDisable) disable() }
        listen<ClientEvent.Startup> { if (autoDisable) disable() }
        listen<ConnectionEvent.Disconnect> { if (autoDisable) disable() }
    }

    @DslMarker
    private annotation class ModuleDsl

    @ModuleDsl
    fun enable() {
		if (alwaysEnabled || isEnabled) return
        ModuleEvent.Enabled(this@Module).post()
        isEnabled = true
    }

    @ModuleDsl
    fun disable() {
		if (alwaysEnabled || isDisabled) return
        ModuleEvent.Disabled(this@Module).post()
        isEnabled = false
    }

    @ModuleDsl
    fun toggle() {
		if (alwaysEnabled) return
        ModuleEvent.Toggle(this@Module, !isEnabled).post()
        if (isEnabled) disable() else enable()
    }

    @ModuleDsl
    fun onEnable(block: SafeContext.() -> Unit) {
        isEnabledSetting.onValueChange { from, to ->
            if (!from && to) block()
        }
    }

    @ModuleDsl
    fun onDisable(block: SafeContext.() -> Unit) {
        isEnabledSetting.onValueChange { from, to ->
            if (from && !to) block()
        }
    }

    @ModuleDsl
    fun onToggle(block: SafeContext.(to: Boolean) -> Unit) {
        isEnabledSetting.onValueChange { from, to ->
            if (from != to) block(to)
        }
    }

    @ModuleDsl
    fun onEnableUnsafe(block: () -> Unit) {
        isEnabledSetting.onValueChangeUnsafe { from, to ->
            if (!from && to) block()
        }
    }

    @ModuleDsl
    fun onDisableUnsafe(block: () -> Unit) {
        isEnabledSetting.onValueChangeUnsafe { from, to ->
            if (from && !to) block()
        }
    }

    @ModuleDsl
    fun onToggleUnsafe(block: (to: Boolean) -> Unit) {
        isEnabledSetting.onValueChangeUnsafe { from, to ->
            if (from != to) block(to)
        }
    }
}
