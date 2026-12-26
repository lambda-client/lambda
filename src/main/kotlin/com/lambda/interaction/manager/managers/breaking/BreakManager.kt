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

package com.lambda.interaction.manager.managers.breaking

import com.lambda.config.blocks.BreakConfig
import com.lambda.config.blocks.BreakConfig.BreakConfirmationMode
import com.lambda.config.blocks.BreakConfig.BreakMode
import com.lambda.config.blocks.HotbarConfig
import com.lambda.context.AutomatedSafeContext
import com.lambda.context.SafeContext
import com.lambda.event.events.ConnectionEvent
import com.lambda.event.events.EntityEvent
import com.lambda.event.events.TickEvent
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.interaction.construction.blueprint.toStructure
import com.lambda.interaction.construction.simulation.context.BreakContext
import com.lambda.interaction.construction.simulation.result.results.BreakResult
import com.lambda.interaction.construction.simulation.sim
import com.lambda.interaction.construction.verify.TargetState
import com.lambda.interaction.container.selection.StackSelection
import com.lambda.interaction.handler.handlers.DecoyBlockHandler
import com.lambda.interaction.handler.handlers.PacketLimitHandler
import com.lambda.interaction.handler.handlers.PacketType
import com.lambda.interaction.handler.handlers.breaking.BrokenBlockHandler
import com.lambda.interaction.handler.handlers.breaking.BrokenBlockHandler.destroyBlock
import com.lambda.interaction.handler.handlers.breaking.BrokenBlockHandler.pendingActions
import com.lambda.interaction.handler.handlers.breaking.BrokenBlockHandler.startPending
import com.lambda.interaction.handler.handlers.breaking.RebreakHandler
import com.lambda.interaction.handler.handlers.breaking.RebreakHandler.getRebreakPotential
import com.lambda.interaction.handler.handlers.breaking.RebreakResult
import com.lambda.interaction.manager.Manager
import com.lambda.interaction.manager.ManagerUtils.isPosBlocked
import com.lambda.interaction.manager.PositionBlocking
import com.lambda.interaction.manager.Request.Companion.invoke
import com.lambda.interaction.manager.managers.breaking.BreakInfo.BreakType.Primary
import com.lambda.interaction.manager.managers.breaking.BreakInfo.BreakType.Rebreak
import com.lambda.interaction.manager.managers.breaking.BreakInfo.BreakType.RedundantSecondary
import com.lambda.interaction.manager.managers.breaking.BreakInfo.BreakType.Secondary
import com.lambda.interaction.manager.managers.breaking.BreakManager.abandonedBreak
import com.lambda.interaction.manager.managers.breaking.BreakManager.activeInfos
import com.lambda.interaction.manager.managers.breaking.BreakManager.activeRequest
import com.lambda.interaction.manager.managers.breaking.BreakManager.breakInfos
import com.lambda.interaction.manager.managers.breaking.BreakManager.breaks
import com.lambda.interaction.manager.managers.breaking.BreakManager.canAccept
import com.lambda.interaction.manager.managers.breaking.BreakManager.handlePreProcessing
import com.lambda.interaction.manager.managers.breaking.BreakManager.hotbarRequest
import com.lambda.interaction.manager.managers.breaking.BreakManager.initNewBreak
import com.lambda.interaction.manager.managers.breaking.BreakManager.maxBreaksThisTick
import com.lambda.interaction.manager.managers.breaking.BreakManager.nullify
import com.lambda.interaction.manager.managers.breaking.BreakManager.populateFrom
import com.lambda.interaction.manager.managers.breaking.BreakManager.processNewBreak
import com.lambda.interaction.manager.managers.breaking.BreakManager.processRequest
import com.lambda.interaction.manager.managers.breaking.BreakManager.rotationRequest
import com.lambda.interaction.manager.managers.breaking.BreakManager.updateBreakProgress
import com.lambda.interaction.manager.managers.breaking.BreakManager.updatePreProcessing
import com.lambda.interaction.manager.managers.breaking.SwapInfo.Companion.getSwapInfo
import com.lambda.interaction.manager.managers.hotbar.HotbarManager
import com.lambda.interaction.manager.managers.hotbar.HotbarRequest
import com.lambda.interaction.manager.managers.hotbar.hotbarRequest
import com.lambda.interaction.manager.managers.rotating.RotationRequest
import com.lambda.threading.runGameScheduled
import com.lambda.threading.runSafe
import com.lambda.threading.withSafeAutomated
import com.lambda.util.BlockUtils.calcItemBlockBreakingDelta
import com.lambda.util.BlockUtils.isEmpty
import com.lambda.util.BlockUtils.isNotBroken
import com.lambda.util.BlockUtils.isNotEmpty
import com.lambda.util.extension.tickDelta
import com.lambda.util.math.lerp
import com.lambda.util.player.PlayerUtils.gamemode
import com.lambda.util.player.PlayerUtils.swingHand
import com.lambda.util.player.RotationUtils.getVisibleSurfaces
import net.minecraft.client.sound.PositionedSoundInstance
import net.minecraft.client.sound.SoundInstance
import net.minecraft.entity.ItemEntity
import net.minecraft.item.ItemStack
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket
import net.minecraft.sound.SoundCategory
import net.minecraft.util.Hand
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import kotlin.math.max

