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

package com.lambda.module.modules.world

import baritone.api.pathing.goals.GoalBlock
import com.lambda.Lambda.mc
import com.lambda.config.Tab
import com.lambda.config.automation.setDefaultAutomationConfig
import com.lambda.config.editTypedSettings
import com.lambda.config.entries.onValueChange
import com.lambda.config.hide
import com.lambda.config.hideBlock
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.settings.stringSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.ButtonEvent
import com.lambda.event.events.ChatEvent
import com.lambda.event.events.GuiEvent
import com.lambda.event.events.PacketEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.renderer.TickedRenderer.Companion.tickedRenderer
import com.lambda.interaction.construction.verify.TargetState
import com.lambda.interaction.container.containers.HotbarContainer
import com.lambda.interaction.container.containers.InventoryContainer
import com.lambda.interaction.container.containers.OffhandContainer
import com.lambda.interaction.container.containers.external.EnderChestContainer
import com.lambda.interaction.container.selection.ContainerSelection
import com.lambda.interaction.container.selection.StackSelection
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.handler.handlers.BaritoneHandler
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlot
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlots
import com.lambda.interaction.handler.handlers.ContainerHandler.findStacks
import com.lambda.interaction.handler.handlers.ContainerHandler.stacksAvailable
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.interaction.manager.managers.inventory.inventoryRequest
import com.lambda.interaction.manager.managers.rotating.Rotation
import com.lambda.interaction.manager.managers.rotating.Rotation.Companion.dist
import com.lambda.interaction.manager.managers.rotating.RotationManager
import com.lambda.interaction.manager.managers.rotating.rotationRequest
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.task.Task
import com.lambda.task.start
import com.lambda.task.tasks.build
import com.lambda.task.tasks.openContainer
import com.lambda.task.tasks.wrappers.thenAction
import com.lambda.threading.withSafeAutomated
import com.lambda.util.BlockUtils.blockEntity
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.CommunicationUtils.logError
import com.lambda.util.CommunicationUtils.warn
import com.lambda.util.NamedEnum
import com.lambda.util.TickTimer
import com.lambda.util.extension.containerSlots
import com.lambda.util.extension.containerStacks
import com.lambda.util.extension.rotation
import com.lambda.util.math.distSq
import com.lambda.util.math.setAlpha
import com.lambda.util.text.bold
import com.lambda.util.text.buildText
import com.lambda.util.text.color
import com.lambda.util.text.literal
import com.lambda.util.world.raycast.RayCastUtils.blockResult
import net.minecraft.block.Blocks
import net.minecraft.block.ButtonBlock
import net.minecraft.block.entity.LootableContainerBlockEntity
import net.minecraft.client.gui.screen.DeathScreen
import net.minecraft.item.ItemStack
import net.minecraft.item.Items
import net.minecraft.network.packet.c2s.play.ClientStatusC2SPacket
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket
import net.minecraft.network.packet.s2c.play.PlayerRespawnS2CPacket
import net.minecraft.screen.ScreenHandler
import net.minecraft.screen.slot.Slot
import net.minecraft.state.property.Properties
import net.minecraft.util.Hand
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import org.lwjgl.glfw.GLFW
import java.awt.Color
import kotlin.math.min

