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

import com.lambda.config.Group
import com.lambda.config.automation.setDefaultAutomationConfig
import com.lambda.config.blocks.HotbarConfig
import com.lambda.config.blocks.checkEat
import com.lambda.config.editSetting
import com.lambda.config.settings.collections.blockSetSetting
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.blockSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.Automated
import com.lambda.context.AutomatedSafeContext
import com.lambda.interaction.construction.blueprint.EMPTY_STRUCTURE
import com.lambda.interaction.construction.blueprint.propagatingBlueprint
import com.lambda.interaction.construction.verify.TargetState
import com.lambda.interaction.container.identity
import com.lambda.interaction.container.selection.ContainerSelection
import com.lambda.interaction.container.selection.StackSelection
import com.lambda.interaction.container.selection.mutate
import com.lambda.interaction.container.selection.select
import com.lambda.interaction.container.selection.stackSelection
import com.lambda.interaction.handler.handlers.BaritoneHandler
import com.lambda.interaction.handler.handlers.ContainerHandler.count
import com.lambda.interaction.handler.handlers.ContainerHandler.findSlots
import com.lambda.interaction.handler.handlers.ContainerHandler.findStacks
import com.lambda.interaction.handler.handlers.ContainerHandler.stacksAvailable
import com.lambda.interaction.manager.managers.rotating.rotationRequest
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.task.Task
import com.lambda.task.TaskMarker
import com.lambda.task.start
import com.lambda.task.tasks.DropTarget
import com.lambda.task.tasks.MergeHandling
import com.lambda.task.tasks.build
import com.lambda.task.tasks.drop
import com.lambda.task.tasks.farmEnderChests
import com.lambda.task.tasks.purgePickups
import com.lambda.task.tasks.travelTo
import com.lambda.task.tasks.wrappers.softFail
import com.lambda.task.tasks.wrappers.taskOrNull
import com.lambda.task.tasks.wrappers.thenOrNull
import com.lambda.task.tasks.wrappers.withLifetimeParent
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.Describable
import com.lambda.util.NamedEnum
import com.lambda.util.extension.Structure
import com.lambda.util.extension.moveY
import com.lambda.util.math.MathUtils.floorToInt
import com.lambda.util.math.rotateClockwise
import com.lambda.util.player.MovementUtils.octant
import com.lambda.util.player.MovementUtils.yaw
import com.lambda.util.world.StructureUtils.generateDirectionalTube
import net.minecraft.block.Block
import net.minecraft.block.Blocks
import net.minecraft.item.Items
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.EightWayDirection
import net.minecraft.util.math.Vec3i