/**
 * Manager responsible for breaking blocks in the most efficient manner possible. It can be accessed
 * from anywhere through a [BreakRequest].
 *
 * If configured with the right options enabled, this manager can break two blocks simultaneously, even if the two breaks come from
 * different requests. Each break will be handled using its own config, and just like the other managers, priority is a first-come, first-served
 * style system.
 */
object BreakManager : Manager<BreakRequest>(0), PositionBlocking {
	private val breakInfos = arrayOfNulls<BreakInfo>(2)

	private val activeInfos
		get() = breakInfos
			.filterNotNull()
			.filter { it.type != RedundantSecondary }

	private var primaryBreak: BreakInfo?
		get() = breakInfos[0]
		set(value) { breakInfos[0] = value }

	private var secondaryBreak: BreakInfo?
		get() = breakInfos[1]
		set(value) { breakInfos[1] = value }

	private val abandonedBreak
		get() = breakInfos[1].let { secondary ->
			if (secondary?.abandoned == true && secondary.type != RedundantSecondary) secondary
			else null
		}

	val currentStackSelection
		get() = activeInfos
			.lastOrNull {
				it.breakConfig.doubleBreak || it.type == Secondary
			}?.context?.itemSelection
			?: StackSelection.EVERYTHING

	override val blockedPositions
		get() = activeInfos.map { it.context.blockPos } +
				pendingActions.filter { !it.broken }.map { it.context.blockPos }

	private var activeRequest: BreakRequest? = null

	private var hotbarRequest: HotbarRequest? = null
	private var toolSwapPause = 0
	private var minToolKeepTicks = 0
	private val swapped get() = hotbarRequest?.let { it.done && it.swapPauseAge >= toolSwapPause } != false
	private var heldHotbarRequest: HotbarRequest? = null
		get() = field?.takeIf { it.done }

	private val AutomatedSafeContext.canSwapToDecoy
		get() =
			listOfNotNull(
				hotbarConfig,
				heldHotbarRequest?.hotbarConfig
			).all { HotbarManager.canSwap(2, it) }
	private val AutomatedSafeContext.outOfDecoySwaps
		get() = hotbarConfig.swapDelay <= 0 &&
				hotbarConfig.swapsPerTick >= 3 &&
				HotbarManager.swapsThisTick + 2 > hotbarConfig.swapsPerTick

	private var rotationRequest: RotationRequest? = null
	private val rotated get() = rotationRequest?.done != false

	private var breakDelay = 0
	private var oldGrimBreakDelay = 0
	private var bypassingOldGrimBreakDelay = false
	var breaksThisTick = 0
	private var maxBreaksThisTick = 0

	private var breaks = mutableListOf<BreakContext>()

	var lastPosStarted: BlockPos? = null
		set(value) {
			if (value != field) RebreakHandler.clearRebreak()
			field = value
		}

	const val OLD_GRIM_Y_OFFSET = 955

	private enum class StartResult {
		Started,
		Deferred,
		Rejected
	}

	private enum class DecoyResult {
		Sent,
		Denied,
		Stuck
	}

	private data class DecoyBlock(val pos: BlockPos, val slot: Int)

	/**
	 * A finishing swap can make every available decoy instant-breakable. Wait for that
	 * swap to restore, unless starting this break itself requires the swapped tool.
	 */
	private enum class NewGrimStartMode {
		Decoy,
		Deferred,
		Vanilla;

		companion object {
			fun select(
				hasDecoy: Boolean,
				temporarySwap: Boolean,
				needsStartSwap: Boolean = false
			) =
				when {
					hasDecoy -> Decoy
					temporarySwap && !needsStartSwap -> Deferred
					else -> Vanilla
				}
		}
	}