//ToDo: Transform to use the updated container api alongside properly implementing StashContainer and using tasks for chaining instead of a state machine.
@Suppress("unused")
object StashMover : Module(
	name = "StashMover",
	description = "Moves items from one stash location to another",
	tag = ModuleTag.WORLD,
	modulePriority = 100
) {
	private const val GENERAL_TAB = "General"
	private const val COMMAND_BINDS_TAB = "Command Binds"

	private enum class Role(val createTask: () -> Task<*>) {
		MoverBot({ MoverBot() }),
		PearlBot({ PearlBot() })
	}

	private enum class DropOffMode(override val displayName: String) : NamedEnum {
		Chests("Chests"),
		Drop("Drop")
	}

	@Tab(GENERAL_TAB) private val role: Role by enumSetting("Role", Role.MoverBot)
		.onValueChange { _, _ -> clearModule() }
	@Tab(GENERAL_TAB) private val pearlBotName by stringSetting("PearlBot Name", "Steve") { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private val moverBotName by stringSetting("MoverBot Name", "Steve") { role == Role.PearlBot }
	@Tab(GENERAL_TAB) private val dropOffMode by enumSetting("Drop-Off Mode", DropOffMode.Chests) { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private var chestPullSelMode: Boolean by boolSetting("Chest Pull Sel Mode", false, "Enables the mode to select the stash containers you want to move items from") { role == Role.MoverBot }
		.onValueChange { _, to -> if (to) { chestPutSelMode = false; StashMover.info("Enabled chest pull selection mode!") } }
	@Tab(GENERAL_TAB) private var chestPutSelMode: Boolean by boolSetting("Chest Put Sel Mode", false, "Enables the mod to select the stash containers you want to move items into") { role == Role.MoverBot }
		.onValueChange { _, to -> if (to) { chestPullSelMode = false; StashMover.info("Enabled chest put selection mode!") } }
	@Tab(GENERAL_TAB) private val pearlMsgTimeout by intSetting("Pearl Msg Timeout", 100, 0..1500, 1, "Ticks before messaging the pearl bot again", "ticks") { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private val pearlButtonTimeout by intSetting("Pearl Button Timeout", 100, 0..1500, 1, "Ticks before pressing the pearl dispenser button again", "ticks") { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private val killRespawnTimeout by intSetting("Kill/Respawn Timeout", 100, 0..1500, 1, "Ticks before sending the kill command or attempting to respawn again", "ticks") { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private val actionDelay by intSetting("Action Delay", 3, 0..20, 1, "The delay after performing one action, before the next") { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private val useEnderChest by boolSetting("Use Ender Chest", false, "Uses the ender chest to move more items at once. (Ender chests are included in the pull/put selections)") { role == Role.MoverBot }
		.onValueChange { _, to ->
			if (!to) {
				putEnderChests.clear()
				pullEnderChests.clear()
			}
		}
	@Tab(GENERAL_TAB) private val breakEmptyPullContainers by boolSetting("Break Empty Pull Containers", false, "Breaks empty pull containers after taking their items") { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private val disconnectOnFinish by boolSetting("Disconnect On Finish", false, "Disconnects the mover bot when it's finished") { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private val disconnectOnFail by boolSetting("Disconnect On Fail", false, "Disconnects the mover bot if it fails") { role == Role.MoverBot }
	@Tab(GENERAL_TAB) private val startStop by bindSetting("Start/Stop", Bind.EMPTY, "Starts and stops the selected role")
		.onPress { event -> event.cancel(); startStop() }
	@Tab(GENERAL_TAB) private val pauseUnpause by bindSetting("Pause/Unpause", Bind.EMPTY, "Pauses and unpauses the selected role")
		.onPress { event -> event.cancel(); pauseUnpause() }
	@Tab(COMMAND_BINDS_TAB) private val indexSelectedContainers by bindSetting("Index Selected Containers", Bind.EMPTY, "Indexes the selected containers to pull/push items from/to") { role == Role.MoverBot }
		.onPress { event -> event.cancel(); indexSelectedContainers() }
	@Tab(COMMAND_BINDS_TAB) private val removeSelectedContainers by bindSetting("Remove Selected Containers", Bind.EMPTY, "Removes the selected containers from being pull/pushed from/to") { role == Role.MoverBot }
		.onPress { event -> event.cancel(); removeSelectedContainers() }
	@Tab(COMMAND_BINDS_TAB) private val setItemThrowPosAndRotation by bindSetting("Set Item Throw", Bind.EMPTY, "Sets the item throw position and rotation. (This is usually set to throw into hoppers to pickup the items)") { role == Role.MoverBot }
		.onPress { event -> event.cancel(); setItemThrow() }
	@Tab(COMMAND_BINDS_TAB) private val setPearlButtonPos by bindSetting("Set Pearl Button Pos", Bind.EMPTY, "Sets the button used to dispense a pearl for the player") { role == Role.MoverBot }
		.onPress { event -> event.cancel(); setPearlButtonPos() }
	@Tab(COMMAND_BINDS_TAB) private val setPearlThrowPosAndRotation by bindSetting("Set Pearl Throw", Bind.EMPTY, "Sets the pearl throw position and rotation. (This is best if you throw somewhat sideways into a line of bubble columns)") { role == Role.MoverBot }
		.onPress { event -> event.cancel(); setPearlThrow() }
	@Tab(COMMAND_BINDS_TAB) private val setPearlBotButton by bindSetting("Set PearlBot Button", Bind.EMPTY, "Sets the button position for the pearl bot to press to load the mover bot") { role == Role.PearlBot }
		.onPress { event -> event.cancel(); setPearlBotButton() }

	private var sel1: BlockPos? = null
	private var sel2: BlockPos? = null

	private val pullContainers = hashSetOf<BlockPos>()
	private val putEnderChests = hashSetOf<BlockPos>()
	private val pulledContainers = hashSetOf<BlockPos>()
	private val putContainers = hashSetOf<BlockPos>()
	private val pullEnderChests = hashSetOf<BlockPos>()
	private val filledContainers = hashSetOf<BlockPos>()

	private var itemThrowPos: BlockPos? = null
	private var itemThrowRotation: Rotation? = null

	private var pearlDispensePos: BlockPos? = null
	private var pearlThrowPos: BlockPos? = null
	private var pearlRotation: Rotation? = null

	private var pearlBotButton: BlockPos? = null

	private var task: Task<*>? = null

	init {
		setDefaultAutomationConfig()
			.withEdits {
				buildConfig.apply {
					editTypedSettings(::pathing, ::checkSideVisibility) { defaultValue(true) }
					hide(::pathing, ::spleefEntities, ::entityReach)
					hideBlock(::eatConfig)
				}
				breakConfig.apply {
					editTypedSettings(::suitableToolsOnly, ::efficientOnly) { defaultValue(false) }
				}
			}

		listen<ButtonEvent.Mouse.Click> { event ->
			if (!chestPullSelMode && !chestPutSelMode) return@listen
			if (event.action != GLFW.GLFW_PRESS || mc.currentScreen != null) return@listen

			if (event.button == 0) {
				event.cancel()
				sel1 = mc.crosshairTarget?.blockResult?.blockPos ?: return@listen
			}
			else if (event.button == 1) {
				event.cancel()
				sel2 = mc.crosshairTarget?.blockResult?.blockPos ?: return@listen
			}
		}

		onDisable { clearModule() }

		tickedRenderer("StashMover Immediate Renderer") {
			if (!chestPullSelMode && !chestPutSelMode) return@tickedRenderer
			sel1?.let { sel1 ->
				box(Box(sel1)) {
					colors(Color.PINK.setAlpha(0.1), Color.PINK)
				}
			}
			sel2?.let { sel2 ->
				box(Box(sel2)) {
					colors(Color.MAGENTA.setAlpha(0.1), Color.MAGENTA)
				}
			}
			sel1?.let { sel1 ->
				sel2?.let { sel2 ->
					val box = Box(sel1).union(Box(sel2))
					box(box) {
						val color = if (chestPutSelMode) Color.GREEN else Color.BLUE
						colors(color.setAlpha(0.1), color)
					}
				}
			}
		}
	}

	private fun clearModule() {
		task?.cancel()
		task = null
		sel1 = null
		sel2 = null
		pullContainers.clear()
		putEnderChests.clear()
		pulledContainers.clear()
		putContainers.clear()
		pullEnderChests.clear()
		filledContainers.clear()
		pearlDispensePos = null
		pearlThrowPos = null
		pearlRotation = null
		pearlBotButton = null
		itemThrowPos = null
		itemThrowRotation = null
	}

	context(safeContext: SafeContext)
	fun indexSelectedContainers() {
		var addCount = 0
		consumeSelection { pos ->
			pulledContainers.remove(pos)
			filledContainers.remove(pos)
			if (useEnderChest && safeContext.blockState(pos).block === Blocks.ENDER_CHEST) {
				addCount++
				if (chestPullSelMode) {
					pullEnderChests.remove(pos)
					putEnderChests.add(pos)
				} else if (chestPutSelMode) {
					putEnderChests.remove(pos)
					pullEnderChests.add(pos)
				}
				return@consumeSelection
			}
			if (safeContext.blockEntity(pos) !is LootableContainerBlockEntity) return@consumeSelection
			addCount++
			if (chestPullSelMode) {
				putContainers.remove(pos)
				pullContainers.add(pos)
			} else if (chestPutSelMode) {
				pullContainers.remove(pos)
				putContainers.add(pos)
			}
		}
		StashMover.info("Indexed $addCount ${if (chestPullSelMode) "pull" else "put"} containers!")
	}

	context(safeContext: SafeContext)
	fun removeSelectedContainers() {
		var removeCount = 0
		consumeSelection { pos ->
			if (safeContext.blockEntity(pos) !is LootableContainerBlockEntity) return@consumeSelection
			if (pullContainers.remove(pos) ||
				pulledContainers.remove(pos) ||
				putContainers.remove(pos) ||
				filledContainers.remove(pos)) removeCount++
		}
		StashMover.info("Removed $removeCount containers!")
	}

	context(safeContext: SafeContext)
	fun setItemThrow() {
		itemThrowPos = safeContext.player.blockPos
		itemThrowRotation = safeContext.player.rotation
	}

	context(safeContext: SafeContext)
	fun setPearlButtonPos() {
		val pos = mc.crosshairTarget?.blockResult?.blockPos ?: return
		if (safeContext.blockState(pos).block !is ButtonBlock) {
			StashMover.warn("Given position does not contain a button!")
			return
		}
		pearlDispensePos = pos
		StashMover.info("Set pearl button position!")
	}

	context(safeContext: SafeContext)
	fun setPearlThrow() {
		pearlThrowPos = safeContext.player.blockPos
		pearlRotation = safeContext.player.rotation
		StashMover.info("Set pearl throw position and rotation!")
	}

	context(safeContext: SafeContext)
	fun setPearlBotButton() {
		val pos = mc.crosshairTarget?.blockResult?.blockPos ?: return
		if (safeContext.blockState(pos).block !is ButtonBlock) {
			StashMover.warn("Given position does not contain a button!")
			return
		}
		pearlBotButton = pos
		StashMover.info("Set pearl bot button position!")
	}

	fun startStop() {
		if (isDisabled) return
		chestPullSelMode = false
		chestPutSelMode = false
		task?.let { runningTask ->
			runningTask.cancel()
			task = null
			return
		}
		StashMover.info("Starting ${if (role == Role.MoverBot) "MoverBot" else "PearlBot"}!")
		task = role
			.createTask()
			.onFailure { _ ->
				if (disconnectOnFail) connection.connection.disconnect(
					buildText {
						bold {
							literal("StashMover")
							color(Color.RED) { literal(" Failed") }
						}
					}
				)
				task = null
			}
			.thenAction { message ->
				StashMover.info("Finished! $message")
				if (disconnectOnFinish) connection.connection.disconnect(
					buildText {
						bold {
							literal("StashMover")
							color(Color.GREEN) { literal(" Finished!") }
						}
					}
				)
				task = null
			}
			.start()
	}

	fun pauseUnpause() {
		if (isDisabled) return
		val task = task ?: return
		if (task.isRunning) {
			task.pause()
			BaritoneHandler.cancel()
		} else task.activate()
	}

	private fun consumeSelection(callback: (pos: BlockPos) -> Unit) {
		sel1?.let { sel1 ->
			sel2?.let { sel2 ->
				val minX = minOf(sel1.x, sel2.x)
				val maxX = maxOf(sel1.x, sel2.x)
				val minY = minOf(sel1.y, sel2.y)
				val maxY = maxOf(sel1.y, sel2.y)
				val minZ = minOf(sel1.z, sel2.z)
				val maxZ = maxOf(sel1.z, sel2.z)
				(minX..maxX).forEach { x ->
					(minZ..maxZ).forEach { z ->
						(minY..maxY).forEach { y ->
							callback.invoke(BlockPos(x, y, z))
						}
					}
				}
			}
		}
		sel1 = null
		sel2 = null
	}

	private class MoverBot : Task<String>() {
		override val name
			get() = "Moving a stash, pearled by $pearlBotName, current state: $moverState"
		private var moverState = MoverState.TakingItems
			set(newValue) {
				actionDelayTimer.reset()
				delayingNextAction = true
				field = newValue
			}

		private var actionDelayTimer = TickTimer()
		private var delayingNextAction = false

		private var pearlThrown = false

		private var pullContainer: BlockPos? = null
		private var tickTimer = TickTimer()

		private var putContainer: BlockPos? = null

		private var finished = false
		private var finishedMessage = ""

		init {
			listen<TickEvent.Pre> {
				if (delayingNextAction) {
					actionDelayTimer.tick()
					if (!actionDelayTimer.hasSurpassed(actionDelay)) return@listen
					delayingNextAction = false
				}

				val screenHandler = player.currentScreenHandler

				when (moverState) {
					MoverState.OpeningPullContainer ->
						openClosestContainer(
							pullContainers,
							{
								finished = true
								finishedMessage = "Pull containers exhausted!"
								breakPulledOrPearl()
							}
						) { pos ->
							pullContainer = pos
							moverState = MoverState.TakingItems
						}
					MoverState.TakingItems -> handleTakingItems(screenHandler)
					MoverState.OpeningPutEnderChest ->
						openClosestContainer(
							putEnderChests,
							{ failWithLog("No pull ender chests indexed!", ::failure) }
						) { moverState = MoverState.PuttingInEnderChest }
					MoverState.PuttingInEnderChest -> handlePuttingInEnderChest(screenHandler)
					MoverState.BreakingEmptyPullContainers -> handleBreakingEmptyPullContainers()
					MoverState.MessagingForPearl -> handleMessagingForPearl()
					MoverState.AwaitingTeleport ->
						checkTimerProgress(
							MoverState.MessagingForPearl,
							pearlMsgTimeout
						)
					MoverState.DispensingPearl -> handleDispensingPearl()
					MoverState.AwaitingPearl ->
						checkTimerProgress(MoverState.DispensingPearl, pearlButtonTimeout) {
							val hasPearl =
								stacksAvailable(
									Items.ENDER_PEARL.select(),
									ContainerSelection.HOTBAR_AND_INVENTORY
								)
							if (hasPearl) {
								pearlThrown = false
								moverState = MoverState.ThrowingPearl
								true
							} else false
						}
					MoverState.ThrowingPearl -> handleThrowingPearl()
					MoverState.DroppingItems -> handleDroppingItems()
					MoverState.OpeningPutContainer ->
						openClosestContainer(
							putContainers,
							{ success("Put containers are full!") }
						) { pos ->
							putContainer = pos
							moverState = MoverState.PuttingItems
						}
					MoverState.PuttingItems -> handlePuttingItems(screenHandler)
					MoverState.OpeningPullEnderChest ->
						openClosestContainer(
							pullEnderChests,
							{ failWithLog("No put ender chests indexed!", ::failure) }
						) { moverState = MoverState.PullingFromEnderChest }
					MoverState.PullingFromEnderChest -> handlePullingFromEnderChest(screenHandler)
					MoverState.Killing -> handleKilling()
					else -> {}
				}
			}

			listenUnsafe<TickEvent.Pre> {
				when (moverState) {
					MoverState.AwaitingDeath -> checkTimerProgress(MoverState.Killing, killRespawnTimeout)
					MoverState.Respawning -> handleRespawning()
					MoverState.AwaitingRespawn -> checkTimerProgress(MoverState.Respawning, killRespawnTimeout)
					else -> {}
				}
			}

			listenUnsafe<PacketEvent.Receive.Pre>(alwaysListen = true) { event ->
				if (moverState != MoverState.AwaitingRespawn) return@listenUnsafe
				if (event.packet !is PlayerRespawnS2CPacket) return@listenUnsafe
				moverState = MoverState.OpeningPullContainer
			}

			listen<PacketEvent.Receive.Pre>(alwaysListen = true) { event ->
				if (moverState != MoverState.AwaitingTeleport) return@listen
				val packet = event.packet
				if (packet !is PlayerPositionLookS2CPacket) return@listen
				val allMoved =
					!stacksAvailable(
						StackSelection.ALL_EMPTY,
						ContainerSelection.HOTBAR_AND_INVENTORY
					)
				if (finished && allMoved) {
					success(finishedMessage)
					return@listen
				}
				moverState = MoverState.DispensingPearl
			}

			listen<GuiEvent.ScreenOpen>(alwaysListen = true) { event ->
				if (moverState != MoverState.AwaitingDeath) return@listen
				if (event.screen !is DeathScreen) return@listen
				moverState = MoverState.Respawning
			}
		}

		private fun SafeContext.handleTakingItems(screenHandler: ScreenHandler) {
			if (screenHandler === player.playerScreenHandler) {
				moverState = MoverState.OpeningPullContainer
				return
			}
			val move =
				moveFromContainerToContainer(
					screenHandler.containerSlots,
					findStacks(containerSelection = ContainerSelection.HOTBAR_AND_INVENTORY)
						.orEmpty()
						.toList()
				)
			if (!move) return
			pullContainer?.let { container ->
				if (screenHandler.containerStacks.all { it.isEmpty }) {
					pullContainers.remove(container)
					pulledContainers.add(container)
					if (stacksAvailable(StackSelection.ALL_EMPTY, ContainerSelection.HOTBAR_AND_INVENTORY)) {
						moverState = MoverState.OpeningPullContainer
						return
					}
				}
			}
			if (useEnderChest && (EnderChestContainer.stacks.isEmpty() || EnderChestContainer.stacks.any { it.isEmpty })) {
				moverState = MoverState.OpeningPutEnderChest
				return
			}
			breakPulledOrPearl()
		}

		private fun SafeContext.handlePuttingInEnderChest(screenHandler: ScreenHandler) {
			if (screenHandler === player.playerScreenHandler) {
				moverState = MoverState.OpeningPutEnderChest
				return
			}
			val move =
				moveFromContainerToContainer(
					findSlots(containerSelection = ContainerSelection.HOTBAR_AND_INVENTORY, sorted = false)
						.orEmpty()
						.toList(),
					screenHandler.containerStacks
				)
			if (move) {
				moverState = MoverState.OpeningPullContainer
			}
		}

		private fun handleBreakingEmptyPullContainers() {
			pulledContainers
				.associateWith { TargetState.Empty }
				.build()
				.onFailure { _ ->
					failWithLog("Failed to break empty pull containers!", ::failure)
				}
				.thenAction {
					pulledContainers.clear()
					moverState = MoverState.MessagingForPearl
				}
				.start()
		}

		private fun SafeContext.handleMessagingForPearl() {
			tickTimer.reset()
			connection.sendChatCommand("msg $pearlBotName ${Math.random() * Double.MAX_VALUE}")
			moverState = MoverState.AwaitingTeleport
		}

		private fun SafeContext.handleDroppingItems() {
			val throwPos = itemThrowPos ?: run { failWithLog("No item throw pos set!", ::failure); return }
			if (player.blockPos != throwPos) {
				BaritoneHandler.setGoalAndPath(GoalBlock(throwPos))
				return
			}
			if (BaritoneHandler.isActive) return
			val rotation = itemThrowRotation ?: run { failWithLog("No item throw rotation set!", ::failure); return }
			val rotationRequest = rotationRequest {
				rotation(rotation)
			}.submit()
			if (!rotationRequest.done || rotation dist RotationManager.serverRotation > 0.001) return
			val throwSlots =
				findSlots(
					StackSelection.ALL_NOT_EMPTY,
					ContainerSelection.HOTBAR_AND_INVENTORY
				).orEmpty()
					.toList()
			if (throwSlots.isNotEmpty()) {
				val inventoryRequest = inventoryRequest(settleForLess = true) {
					throwSlots.forEach { slot ->
						throwStack(slot.id)
					}
				}.submit()
				if (!inventoryRequest.done) return
			}
			pullFromEnderChestOrContinue()
		}

		private fun SafeContext.handlePuttingItems(screenHandler: ScreenHandler) {
			if (screenHandler === player.playerScreenHandler) {
				moverState = MoverState.OpeningPutContainer
				return
			}
			val move =
				moveFromContainerToContainer(
					findSlots(containerSelection = ContainerSelection.HOTBAR_AND_INVENTORY, sorted = false)
						.orEmpty()
						.toList(),
					screenHandler.containerStacks
				)
			if (!move) return
			putContainer?.let { container ->
				if (screenHandler.containerStacks.all { !it.isEmpty }) {
					putContainers.remove(container)
					filledContainers.add(container)
					if (stacksAvailable(StackSelection.ALL_NOT_EMPTY, ContainerSelection.HOTBAR_AND_INVENTORY)) {
						moverState = MoverState.OpeningPutContainer
						return
					}
				}
			}
			pullFromEnderChestOrContinue()
		}

		private fun SafeContext.handlePullingFromEnderChest(screenHandler: ScreenHandler) {
			if (screenHandler === player.playerScreenHandler) {
				moverState = MoverState.OpeningPullEnderChest
				return
			}
			val move =
				moveFromContainerToContainer(
					screenHandler.containerSlots,
					findStacks(containerSelection = ContainerSelection.HOTBAR_AND_INVENTORY)
						.orEmpty()
						.toList()
				)
			if (move) putOrThrowItems()
		}

		private fun SafeContext.handleDispensingPearl() {
			val dispensePos = pearlDispensePos ?: run { failWithLog("No pearl button set!", ::failure); return }
			if (player.blockPos != dispensePos) {
				BaritoneHandler.setGoalAndPath(GoalBlock(dispensePos))
				return
			}
			if (BaritoneHandler.isActive) return
			if (HotbarContainer.stacks.none { it.isEmpty }) {
				val firstSlot = findSlot(containerSelection = HotbarContainer.select(), sorted = false)
					?: run {
						failWithLog("No first slot? This shouldn't occur.", ::failure)
						return
					}
				if (InventoryContainer.stacks.any { it.isEmpty }) {
					inventoryRequest { quickMove(firstSlot.id) }.submit()
					return
				} else if (player.offHandStack.isEmpty) {
					inventoryRequest { swapWithHotbar(firstSlot.id, 40) }.submit()
					return
				}
				failWithLog("No free slots for an ender pearl!", ::failure)
				return
			}
			getButtonPressTask(dispensePos, ::failure)
				?.thenAction {
					tickTimer.reset()
					moverState = MoverState.AwaitingPearl
				}
				?.start()
		}

		private fun SafeContext.handleThrowingPearl() {
			val throwPos = pearlThrowPos ?: run { failWithLog("No pearl throw pos set!", ::failure); return }
			if (player.blockPos != throwPos) {
				BaritoneHandler.setGoalAndPath(GoalBlock(throwPos))
				return
			}
			if (BaritoneHandler.isActive) return
			if (player.velocity.y < -0.08 || player.velocity.x !in -0.001..0.001 || player.velocity.z !in -0.001..0.001) return

			if (pearlThrown) {
				if (!player.offHandStack.isEmpty) {
					if (!stacksAvailable(StackSelection.ALL_EMPTY, ContainerSelection.HOTBAR_AND_INVENTORY)) {
						failWithLog("No free slots to return the offhand stack to!", ::failure)
						return
					}
					val offhandSlot = OffhandContainer.slots.firstOrNull() ?: run { failWithLog("No offhand slot? This shouldn't occur.", ::failure); return }
					inventoryRequest { quickMove(offhandSlot.id) }.submit()
				}
				putOrThrowItems()
				return
			}

			val rotation = pearlRotation ?: run { failWithLog("No pearl rotation set!", ::failure); return }
			val rotationRequest = rotationRequest {
				rotation(rotation)
			}.submit()
			if (!rotationRequest.done) return
			if (player.mainHandStack.item != Items.ENDER_PEARL) {
				val hotbarSlot = findSlot(Items.ENDER_PEARL.select(), HotbarContainer.select())
				if (hotbarSlot != null) {
					val hotbarRequest = hotbarRequest(hotbarSlot.index).submit()
					if (!hotbarRequest.done) return
				} else {
					val inventorySlot = findSlot(Items.ENDER_PEARL.select(), InventoryContainer.select())
					if (inventorySlot == null) {
						failWithLog("No pearl in inventory!", ::failure)
						return
					}
					inventoryRequest { swapWithHotbar(inventorySlot.id, 0) }.submit()
					return
				}
			}
			RotationManager.withoutVanillaOverrides {
				interaction.interactItem(player, Hand.MAIN_HAND)
				pearlThrown = true
			}
		}

		private fun SafeContext.handleKilling() {
			tickTimer.reset()
			connection.sendChatCommand("kill")
			moverState = MoverState.AwaitingDeath
		}

		private fun handleRespawning() {
			tickTimer.reset()
			mc.networkHandler?.sendPacket(ClientStatusC2SPacket(ClientStatusC2SPacket.Mode.PERFORM_RESPAWN))
			moverState = MoverState.AwaitingRespawn
		}

		private fun breakPulledOrPearl() {
			moverState =
				if (breakEmptyPullContainers && pulledContainers.isNotEmpty()) MoverState.BreakingEmptyPullContainers
				else MoverState.MessagingForPearl
		}

		private fun pullFromEnderChestOrContinue() {
			if (useEnderChest && (EnderChestContainer.stacks.isEmpty() || EnderChestContainer.stacks.any { !it.isEmpty })) {
				moverState = MoverState.OpeningPullEnderChest
				return
			}
			if (finished) {
				success(finishedMessage)
				return
			}
			moverState = MoverState.Killing
		}

		private fun putOrThrowItems() {
			moverState =
				when (dropOffMode) {
					DropOffMode.Chests -> MoverState.OpeningPutContainer
					DropOffMode.Drop -> MoverState.DroppingItems
				}
		}

		private fun SafeContext.openClosestContainer(
			positions: Collection<BlockPos>,
			onNoneAvailable: () -> Unit,
			onOpened: SafeContext.(pos: BlockPos) -> Unit
		) {
			val pos = positions.minByOrNull { it distSq player.blockPos }
				?: run {
					onNoneAvailable()
					return
				}

			openContainer(pos)
				.thenAction { onOpened(pos) }
				.start()
		}

		private fun SafeContext.moveFromContainerToContainer(
			from: Collection<Slot>,
			to: Collection<ItemStack>
		): Boolean {
			val filteredFrom = from.filter { !it.stack.isEmpty }
			val filteredTo = to.filter { it.isEmpty }
			if (filteredTo.isEmpty() || filteredFrom.isEmpty()) {
				player.closeHandledScreen()
				return true
			}
			val moveSlots = filteredFrom.subList(0, min(filteredTo.size, filteredFrom.size))
			if (moveSlots.isNotEmpty()) {
				val request = inventoryRequest(settleForLess = true) {
					moveSlots.forEach { slot ->
						quickMove(slot.id)
					}
				}.submit()
				if (!request.done) return false
			}
			player.closeHandledScreen()
			return true
		}

		private fun checkTimerProgress(
			fallbackState: MoverState,
			timeout: Int,
			progressionCheck: (() -> Boolean)? = null
		) {
			tickTimer.tick()
			if (progressionCheck?.invoke() == true) return
			if (tickTimer.hasSurpassed(timeout)) moverState = fallbackState
		}

		private enum class MoverState {
			OpeningPullContainer,
			TakingItems,
			OpeningPutEnderChest,
			PuttingInEnderChest,
			BreakingEmptyPullContainers,
			MessagingForPearl,
			AwaitingTeleport,
			DispensingPearl,
			AwaitingPearl,
			ThrowingPearl,
			DroppingItems,
			OpeningPutContainer,
			PuttingItems,
			OpeningPullEnderChest,
			PullingFromEnderChest,
			Killing,
			AwaitingDeath,
			Respawning,
			AwaitingRespawn
		}
	}

	private class PearlBot : Task<Unit>() {
		override val name
			get() = "Pearling $moverBotName for stash moving, current state: $pearlState"
		var pearlState = PearlState.Waiting

		init {
			listen<TickEvent.Pre> {
				when (pearlState) {
					PearlState.Pressing -> {
						val buttonPos = pearlBotButton ?: run { failWithLog("No pearl bot button set!", ::failure); return@listen }
						getButtonPressTask(buttonPos, ::failure)
							?.thenAction {
								pearlState = PearlState.Waiting
							}
							?.start()
					}
					else -> {}
				}
			}

			listen<ChatEvent.Receive> { event ->
				if (!event.message.string.startsWith("$moverBotName whispers")) return@listen
				pearlState = PearlState.Pressing
			}
		}

		private enum class PearlState {
			Waiting,
			Pressing
		}
	}

	context(safeContext: SafeContext)
	private fun getButtonPressTask(pos: BlockPos, failure: (String) -> Unit): Task<*>? =
		with (safeContext) {
			val buttonState = blockState(pos)
			if (buttonState.block !is ButtonBlock) {
				failure("Pearl button position does not contain a button!")
			}
			return if (!buttonState.get(Properties.POWERED)) {
				StashMover.withSafeAutomated {
					mapOf(pos to TargetState.State(buttonState.with(Properties.POWERED, true)))
						.build()
				}
			} else null
		}

	private fun failWithLog(message: String, failure: (String) -> Unit) {
		failure(message)
		StashMover.logError(message)
	}
}