object HighwayTools : Module(
	name = "HighwayTools",
	description = "Auto highway builder",
	tag = ModuleTag.WORLD,
	autoDisable = true
) {
	private const val PAVEMENT_GROUP = "Pavement"
	private const val FLOOR_GROUP = "Floor"
	private const val WALL_GROUP = "Wall"
	private const val CEILING_GROUP = "Ceiling"
	private const val ECHEST_GROUP = "EChest Farming"
	private const val STACK_SIZE = 64

	private val height by intSetting("Height", 4, 2..10, 1)
	private val width by intSetting("Width", 6, 1..30, 1)

	@Group(PAVEMENT_GROUP) private val pavement by enumSetting("Pavement", Material.Block, "Material for the pavement")
	@Group(PAVEMENT_GROUP) private val pavementMaterial by blockSetting("Pavement Material", Blocks.OBSIDIAN, "Material to build the highway with") { pavement == Material.Block }
	@Group(PAVEMENT_GROUP) private val rimHeight by intSetting("Pavement Rim Height", 1, 0..6, 1) { pavement != Material.None }
	@Group(PAVEMENT_GROUP) private val mineAboveRims by boolSetting("Mine Above Rims", true, "Whether to mine the blocks above the pavement rims") { pavement != Material.None && rimHeight > 0 }

	@Group(FLOOR_GROUP) private val floor by enumSetting("Floor", Material.None, "Material for the floor")
	@Group(FLOOR_GROUP) private val floorMaterial by blockSetting("Floor Material", Blocks.NETHERRACK, "Material to build the floor with") { floor == Material.Block }

	@Group(WALL_GROUP) private val rightWall by enumSetting("Right Wall", Material.None, "Build the right wall")
	@Group(WALL_GROUP) private val leftWall by enumSetting("Left Wall", Material.None, "Build the left wall")
	@Group(WALL_GROUP) private val wallMaterial by blockSetting("Wall Material", Blocks.NETHERRACK, "Material to build the walls with") { rightWall == Material.Block || leftWall == Material.Block }

	@Group(CEILING_GROUP) private val ceiling by enumSetting("Ceiling", Material.None, "Material for the ceiling")
	@Group(CEILING_GROUP) private val ceilingMaterial by blockSetting("Ceiling Material", Blocks.OBSIDIAN, "Material to build the ceiling with") { ceiling == Material.Block }

	@Group(ECHEST_GROUP) private val farmEnderChests by boolSetting("Farm Ender Chests", true, "Farms Ender Chests for obsidian when running low")
	@Group(ECHEST_GROUP) private val echestRestockStacks by intSetting("Echest Restock Stacks", 5, 1..27, 1, "Stacks of Ender Chests to acquire when restocking", " stack(s)") { farmEnderChests }
	@Group(ECHEST_GROUP) private val minDisposableStacks by intSetting("Min Disposable Stacks", 5, 1..27, 1, "Minimum stacks of disposables to keep", " stack(s)") { farmEnderChests }
	@Group(ECHEST_GROUP) private val silentSwap by boolSetting("Silent Swap", true, "Silently swaps when farming Ender Chests for maximum speed") { farmEnderChests }

	private val cornerBlock by enumSetting("Corner", Corner.None, "Include corner blocks in the highway") { pavement != Material.None }
	private val replaceableSolids by blockSetSetting("Replaceable Solids", setOf(Blocks.MAGMA_BLOCK, Blocks.SOUL_SAND))
	private val distance by intSetting("Distance", -1, -1..1000000, 1, "Distance to build the highway/tunnel (negative for infinite)")
	private val sliceSize by intSetting("Slice Size", 3, 1..5, 1, "Number of slices to build at once")

	private val echestRestockCount get() = echestRestockStacks * STACK_SIZE
	private val minDisposablesCount get() = minDisposableStacks * STACK_SIZE

	private var octant = EightWayDirection.NORTH
	private var distanceMoved = 0
	private var startPos = BlockPos.ORIGIN
	private var currentPos = BlockPos.ORIGIN
	private var batchStart = BlockPos.ORIGIN
	private var batchSlices = 0
	private var batchSlice = EMPTY_STRUCTURE
	private var runningTask: Task<*>? = null
	private var moveTask: Task<*>? = null
	private var moveTarget: BlockPos? = null
	private val Automated.dropRotation
		get() = rotationRequest { rotation(octant.yaw + 180.0, -20.0) }

	private val OBI_SELECTION = Items.OBSIDIAN.select(StackSelection.UNBOUNDED)
	private val PREDICTED_OBI_SELECTION = OBI_SELECTION.mutate { predictFutureStates() }

	private val NOT_OBI_OR_ECHEST_SELECTION =
		stackSelection(StackSelection.UNBOUNDED) {
			noneOfItems(Items.ENDER_CHEST, Items.OBSIDIAN)
			notShulkerBox()
		}

	enum class Material(
		override val displayName: String,
		override val description: String
	) : NamedEnum, Describable {
		None("None", "Wont change anything"),
		Solid("Solid", "Places solid blocks. Will use any full block available. Useful if you only want to make sure that the highway is encased."),
		Block("Block", "Places a specific block. Will use the block you specified in the settings"),
	}

	@Suppress("unused")
	enum class Corner(
		override val displayName: String,
		override val description: String
	) : NamedEnum, Describable {
		None("None", "Wont fill the corner block of the highway pavement below the rims."),
		Solid("Solid", "Fills the corner block of the highway pavement below the rims with solid blocks."),
	}

	init {
		setDefaultAutomationConfig()
			.withEdits {
				buildConfig::pathing.editSetting { defaultValue(true) }
				hotbarConfig::keepTicks.editSetting { defaultValue(0) }
			}

		onEnable {
			octant = player.octant
			startPos = player.blockPos
			currentPos = startPos
			buildHighway()
		}

		onDisable {
			runningTask?.cancel()
			runningTask = null
			moveTask = null
			moveTarget = null
			distanceMoved = 0
			BaritoneHandler.cancel()
		}
	}

	@TaskMarker
	private fun buildHighway() {
		runningTask = highwayBlueprint()
			.build()
			.onTickPre {
				checkEat()
					?.softFail()
					?.start()
			}
			.onTickPre { structure ->
				with(this) {
					if (stacksAvailable(OBI_SELECTION, ContainerSelection.HOTBAR_AND_INVENTORY)) return@onTickPre null
					if (!needsObi(structure)) return@onTickPre null

					val disposableDrops = disposableDropTargets()
					if (disposableDrops.isEmpty() && echestBreakCount(structure) <= 0) return@onTickPre null

					taskOrNull {
						if (disposableDrops.isEmpty()) null
						else drop(disposableDrops) { dropRotation }
					}.thenOrNull {
						val breakCount = echestBreakCount(structure)
						if (breakCount <= 0) null
						else {
							withEchestFarmConfig {
								farmEnderChests(breakCount, restockCount = echestRestockCount)
							}
						}
					}.withLifetimeParent {
						purgePickups(NOT_OBI_OR_ECHEST_SELECTION, MergeHandling.Ignore) { dropRotation }
					}.softFail()
						.start()
				}
			}
			.onTickPre {
				if (!this.buildConfig.pathing) {
					moveTask?.apply {
						cancel()
						moveTask = null
					}
					return@onTickPre null
				}
				val target = farthestCompletedSlice() ?: return@onTickPre null
				if (target == moveTarget) return@onTickPre null
				moveTarget = target
				moveTask?.cancel()
				moveTask =
					if (player.blockPos == target) null
					else travelTo(target)
						.softFail()
						.start(pauseParent = false)
				null
			}
			.start()
	}

	private fun <T> withEchestFarmConfig(block: Automated.() -> T) = EchestFarmingAutomated().run(block)

	private class EchestFarmingAutomated : Automated by this {
		override val hotbarConfig = EchestFarmingHotbarConfig()

		private class EchestFarmingHotbarConfig : HotbarConfig by hotbarConfig {
			override val keepTicks get() = if (silentSwap) 0 else hotbarConfig.keepTicks
		}
	}

	private fun highwayBlueprint() =
		propagatingBlueprint {
			if (distance in 0..distanceMoved) {
				this@HighwayTools.info("Highway built!")
				disable()
				return@propagatingBlueprint EMPTY_STRUCTURE
			}

			var structure = EMPTY_STRUCTURE
			val slice = generateSlice()
			batchStart = currentPos
			batchSlices = sliceSize
			batchSlice = slice
			repeat(sliceSize) {
				structure = structure
					.plus(slice.map { it.key.add(currentPos) to it.value })
				val vec = Vec3i(octant.offsetX, 0, octant.offsetZ)
				currentPos = currentPos.add(vec)
			}
			distanceMoved += sliceSize
			structure
		}

	private fun AutomatedSafeContext.farthestCompletedSlice(): BlockPos? {
		val completed =
			(0 until batchSlices)
				.map { batchStart.add(octant.offsetX * it, 0, octant.offsetZ * it) }
				.takeWhile { origin ->
					batchSlice.all { (offset, target) ->
						val pos = offset.add(origin)
						target.matches(blockState(pos), pos)
					}
				}
		return completed.lastOrNull()
	}

	private fun AutomatedSafeContext.disposableDropTargets(): List<DropTarget> {
		val slots =
			findSlots(
				stackSelection(StackSelection.UNBOUNDED) {
					ofAnyItems(inventoryConfig.disposables)
					notEmpty()
				},
				ContainerSelection.HOTBAR_AND_INVENTORY
			).orEmpty().sortedByDescending { it.stack.count }
		var remaining = minDisposablesCount
		return slots.mapIndexedNotNull { index, slot ->
			val stack = slot.stack
			val kept =
				if (index < minDisposableStacks) minOf(stack.count, remaining)
				else 0
			remaining -= kept
			val amount = stack.count - kept
			if (amount <= 0) null
			else slot.identity()?.let { DropTarget(it, stack, amount, whole = kept == 0, waitForResolution = false) }
		}
	}

	private fun AutomatedSafeContext.needsObi(structure: Structure): Boolean {
		if (!farmEnderChests) return false

		val remainingObi = structure
			.count {
				it.value.getState(it.key).isOf(Blocks.OBSIDIAN) &&
						!blockState(it.key).isOf(Blocks.OBSIDIAN)
			}
		return count(PREDICTED_OBI_SELECTION, ContainerSelection.HOTBAR_AND_INVENTORY) < remainingObi
	}

	private fun AutomatedSafeContext.echestBreakCount(structure: Structure): Int {
		if (!needsObi(structure)) return 0

		val stacks =
			findStacks(
				StackSelection.ALL_PREDICTED,
				ContainerSelection.HOTBAR_AND_INVENTORY,
				sorted = false
			).orEmpty()
		return maxEchestBreaks(
			freeSlots = stacks.count { it.isEmpty },
			obiRoom = stacks.filter { it.isOf(Items.OBSIDIAN) }.sumOf { it.maxCount - it.count },
			echestStacks = stacks.filter { it.isOf(Items.ENDER_CHEST) }.map { it.count },
			restockCount = echestRestockCount
		)
	}

	private fun maxEchestBreaks(
		freeSlots: Int,
		obiRoom: Int,
		echestStacks: List<Int>,
		restockCount: Int
	): Int {
		var free = freeSlots
		var room = obiRoom
		val echests = ArrayDeque(echestStacks.sorted())
		var breaks = 0

		while (true) {
			if (echests.isEmpty()) {
				val restockSlots = (restockCount + 63) / 64
				if (restockCount <= 0 || free < restockSlots) return breaks
				free -= restockSlots
				repeat(restockSlots) { echests.addLast(minOf(64, restockCount - it * 64)) }
			}

			echests[0]--
			if (echests[0] == 0) {
				echests.removeFirst()
				free++
			}

			if (room < 8) {
				if (free == 0) return breaks
				free--
				room += 64
			}
			room -= 8
			breaks++
		}
	}

	private fun generateSlice(): Structure {
		val structure = mutableMapOf<BlockPos, TargetState>()
		val orthogonal = octant.rotateClockwise(2)
		val center = (width / 2.0).floorToInt()

		// Hole
		structure += generateDirectionalTube(
			orthogonal,
			width,
			height,
			-center,
			0,
		).associateWith { TargetState.Air }

		if (pavement != Material.None) {
			structure += generateDirectionalTube(
				orthogonal,
				width,
				1,
				-center,
				0,
			).associateWith { target(pavement, pavementMaterial) }

			// Left rim
			structure += generateDirectionalTube(
				orthogonal,
				1,
				rimHeight,
				-center + width - 1,
				1,
			).associateWith { target(pavement, pavementMaterial) }

			// Right rim
			structure += generateDirectionalTube(
				orthogonal,
				1,
				rimHeight,
				-center,
				1,
			).associateWith { target(pavement, pavementMaterial) }

			if (cornerBlock == Corner.None && rimHeight > 0) {
				// Support for the left rim
				structure += generateDirectionalTube(
					orthogonal,
					1,
					1,
					-center + width - 1,
					0,
				).associateWith { TargetState.Support(Direction.UP) }

				// Support for the right rim
				structure += generateDirectionalTube(
					orthogonal,
					1,
					1,
					-center,
					0,
				).associateWith { TargetState.Support(Direction.UP) }
			}
		}

		if (pavement != Material.None && rimHeight > 0 && !mineAboveRims) {
			val aboveRimHeight = height - rimHeight - 1
			if (aboveRimHeight > 0) {
				structure -= generateDirectionalTube(
					orthogonal,
					1,
					aboveRimHeight,
					-center + width - 1,
					rimHeight + 1,
				)
				structure -= generateDirectionalTube(
					orthogonal,
					1,
					aboveRimHeight,
					-center,
					rimHeight + 1,
				)
			}
		}

		if (ceiling != Material.None) {
			structure += generateDirectionalTube(
				orthogonal,
				width,
				1,
				-center,
				height,
			).associateWith { target(ceiling, ceilingMaterial) }
		}

		val wallElevation =
			if (pavement != Material.None) rimHeight
			else 0 + if (pavement != Material.None) 1 else 0

		if (rightWall != Material.None) {
			structure += generateDirectionalTube(
				orthogonal,
				1,
				height - wallElevation,
				-center + width,
				wallElevation,
			).associateWith { target(rightWall, wallMaterial) }
		}

		if (leftWall != Material.None) {
			structure += generateDirectionalTube(
				orthogonal,
				1,
				height - wallElevation,
				-center - 1,
				wallElevation,
			).associateWith { target(leftWall, wallMaterial) }
		}

		if (floor != Material.None) {
			structure += generateDirectionalTube(
				orthogonal,
				width,
				1,
				-center,
				-1,
			).associateWith { target(floor, floorMaterial) }
		}

		val transformed =
			when {
				pavement != Material.None -> structure.moveY(-1)
				else -> structure
			}

		return transformed
	}

	private fun target(target: Material, material: Block) =
		when (target) {
			Material.Solid -> TargetState.Solid(replaceableSolids)
			Material.Block -> TargetState.Block(material)
			else -> throw IllegalStateException("Invalid material")
		}
}