	override fun load(): String {
		super.load()

		listen<TickEvent.Post>({ Int.MIN_VALUE }) {
			if (primaryBreak?.breaking == false) primaryBreak = null
			breakInfos.forEach { it?.tickChecks() }
			if (breakDelay > 0) breakDelay--
			if (oldGrimBreakDelay > 0) oldGrimBreakDelay--
			activeRequest = null
			breaks = mutableListOf()
			breaksThisTick = 0
		}

		listen<WorldEvent.BlockUpdate.Server>({ Int.MIN_VALUE }) { event ->
			breakInfos
				.firstOrNull { it?.context?.blockPos == event.pos }
				?.let { info ->
					// if not broken
					if (isNotBroken(info.context.cachedState, event.newState)) {
						// update the cached state
						info.context.cachedState = event.newState
						return@listen
					}
					destroyBlock(info)
					if (info.type == RedundantSecondary) {
						info.nullify()
						return@listen
					}
					info.predictDrops(player.mainHandStack)
					info.request.onStops.invoke(info.context.blockPos)
					info.internalOnBreak()
					RebreakHandler.offerRebreak(info)
					if (!info.callbacksCompleted) info.startPending()
					info.nullify()
				}
		}

		// ToDo: Dependent on the tracked data order. When set stack is called after position it wont work
		listen<EntityEvent.Update>({ Int.MIN_VALUE }) {
			runGameScheduled {
				val entity = it.entity
				if (entity !is ItemEntity) return@runGameScheduled
				if (pendingActions.any { info -> matchesBlockItem(info, entity) }) return@runGameScheduled

				breakInfos
					.filterNotNull()
					.firstOrNull { info -> matchesBlockItem(info, entity) }
					?.internalOnItemDrop(entity)
			}
		}

		listenUnsafe<ConnectionEvent.Connect.Pre>({ Int.MIN_VALUE }) {
			primaryBreak = null
			secondaryBreak = null
			breakDelay = 0
			oldGrimBreakDelay = 0
		}

		immediateRenderer("BreakManager Immediate Renderer") {
			runSafe {
				val activeStack = breakInfos
					.filterNotNull()
					.firstOrNull()?.swapStack ?: return@immediateRenderer

				breakInfos
					.filterNotNull()
					.forEach { info ->
						if (!info.breaking) return@forEach

						val config = info.breakConfig
						if (!config.renders) return@immediateRenderer
						val swapMode = config.swapMode
						val breakDelta =
							info.request.withSafeAutomated {
								val useActiveStack = info.type != RedundantSecondary && swapMode.isEnabled() && swapMode != BreakConfig.SwapMode.Start
								info.calcBreakDelta(if (useActiveStack) activeStack else player.mainHandStack).toDouble()
							}
						val currentDelta = info.breakingTicks * breakDelta

						val threshold = info.getBreakThreshold()
						val adjustedThreshold = threshold + (breakDelta * config.fudgeFactor)

						val currentProgress = currentDelta / adjustedThreshold
						val nextTicksProgress = (currentDelta + breakDelta) / adjustedThreshold
						val interpolatedProgress = lerp(mc.tickDelta, currentProgress, nextTicksProgress)

						val fillColor =
							if (config.dynamicFillColor)
								lerp(interpolatedProgress, config.startFillColor, config.endFillColor)
							else config.staticFillColor

						val outlineColor =
							if (config.dynamicOutlineColor)
								lerp(interpolatedProgress, config.startOutlineColor, config.endOutlineColor)
							else config.staticOutlineColor

						val pos = info.context.blockPos
						info.context.cachedState.getOutlineShape(world, pos).boundingBoxes.map {
							it.offset(pos)
						}.forEach { box ->
							val animationMode = config.animation
							val interpolatedBox = interpolateBox(box, interpolatedProgress, animationMode)
							box(interpolatedBox, config.outlineConfig) {
								if (!config.outline) hideOutline()
								if (!config.fill) hideFill()
								colors(fillColor, outlineColor)
							}
						}
					}
			}
		}

		return "Loaded Break Manager"
	}

	override fun SafeContext.onOpen() {
		processRequest(activeRequest)
		simulateAbandoned()
	}

	override fun SafeContext.onClose() {
		checkForCancels()
	}

	/**
	 * Attempts to accept and process the request, if there is not already an [activeRequest] and the
	 * [BreakRequest.contexts] collection is not empty. If nowOrNothing is true, the request is cleared
	 * after the first process.
	 *
	 * @see processRequest
	 */
	override fun AutomatedSafeContext.handleRequest(request: BreakRequest) {
		if (activeRequest != null || request.contexts.isEmpty()) return

		activeRequest = request
		processRequest(request)
		if (request.nowOrNothing) {
			activeRequest = null
			breaks = mutableListOf()
		}
	}

	/**
	 * Handles populating the manager, updating break progresses, and clearing the active request
	 * when all breaks are complete.
	 *
	 * @see populateFrom
	 * @see processNewBreak
	 * @see handlePreProcessing
	 * @see updateBreakProgress
	 */
	private fun SafeContext.processRequest(request: BreakRequest?) {
		request?.let { request ->
			if (request.fresh) populateFrom(request)
		}

		var noNew: Boolean
		var noProgression: Boolean
		val heldBefore = heldHotbarRequest
		minToolKeepTicks = 0

		while (true) {
			noNew = request?.let { !processNewBreak(request) } != false

			// Reversed so that the breaking order feels natural to the user as the primary break is always the
			// last break to be started
			handlePreProcessing()
			noProgression =
				activeInfos
					.filter { it.updatedThisTick && it.shouldProgress }
					.asReversed()
					.run {
						if (isEmpty()) true
						else {
							forEach { breakInfo ->
								updateBreakProgress(breakInfo)
							}
							false
						}
					}

			if (noNew && noProgression) break
		}

		heldHotbarRequest?.takeIf { it !== heldBefore }?.let { keepHotbarRequest(it) }
		if (breaks.isEmpty()) activeRequest = null
		if (breaksThisTick > 0 || activeInfos.isNotEmpty()) {
			activeThisTick = true
		}
	}

	/**
	 * Filters the requests [BreakContext]s, and iterates over the [breakInfos] collection looking for matches
	 * in positions. If a match is found, the [BreakInfo] is updated with the new context.
	 * The [breaks] collection is then populated with the new appropriate contexts, and the [maxBreaksThisTick]
	 * value is set.
	 *
	 * @see canAccept
	 * @see BreakInfo.updateInfo
	 */
	private fun SafeContext.populateFrom(request: BreakRequest) = request.withSafeAutomated {
		// Sanitize the new breaks
		val newBreaks = request.contexts
			.distinctBy { it.blockPos }
			.filter { canAccept(it) && (!request.nowOrNothing || it.instantBreak) }
			.toMutableList()

		// Update the current break infos
		breakInfos
			.filterNotNull()
			.forEach { info ->
				val ctx = newBreaks.find { ctx ->
					ctx.blockPos == info.context.blockPos
				} ?: return@forEach

				newBreaks.remove(ctx)

				if (info.updatedThisTick && info.type != RedundantSecondary && !info.abandoned) return@forEach

				when {
					info.type == RedundantSecondary -> info.request.onStarts.invoke(info.context.blockPos)
					info.abandoned -> {
						info.abandoned = false
						info.request.onStarts.invoke(info.context.blockPos)
					}
					else -> if (info.breaking) info.request.onUpdates.invoke(info.context.blockPos)
				}

				info.updateInfo(ctx, request)
			}

		breaks = newBreaks
			.take((buildConfig.maxPendingActions - request.pendingInteractions.size).coerceAtLeast(0))
			.toMutableList()

		maxBreaksThisTick = breakConfig.breaksPerTick
	}

	/**
	 * @return if the break context can be accepted.
	 */
	private fun SafeContext.canAccept(newCtx: BreakContext): Boolean {
		if (activeInfos.none { it.context.blockPos == newCtx.blockPos } && isPosBlocked(newCtx.blockPos)) return false

		val hardness = newCtx.cachedState.getHardness(world, newCtx.blockPos)

		return newCtx.cachedState.isNotEmpty && (hardness != -1f || player.isCreative)
	}

	/**
	 * Updates the pre-processing for [BreakInfo] elements within [activeInfos] as long as they've been updated this tick.
	 * This method also populates [rotationRequest] and [hotbarRequest].
	 *
	 * @see updatePreProcessing
	 */
	private fun SafeContext.handlePreProcessing() {
		if (activeInfos.isEmpty()) return

		activeInfos
			.filter { it.updatedThisTick }
			.let { infos ->
				rotationRequest = infos.lastOrNull { info ->
					info.breakConfig.rotate
				}?.let { info ->
					val rotation = info.context.rotationRequest
					rotation.submit(false)
				}

				infos.forEach { it.updatePreProcessing() }

				val first = infos.firstOrNull() ?: return@let
				val last = infos.lastOrNull { it.swapInfo.swap && it.shouldProgress } ?: return@let

				val minKeepTicks = if (first.swapInfo.longSwap || last.swapInfo.longSwap) 1 else 0
				val serverSwapTicks = max(first.breakConfig.serverSwapTicks, last.breakConfig.serverSwapTicks)
				toolSwapPause = last.request.hotbarConfig.swapPause.coerceAtLeast(serverSwapTicks - 1)
				minToolKeepTicks =
					if (heldHotbarRequest?.slot == last.context.hotbarIndex) max(minToolKeepTicks, minKeepTicks)
					else minKeepTicks

				hotbarRequest =
					with(last) {
						val decoySwaps = request.breakConfig.breakMode == BreakMode.NewGrim
						request.hotbarRequest(context.hotbarIndex, nowOrNothing = true) {
							keepTicks(if (decoySwaps) 0 else request.hotbarConfig.keepTicks.coerceAtLeast(minKeepTicks))
							swapPause(0)
						}.submit(false)
					}
				heldHotbarRequest = hotbarRequest

				return
			}

		hotbarRequest = null
	}

	private fun keepHotbarRequest(tool: HotbarRequest) {
		heldHotbarRequest =
			tool.hotbarRequest(tool.slot, nowOrNothing = true) {
				keepTicks(tool.hotbarConfig.keepTicks.coerceAtLeast(minToolKeepTicks))
				swapPause(0)
			}.submit(false)
	}

	/**
	 * Attempts to start breaking as many [BreakContext]'s from the [breaks] collection as possible.
	 *
	 * @return false if a context cannot be started or the maximum active breaks have been reached.
	 *
	 * @see initNewBreak
	 */
	private fun SafeContext.processNewBreak(request: BreakRequest): Boolean =
		request.withSafeAutomated {
			if (tickStage !in request.breakConfig.tickStageMask) return false
			if (breakDelay > 0) return false
			if (breakConfig.breakMode == BreakMode.OldGrim && !bypassingOldGrimBreakDelay && oldGrimBreakDelay > 0) return false
			if (breaksThisTick >= maxBreaksThisTick) return false

			breaks.forEach { ctx ->
				if (breaksThisTick >= maxBreaksThisTick) return false
				if (!currentStackSelection.matches(player.inventory.getStack(ctx.hotbarIndex))) return@forEach

				initNewBreak(ctx, request) ?: return false
				breaks.remove(ctx)
				return true
			}
			return false
		}

	/**
	 * Attempts to accept the [requestCtx] into the [breakInfos].
	 *
	 * If a primary [BreakInfo] is active, as long as the tick stage is valid, it is transformed
	 * into a secondary break, so a new primary can be initialized. This means sending a
	 * PlayerActionC2SPacket with action: STOP_DESTROY_BLOCK
	 * packet to the server to start the automated breaking server side.
	 *
	 * If there is no way to keep both breaks, and the primary break hasn't been updated yet,
	 * the primary break is canceled. Otherwise, the break cannot be started.
	 *
	 * @return the [BreakInfo], or null, if the break context wasn't accepted.
	 *
	 * @see net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket
	 */
	private fun AutomatedSafeContext.initNewBreak(
		requestCtx: BreakContext,
		request: BreakRequest
	): BreakInfo? {
		// Do not stop/promote the current primary just to discover that the next
		// START has no decoy while a previous finishing swap is still active.
		if (breakConfig.breakMode == BreakMode.NewGrim &&
			!gamemode.isCreative &&
			heldHotbarRequest?.hotbarConfig?.swapMode == HotbarConfig.SwapMode.Temporary
		) {
			val progress = requestCtx.cachedState.calcItemBlockBreakingDelta(requestCtx.blockPos, player.mainHandStack)
			if (progress < 1 && findDecoyStart() == null) return null
		}

		val breakInfo = BreakInfo(requestCtx, Primary, request)
		primaryBreak?.let { primary ->
			val primaryConfig = primary.breakConfig
			if (tickStage !in primaryConfig.tickStageMask) return null
			if (!PacketLimitHandler.canSendPackets(1, PacketType.PlayerAction)) return null

			if (!primaryConfig.doubleBreak || secondaryBreak != null) {
				if (!primary.updatedThisTick) {
					primary.cancelBreak()
					return@let
				} else return null
			}

			if (!primary.breaking) return null
			if (primary.vanillaFallback) return null

			if (primaryConfig.breakMode == BreakMode.OldGrim || primaryConfig.breakMode == BreakMode.NewGrim) {
				val breakDelta = primary.calcBreakDelta()
				if (!primary.progressedThisTick) return null
				if (primary.breakingTicks * breakDelta >= primaryConfig.breakThreshold) return null
			}

			val decoy = if (primaryConfig.breakMode == BreakMode.NewGrim) findDecoyStart() else null
			if (decoy != null && !PacketLimitHandler.canSendPackets(2, PacketType.PlayerAction)) return null

			val decoyResult = decoy?.let { sendDecoyStart(it) }
			if (decoyResult == DecoyResult.Stuck) {
				PacketLimitHandler.sentPackets(1, PacketType.PlayerAction)
				return null
			}
			secondaryBreak =
				primary.apply {
					type = Secondary
					stopBreakPacket()
					if (breakConfig.breakMode == BreakMode.OldGrim) oldGrimBreakDelay = 6
				}
			PacketLimitHandler.sentPackets(if (decoyResult == DecoyResult.Sent) 2 else 1, PacketType.PlayerAction)
			return@let
		}

		primaryBreak = breakInfo
		BrokenBlockHandler.setPendingConfigs()
		return primaryBreak
	}

	/**
	 * Simulates and updates the [abandonedBreak].
	 */
	private fun SafeContext.simulateAbandoned() {
		// Cancelled but double breaking so requires break manager to continue the simulation
		val abandonedInfo = abandonedBreak ?: return

		abandonedInfo.request.withSafeAutomated {
			abandonedInfo.context.blockPos
				.toStructure(TargetState.Empty)
				.sim()
				.filterIsInstance<BreakResult.Break>()
				.filter { canAccept(it.context) }
				.sorted()
				.let { sim ->
					abandonedInfo.updateInfo(sim.firstOrNull()?.context ?: return)
				}
		}
	}

	/**
	 * Checks if any active [BreakInfo]s are not updated this tick, and are within the timeframe of a valid tick stage.
	 * If so, the [BreakInfo] is either canceled, or progressed if the break is redundant.
	 */
	private fun SafeContext.checkForCancels() {
		breakInfos
			.filterNotNull()
			.filter { !it.updatedThisTick && tickStage in it.breakConfig.tickStageMask }
			.forEach { info ->
				if (info.type == RedundantSecondary && !info.progressedThisTick) {
					val cachedState = info.context.cachedState
					if (cachedState.isEmpty) {
						info.nullify()
						return@forEach
					}
					info.request.withSafeAutomated {
						val breakDelta = info.calcBreakDelta()
						val ticksToBreak = 1.0 / breakDelta
						val ticksPast = info.breakingTicks - ticksToBreak
						if (ticksPast >= 200) {
							info.nullify()
							return@forEach
						}
					}
					info.progressedThisTick = true
					info.breakingTicks++
				} else info.cancelBreak()
			}
	}

	/**
	 * Begins the post-break logic sequence for the given [info].
	 *
	 * [BreakConfirmationMode.None] Will assume the block has been broken server side, and will only persist
	 * the [info] if the requester has any untriggered callbacks. E.g., if the block has broken, but the item hasn't dropped
	 * and the requester has specified an itemDrop callback.
	 *
	 * [BreakConfirmationMode.BreakThenAwait] Will perform all post-block break actions, such as spawning break particles,
	 * playing sounds, etc. However, it will store the [info] in the pending interaction collections before triggering the
	 * [BreakInfo.internalOnBreak] callback, in case the server rejects the break.
	 *
	 * [BreakConfirmationMode.AwaitThenBreak] Will immediately place the [info] into the pending interaction collections.
	 * Once the server responds, confirming the break, the post-break actions will take place, and the [BreakInfo.internalOnBreak]
	 * callback will be triggered.
	 *
	 * @see destroyBlock
	 * @see startPending
	 * @see nullify
	 */
	private fun AutomatedSafeContext.onBlockBreak(info: BreakInfo) {
		info.predictDrops(player.mainHandStack)
		if (info.type != Rebreak) info.request.onStops.invoke(info.context.blockPos)
		when (breakConfig.breakConfirmation) {
			BreakConfirmationMode.None -> {
				destroyBlock(info)
				info.internalOnBreak()
				RebreakHandler.offerRebreak(info)
				if (!info.callbacksCompleted) info.startPending()
			}
			BreakConfirmationMode.BreakThenAwait -> {
				destroyBlock(info)
				info.startPending()
			}
			BreakConfirmationMode.AwaitThenBreak -> {
				info.startPending()
			}
		}
		breaksThisTick++
		if (info.type == Primary && !info.vanillaInstantBreakable) {
			breakDelay = if (info.vanillaFallback) max(breakConfig.breakDelay, 6) else breakConfig.breakDelay
			if (breakConfig.breakMode == BreakMode.OldGrim && !player.isCreative) oldGrimBreakDelay = 6
			bypassingOldGrimBreakDelay = info.bypassedDelay
		}
		info.nullify()
	}

	context(_: SafeContext)
	private fun BreakInfo.updatePreProcessing() = request.withSafeAutomated {
		shouldProgress = !progressedThisTick
				&& tickStage in breakConfig.tickStageMask
				&& (rotated || type != Primary)

		if (updatedPreProcessingThisTick) return@withSafeAutomated
		updatedPreProcessingThisTick = true

		swapStack = player.inventory.getStack(context.hotbarIndex)
		rebreakPotential = getRebreakPotential()
		swapInfo = getSwapInfo()
	}

	/**
	 * Attempts to cancel the break.
	 *
	 * Secondary blocks are monitored by the server and keep breaking regardless of the clients' actions.
	 * This means that the break cannot be completely stopped. Instead, it must be monitored as we can't start
	 * another secondary [BreakInfo] until the previous has broken or its state has become empty.
	 *
	 * If the user has [BreakConfig.unsafeCancels] enabled, the info is made redundant, and mostly ignored.
	 * If not, the break continues.
	 */
	context(safeContext: SafeContext)
	private fun BreakInfo.cancelBreak() = with(safeContext) safeContext@{
		if (type == RedundantSecondary || abandoned) return@safeContext
		when (type) {
			Primary -> {
				// Deferred starts have not sent a START, so there is nothing to abort.
				if (!breaking) {
					nullify()
					request.onCancels.invoke(context.blockPos)
					return@safeContext
				}
				with(request) {
					if (!PacketLimitHandler.canSendPackets(1, PacketType.PlayerAction)) return@safeContext
				}
				nullify()
				setBreakingTextureStage(-1)
				abortBreakPacket()
				PacketLimitHandler.sentPackets(1, PacketType.PlayerAction)
				request.onCancels.invoke(context.blockPos)
			}
			Secondary -> {
				if (breakConfig.unsafeCancels) {
					type = RedundantSecondary
					setBreakingTextureStage(-1)
					request.onCancels.invoke(context.blockPos)
				} else abandoned = true
			}
			else -> {}
		}
	}

	private fun BreakInfo.nullify() =
		when (type) {
			Primary, Rebreak -> primaryBreak = null
			else -> secondaryBreak = null
		}

	/**
	 * A modified version of the vanilla updateBlockBreakingProgress method.
	 *
	 * @return if the update was successful.
	 *
	 * @see net.minecraft.client.network.ClientPlayerInteractionManager.updateBlockBreakingProgress
	 */
	private fun SafeContext.updateBreakProgress(info: BreakInfo): Unit =
		info.request.withSafeAutomated {
			val ctx = info.context
			info.progressedThisTick = true

			if (!info.breaking) {
				if (info.swapInfo.swap && !swapped) return
				when (startBreaking(info)) {
					StartResult.Rejected -> {
						info.nullify()
						info.request.onCancels.invoke(ctx.blockPos)
					}
					StartResult.Started, StartResult.Deferred -> {}
				}
				return
			}

			val hitResult = ctx.hitResult

			if (gamemode.isCreative && world.worldBorder.contains(ctx.blockPos)) {
				if (!PacketLimitHandler.canSendPackets(1, PacketType.PlayerAction)) return
				lastPosStarted = ctx.blockPos
				onBlockBreak(info)
				info.startBreakPacket()
				PacketLimitHandler.sentPackets(1, PacketType.PlayerAction)
				if (breakConfig.swing.isEnabled()) swingHand(breakConfig.swingType, Hand.MAIN_HAND)
				return
			}

			val blockState = ctx.cachedState
			if (blockState.isEmpty) {
				info.nullify()
				info.request.onCancels.invoke(ctx.blockPos)
				return
			}

			if (breakConfig.swapMode == BreakConfig.SwapMode.Constant && !swapped) return

			info.breakingTicks++

			val requiresDelayBypassing = info.type == Primary && breakConfig.breakMode == BreakMode.OldGrim && !info.bypassedDelay
			if (requiresDelayBypassing && PacketLimitHandler.canSendPackets(22, PacketType.PlayerAction) && oldGrimBreakDelay <= 0) {
				repeat(22) { info.startBreakPacket(OLD_GRIM_Y_OFFSET) }
				PacketLimitHandler.sentPackets(22, PacketType.PlayerAction)
				info.bypassedDelay = true
			}

			val breakDelta = info.calcBreakDelta()
			val progress = breakDelta * (info.breakingTicks - info.breakConfig.fudgeFactor)

			if (breakConfig.sounds) {
				if (info.soundsCooldown % 4.0f == 0.0f) {
					val blockSoundGroup = blockState.soundGroup
					mc.soundManager.play(
						PositionedSoundInstance(
							blockSoundGroup.hitSound,
							SoundCategory.BLOCKS,
							(blockSoundGroup.getVolume() + 1.0f) / 8.0f,
							blockSoundGroup.getPitch() * 0.5f,
							SoundInstance.createRandom(),
							ctx.blockPos
						)
					)
				}
				info.soundsCooldown++
			}

			if (breakConfig.particles) world.spawnBlockBreakingParticle(ctx.blockPos, hitResult.side)
			if (breakConfig.breakingTexture) info.setBreakingTextureStage()

			val swing = breakConfig.swing
			if (progress >= info.getBreakThreshold()) {
				if (info.swapInfo.swap && !swapped) return

				if (info.type == Primary && breakConfig.breakMode == BreakMode.OldGrim && oldGrimBreakDelay > 0) return

				// A protected START remains protected when the held tool changes.
				// Requiring a fresh decoy here would pin the finishing swap forever.
				val decoy =
					if (info.type == Primary && breakConfig.breakMode == BreakMode.NewGrim && !info.vanillaFallback) {
						findDecoyStart()
					} else null
				if (info.type == Primary && !PacketLimitHandler.canSendPackets(if (decoy != null) 2 else 1, PacketType.PlayerAction)) return

				val sendStopBreak = info.type == Primary
				val decoyResult = decoy?.let { sendDecoyStart(it) }
				if (decoyResult == DecoyResult.Stuck) {
					PacketLimitHandler.sentPackets(1, PacketType.PlayerAction)
					return
				}
				onBlockBreak(info)
				if (sendStopBreak) {
					info.stopBreakPacket()
					PacketLimitHandler.sentPackets(if (decoyResult == DecoyResult.Sent) 2 else 1, PacketType.PlayerAction)
				}
				if (swing.isEnabled() && swing != BreakConfig.SwingMode.Start) swingHand(breakConfig.swingType, Hand.MAIN_HAND)
			} else {
				if (swing == BreakConfig.SwingMode.Constant) swingHand(breakConfig.swingType, Hand.MAIN_HAND)
			}
		}

	/**
	 * A modified version of the minecraft attackBlock method.
	 *
	 * @return whether the block started, should be retried, or was rejected.
	 *
	 * @see net.minecraft.client.network.ClientPlayerInteractionManager.attackBlock
	 */
	private fun AutomatedSafeContext.startBreaking(info: BreakInfo): StartResult {
		if (!PacketLimitHandler.canSendPackets(1, PacketType.PlayerAction)) return StartResult.Deferred
		val ctx = info.context

		if (info.rebreakPotential.isPossible()) {
			when (val rebreakResult = RebreakHandler.handleUpdate(info.context, info.request)) {
				is RebreakResult.StillBreaking -> {
					primaryBreak = rebreakResult.breakInfo.apply {
						type = Primary
						RebreakHandler.clearRebreak()
						request.onStarts.invoke(ctx.blockPos)
					}

					primaryBreak?.let { primary ->
						handlePreProcessing()
						updateBreakProgress(primary)
					}
					return StartResult.Started
				}
				is RebreakResult.Rebroke -> {
					info.type = Rebreak
					info.request.onReBreaks.invoke(ctx.blockPos)
					onBlockBreak(info)
					return StartResult.Started
				}
				else -> {}
			}
		}

		if (player.isBlockBreakingRestricted(world, ctx.blockPos, gamemode)) return StartResult.Rejected
		if (!player.mainHandStack.canMine(ctx.cachedState, world, ctx.blockPos, player)) return StartResult.Rejected
		if (!world.worldBorder.contains(ctx.blockPos)) return StartResult.Rejected

		if (gamemode.isCreative) {
			lastPosStarted = ctx.blockPos
			info.request.onStarts.invoke(ctx.blockPos)
			onBlockBreak(info)
			info.startBreakPacket()
			PacketLimitHandler.sentPackets(1, PacketType.PlayerAction)
			if (breakConfig.swing.isEnabled()) swingHand(breakConfig.swingType, Hand.MAIN_HAND)
			return StartResult.Started
		}
		if (info.breaking) return StartResult.Rejected

		val progress = info.calcBreakDelta()

		var packetCount = 1
		info.vanillaInstantBreakable = progress >= 1
		val breakMode = breakConfig.breakMode
		if (breakMode == BreakMode.OldGrim && info.vanillaInstantBreakable && oldGrimBreakDelay > 0) return StartResult.Rejected
		val isGrim = breakMode == BreakMode.Grim
		val oldGrim = breakMode == BreakMode.OldGrim && !info.vanillaInstantBreakable
		val newGrim = breakMode == BreakMode.NewGrim && !info.vanillaInstantBreakable
		val decoy = if (newGrim) findDecoyStart() else null
		if (newGrim) {
			if (decoy == null && outOfDecoySwaps && findDecoyStart(true) != null) return StartResult.Deferred
			val startMode =
				NewGrimStartMode.select(
					decoy != null,
					heldHotbarRequest?.hotbarConfig?.swapMode == HotbarConfig.SwapMode.Temporary,
					needsStartSwap = info.swapInfo.swap
				)
			if (startMode == NewGrimStartMode.Deferred) return StartResult.Deferred
			info.vanillaFallback = startMode == NewGrimStartMode.Vanilla
		}
		val instantBreakable = progress >= info.getBreakThreshold()
		val requiresSecondStop = instantBreakable && !info.vanillaInstantBreakable

		if (isGrim) packetCount++
		else if (oldGrim) packetCount++
		if (decoy != null) packetCount++
		if (requiresSecondStop) packetCount++

		if (!PacketLimitHandler.canSendPackets(packetCount, PacketType.PlayerAction)) return StartResult.Deferred

		val start = {
			info.request.onStarts.invoke(ctx.blockPos)

			lastPosStarted = ctx.blockPos

			if (info.breakingTicks == 0) {
				info.context.cachedState.onBlockBreakStart(world, ctx.blockPos, player)
			}

			if (instantBreakable) onBlockBreak(info)
			else {
				info.apply {
					breaking = true
					breakingTicks = 1
					soundsCooldown = 0.0f
					if (breakConfig.breakingTexture) setBreakingTextureStage()
				}
			}

			if (isGrim) info.stopBreakPacket()
			info.startBreakPacket()
			if (oldGrim) info.startBreakPacket(OLD_GRIM_Y_OFFSET)
		}

		start()
		if (decoy?.let { sendDecoyStart(it) } == DecoyResult.Denied) {
			info.vanillaFallback = true
			packetCount--
		}
		if (requiresSecondStop) info.stopBreakPacket()

		PacketLimitHandler.sentPackets(packetCount, PacketType.PlayerAction)

		if (breakConfig.swing.isEnabled() && (breakConfig.swing != BreakConfig.SwingMode.End || instantBreakable)) {
			swingHand(breakConfig.swingType, Hand.MAIN_HAND)
		}

		return StartResult.Started
	}

	private fun AutomatedSafeContext.findDecoyStart(canSwap: Boolean = canSwapToDecoy): DecoyBlock? {
		val heldSlot = player.inventory.selectedSlot
		val offsets =
			if (canSwap) 0..8
			else 0..0
		return offsets.firstNotNullOfOrNull { offset ->
			val slot = (heldSlot + offset) % 9
			DecoyBlockHandler.findDecoy(player.inventory.getStack(slot))?.let { DecoyBlock(it, slot) }
		}
	}

	private fun AutomatedSafeContext.sendDecoyStart(decoy: DecoyBlock): DecoyResult {
		val tool = heldHotbarRequest
		val heldSlot = player.inventory.selectedSlot
		if (decoy.slot == heldSlot) {
			sendDecoyPacket(decoy)
			return DecoyResult.Sent
		}

		val decoyRequest =
			hotbarRequest(decoy.slot, nowOrNothing = true) {
				keepTicks(0)
				swapPause(0)
			}.submit(false)
		if (!decoyRequest.done) return DecoyResult.Denied

		sendDecoyPacket(decoy)

		val restoreRequest =
			(tool ?: this).hotbarRequest(heldSlot, nowOrNothing = true) {
				keepTicks(0)
				swapPause(0)
			}.submit(false)
		if (tool != null && hotbarRequest?.slot == tool.slot) hotbarRequest = restoreRequest
		return if (restoreRequest.done) DecoyResult.Sent else DecoyResult.Stuck
	}

	private fun SafeContext.sendDecoyPacket(decoy: DecoyBlock) =
		interaction.sendSequencedPacket(world) { sequence: Int ->
			PlayerActionC2SPacket(
				PlayerActionC2SPacket.Action.START_DESTROY_BLOCK,
				decoy.pos,
				Box(decoy.pos).getVisibleSurfaces(player.eyePos).first(),
				sequence
			)
		}

	/**
	 * Wrapper method for calculating block-breaking delta.
	 */
	context(automatedSafeContext: AutomatedSafeContext)
	fun BreakInfo.calcBreakDelta(
		item: ItemStack = automatedSafeContext.player.mainHandStack
	) = with(automatedSafeContext) {
		val delta = context.cachedState.calcItemBlockBreakingDelta(context.blockPos, item)
		//ToDo: This setting requires some fixes / improvements in the player movement prediction to work properly. Currently, it's broken
//        if (config.desyncFix) {
//            val nextTickPrediction = buildPlayerPrediction().next()
//            if (player.isOnGround && !nextTickPrediction.onGround) {
//                delta /= 5.0f
//            }
//
//            val affectedThisTick = player.isSubmergedIn(FluidTags.WATER) && !EnchantmentHelper.hasAquaAffinity(player)
//            val simulatedPlayer = nextTickPrediction.predictionEntity.player
//            val affectedNextTick = simulatedPlayer.isSubmergedIn(FluidTags.WATER) && !EnchantmentHelper.hasAquaAffinity(simulatedPlayer)
//            if (!affectedThisTick && affectedNextTick) {
//                delta /= 5.0f
//            }
//        }
		delta
	}

	/**
	 * @return if the [ItemEntity] matches the [BreakInfo]'s expected item drop.
	 */
	fun matchesBlockItem(info: BreakInfo, entity: ItemEntity): Boolean {
		val inRange = info.context.blockPos.toCenterPos().isInRange(entity.pos, 0.5)
		val correctMaterial = !info.dropPredictionComplete || entity.stack.item in info.predictedDrops
		return inRange && correctMaterial
	}

	/**
	 * Interpolates the give [box] using the [BreakConfig]'s animation mode.
	 */
	private fun interpolateBox(box: Box, progress: Double, animationMode: BreakConfig.AnimationMode): Box {
		val boxCenter = Box(box.center, box.center)
		return when (animationMode) {
			BreakConfig.AnimationMode.Out -> lerp(progress, boxCenter, box)
			BreakConfig.AnimationMode.In -> lerp(progress, box, boxCenter)
			BreakConfig.AnimationMode.InOut ->
				if (progress >= 0.5f) lerp((progress - 0.5) * 2, boxCenter, box)
				else lerp(progress * 2, box, boxCenter)
			BreakConfig.AnimationMode.OutIn ->
				if (progress >= 0.5f) lerp((progress - 0.5) * 2, box, boxCenter)
				else lerp(progress * 2, boxCenter, box)
			else -> box
		}
	}
}
