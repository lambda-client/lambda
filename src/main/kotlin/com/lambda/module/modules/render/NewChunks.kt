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

package com.lambda.module.modules.render

import com.lambda.config.Group
import com.lambda.config.blocks.WorldLineSettings
import com.lambda.config.entries.onValueChange
import com.lambda.config.forEachSetting
import com.lambda.config.hide
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.doubleSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.config.withEdits
import com.lambda.context.SafeContext
import com.lambda.event.events.WorldEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.event.listener.UnsafeListener.Companion.listenUnsafe
import com.lambda.graphics.mc.builder.filledQuad
import com.lambda.graphics.mc.builder.polyline
import com.lambda.graphics.mc.renderer.ManualUploadRenderer.Companion.manualUploadRenderer
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.util.BlockUtils.blockState
import com.lambda.util.math.setAlpha
import com.lambda.util.world.WorldUtils.forEachLoadedChunk
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap
import net.minecraft.block.Block
import net.minecraft.block.BlockState
import net.minecraft.block.Blocks
import net.minecraft.fluid.FluidState
import net.minecraft.registry.RegistryKey
import net.minecraft.util.collection.PaletteStorage
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.ChunkPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import net.minecraft.world.World
import net.minecraft.world.biome.BiomeKeys
import net.minecraft.world.chunk.ArrayPalette
import net.minecraft.world.chunk.BiMapPalette
import net.minecraft.world.chunk.PalettedContainer
import net.minecraft.world.chunk.WorldChunk
import java.awt.Color

@Suppress("unused")
object NewChunks : Module(
	name = "NewChunks",
	description = "Adds renders to chunks to show their creation times",
	tag = ModuleTag.RENDER
) {
	private const val PALETTE_GROUP = "Palette"
	private const val LIQUID_GROUP = "Liquid"
	private const val GENERATION_GROUP = "Generation"
	private const val RENDER_GROUP = "Render"

	@Group(PALETTE_GROUP) private val paletteNew by boolSetting("Palette New", true, "Chunks the server generated right before sending them, found through uncompacted palettes").onValueChange(::rebuild)
	@Group(PALETTE_GROUP) private val paletteNewColor by colorSetting("Palette New Color", Color(255, 0, 0)) { paletteNew }.onValueChange(::rebuild)
	@Group(PALETTE_GROUP) private val paletteOld by boolSetting("Palette Old", false, "Chunks the server loaded from disk").onValueChange(::rebuild)
	@Group(PALETTE_GROUP) private val paletteOldColor by colorSetting("Palette Old Color", Color(0, 255, 0)) { paletteOld }.onValueChange(::rebuild)
	@Group(PALETTE_GROUP) private val versionUpgraded by boolSetting("Version Upgraded", true, "Counts chunks the server upgraded from an older version, like 1.12, as new")
	@Group(PALETTE_GROUP) private val paletteScale by doubleSetting("Palette Scale", 1.0, 0.05..1.0, 0.05, "How much of the chunk the palette square covers") { paletteNew || paletteOld }.onValueChange(::rebuild)

	@Group(LIQUID_GROUP) private val liquidNew by boolSetting("Liquid New", true, "Chunks where liquids started flowing after they loaded").onValueChange(::rebuild)
	@Group(LIQUID_GROUP) private val liquidNewColor by colorSetting("Liquid New Color", Color(255, 128, 0)) { liquidNew }.onValueChange(::rebuild)
	@Group(LIQUID_GROUP) private val liquidOld by boolSetting("Liquid Old", true, "Chunks where liquids had already flowed when they loaded").onValueChange(::rebuild)
	@Group(LIQUID_GROUP) private val liquidOldColor by colorSetting("Liquid Old Color", Color(0, 255, 255)) { liquidOld }.onValueChange(::rebuild)
	@Group(LIQUID_GROUP) private val liquidScale by doubleSetting("Liquid Scale", 0.6, 0.05..1.0, 0.05, "How much of the chunk the liquid square covers") { liquidNew || liquidOld }.onValueChange(::rebuild)

	@Group(GENERATION_GROUP) private val oldGeneration by boolSetting("Old Generation", true, "Chunks generated in old versions like 1.12, found through missing modern blocks and biomes").onValueChange(::rebuild)
	@Group(GENERATION_GROUP) private val oldGenerationColor by colorSetting("Old Generation Color", Color(255, 255, 0)) { oldGeneration }.onValueChange(::rebuild)
	@Group(GENERATION_GROUP) private val modernGeneration by boolSetting("Modern Generation", false, "Chunks generated in modern versions").onValueChange(::rebuild)
	@Group(GENERATION_GROUP) private val modernGenerationColor by colorSetting("Modern Generation Color", Color(0, 0, 255)) { modernGeneration }.onValueChange(::rebuild)
	@Group(GENERATION_GROUP) private val generationScale by doubleSetting("Generation Scale", 0.25, 0.05..1.0, 0.05, "How much of the chunk the generation square covers") { oldGeneration || modernGeneration }.onValueChange(::rebuild)

	@Group(RENDER_GROUP) private val limit by intSetting("Limit", 4000, 100..20000, 100, "How many chunk renders to keep. The farthest are removed first").onValueChange(::rebuild)
	@Group(RENDER_GROUP) private val yLevel by intSetting("Y Level", -64, -64..320, 1).onValueChange(::rebuild)
	@Group(RENDER_GROUP) private val fill by boolSetting("Fill", true).onValueChange(::rebuild)
	@Group(RENDER_GROUP) private val fillAlpha by doubleSetting("Fill Alpha", 0.2, 0.0..1.0, 0.01) { fill }.onValueChange(::rebuild)
	@Group(RENDER_GROUP) private val outline by boolSetting("Outline", true).onValueChange(::rebuild)
	@Group(RENDER_GROUP) private val worldLineConfig by configBlock(WorldLineSettings(this))
		.withEdits {
			hide(::color)
			forEachSetting {
				visibility { old -> { old() && outline } }
				onValueChange(::rebuild)
			}
		}
	@Group(RENDER_GROUP) private val depthTest by boolSetting("Depth Test", false, "Hides renders behind terrain")

	private const val LIQUID_SCANNED = 1 shl 6
	private const val NEW_SECTION_THRESHOLD = 3
	private const val GENERATION_MIN_Y = 5
	private const val MAX_TRACKED = 1 shl 17
	private const val UPGRADED_MIN_Y = 1

	private val LIQUID_DIRECTIONS =
		listOf(
			Direction.EAST,
			Direction.NORTH,
			Direction.WEST,
			Direction.SOUTH,
			Direction.UP
		)
	private val LIQUID_BLOCKS =
		setOf(
			Blocks.WATER,
			Blocks.LAVA
		)
	private val MODERN_OVERWORLD_BLOCKS =
		setOf(
			Blocks.COPPER_ORE,
			Blocks.DEEPSLATE_COPPER_ORE,
			Blocks.AMETHYST_BLOCK,
			Blocks.SMOOTH_BASALT,
			Blocks.TUFF,
			Blocks.KELP,
			Blocks.KELP_PLANT,
			Blocks.POINTED_DRIPSTONE,
			Blocks.DRIPSTONE_BLOCK,
			Blocks.DEEPSLATE,
			Blocks.AZALEA,
			Blocks.BIG_DRIPLEAF,
			Blocks.BIG_DRIPLEAF_STEM,
			Blocks.SMALL_DRIPLEAF,
			Blocks.MOSS_BLOCK,
			Blocks.CAVE_VINES,
			Blocks.CAVE_VINES_PLANT
		)
	private val MODERN_NETHER_BLOCKS =
		setOf(
			Blocks.ANCIENT_DEBRIS,
			Blocks.BLACKSTONE,
			Blocks.BASALT,
			Blocks.CRIMSON_NYLIUM,
			Blocks.WARPED_NYLIUM,
			Blocks.NETHER_GOLD_ORE,
			Blocks.IRON_CHAIN
		)

	private val PALETTE_MASK = ChunkType.PaletteNew.mask or ChunkType.PaletteOld.mask
	private val LIQUID_MASK = ChunkType.LiquidNew.mask or ChunkType.LiquidOld.mask
	private val GENERATION_MASK = ChunkType.OldGeneration.mask or ChunkType.ModernGeneration.mask

	private val chunks = Long2IntLinkedOpenHashMap()
	private var dimension: RegistryKey<World>? = null

	private val renderer =
		manualUploadRenderer<Long>(
			"NewChunks Manual Upload Renderer",
			depthTest = { depthTest },
			limit = { limit },
			onCull = { chunks.remove(it) }
		)

	init {
		listen<WorldEvent.ChunkEvent.Load> { event ->
			val chunk = event.chunk
			val pos = chunk.pos.toLong()
			val before = flags().get(pos)
			scanPalette(chunk)
			val isNew = (chunks.get(pos) and ChunkType.PaletteNew.mask) != 0
			if (!isNew || versionUpgraded) scanGeneration(chunk)
			if (!isNew) scanLiquids(chunk)
			if (chunks.get(pos) != before) refresh(pos)
		}

		listen<WorldEvent.BlockUpdate.Server> { event ->
			val fluid = event.newState.fluidState
			if (fluid.isEmpty || fluid.isStill) return@listen
			val pos = event.pos
			val flags = flags()
			val chunkPos = ChunkPos.toLong(pos)
			val chunkFlags = flags.get(chunkPos)
			if ((chunkFlags and (LIQUID_MASK or ChunkType.PaletteNew.mask)) != 0) return@listen
			if ((chunkFlags and ChunkType.OldGeneration.mask) != 0 && pos.y < UPGRADED_MIN_Y) return@listen
			if (LIQUID_DIRECTIONS.none { blockState(pos.offset(it)).fluidState.isStill }) return@listen
			flags.mark(chunkPos, ChunkType.LiquidNew.mask)
			refresh(chunkPos)
		}

		listenUnsafe<WorldEvent.Leave> { clear() }

		listenUnsafe<WorldEvent.Join> { clear() }

		listen<WorldEvent.Respawn> { flags() }

		onEnable {
			world.forEachLoadedChunk { chunk ->
				scanGeneration(chunk)
				refresh(chunk.pos.toLong())
			}
		}

		onDisableUnsafe { clear() }
	}

	private fun refresh(pos: Long) {
		val types = shownTypes(pos)
		if (types.isEmpty()) {
			renderer.remove(pos)
			return
		}

		val origin = Vec3d(ChunkPos.getPackedX(pos) * 16.0, yLevel.toDouble(), ChunkPos.getPackedZ(pos) * 16.0)
		renderer.upload(pos, origin) {
			types.forEach { type ->
				val color = type.color()
				val near = 8.0 * (1.0 - type.scale())
				val far = 16.0 - near
				val corner1 = origin.add(near, 0.0, near)
				val corner2 = origin.add(far, 0.0, near)
				val corner3 = origin.add(far, 0.0, far)
				val corner4 = origin.add(near, 0.0, far)
				if (fill) filledQuad(corner1, corner2, corner3, corner4, color.setAlpha(fillAlpha))
				if (outline) polyline(listOf(corner1, corner2, corner3, corner4, corner1), color, worldLineConfig.width)
			}
		}
	}

	private fun shownTypes(pos: Long): List<ChunkType> {
		val chunkFlags = chunks.get(pos)
		return ChunkType.entries.filter { it.shown() && (chunkFlags and it.mask) != 0 }
	}

	private fun rebuild(ctx: SafeContext, from: Any? = null, to: Any? = null) {
		renderer.clear()
		val camera = ctx.mc.gameRenderer.camera.pos
		val cameraX = (camera.x / 16.0) - 0.5
		val cameraZ = (camera.z / 16.0) - 0.5
		chunks.keys.toLongArray()
			.filter { shownTypes(it).isNotEmpty() }
			.sortedBy {
				val offsetX = ChunkPos.getPackedX(it) - cameraX
				val offsetZ = ChunkPos.getPackedZ(it) - cameraZ
				(offsetX * offsetX) + (offsetZ * offsetZ)
			}
			.take(limit)
			.forEach(::refresh)
	}

	private fun clear() {
		chunks.clear()
		renderer.clear()
	}

	private fun SafeContext.flags(): Long2IntLinkedOpenHashMap {
		if (world.registryKey != dimension) {
			clear()
			dimension = world.registryKey
		}
		return chunks
	}

	private fun Long2IntLinkedOpenHashMap.mark(pos: Long, mask: Int) {
		put(pos, get(pos) or mask)
		if (size <= MAX_TRACKED) return
		val oldest = firstLongKey()
		remove(oldest)
		renderer.remove(oldest)
	}

	private fun SafeContext.scanPalette(chunk: WorldChunk) {
		val flags = flags()
		val pos = chunk.pos.toLong()
		if ((flags.get(pos) and PALETTE_MASK) != 0) return

		val isNew =
			when (world.registryKey) {
				World.OVERWORLD ->
					if (versionUpgraded) chunk.hasNewBlockPalette()
					else when (chunk.biomePalette(true)) {
						BiomePalette.NoPlains -> false
						BiomePalette.PlainsInPalette -> true
						BiomePalette.PlainsPresent -> chunk.hasNewBlockPalette()
					}
				World.NETHER ->
					if (versionUpgraded) chunk.hasNewBlockPalette()
					else chunk.biomePalette(false) == BiomePalette.PlainsInPalette
				World.END -> chunk.biomePalette(false) == BiomePalette.PlainsInPalette
				else -> return
			}
		val type =
			if (isNew) ChunkType.PaletteNew
			else ChunkType.PaletteOld
		flags.mark(pos, type.mask)
	}

	private fun WorldChunk.hasNewBlockPalette() =
		sectionArray.asSequence()
			.filter { section ->
				val data = section.blockStateContainer.data
				when (val palette = data.palette()) {
					is ArrayPalette<*> -> data.storage().isOutOfOrder(palette.size)
					is BiMapPalette<*> -> palette.size > data.storage().presentIds().size
					else -> false
				}
			}
			.take(NEW_SECTION_THRESHOLD)
			.count() == NEW_SECTION_THRESHOLD

	private fun PaletteStorage.isOutOfOrder(paletteSize: Int): Boolean {
		var expected = 0
		var outOfOrder = false
		forEach { id ->
			if (outOfOrder || expected == paletteSize || id < expected) return@forEach
			if (id == expected) expected++
			else outOfOrder = true
		}
		return outOfOrder
	}

	private fun PaletteStorage.presentIds() =
		IntOpenHashSet().also { ids -> forEach { ids.add(it) } }

	private fun WorldChunk.biomePalette(checkData: Boolean): BiomePalette {
		val container = sectionArray.firstOrNull()?.biomeContainer as? PalettedContainer ?: return BiomePalette.NoPlains
		val data = container.data
		val palette = data.palette()
		if (!palette.hasAny { it.matchesKey(BiomeKeys.PLAINS) }) return BiomePalette.NoPlains
		if (!checkData) return BiomePalette.PlainsInPalette
		if (palette.size == 1) return BiomePalette.PlainsPresent

		val plainsPresent = data.storage().presentIds().any { palette.get(it).matchesKey(BiomeKeys.PLAINS) }
		return if (plainsPresent) BiomePalette.PlainsPresent else BiomePalette.PlainsInPalette
	}

	private fun SafeContext.scanLiquids(chunk: WorldChunk) {
		val flags = flags()
		val pos = chunk.pos.toLong()
		val chunkFlags = flags.get(pos)
		if ((chunkFlags and LIQUID_SCANNED) != 0) return
		flags.mark(pos, LIQUID_SCANNED)
		if ((chunkFlags and LIQUID_MASK) != 0) return

		val minY =
			if ((chunkFlags and ChunkType.OldGeneration.mask) != 0) maxOf(UPGRADED_MIN_Y, chunk.bottomY)
			else chunk.bottomY
		val flowed =
			chunk.anyBlock(minY, LIQUID_BLOCKS) { state, x, y, z ->
				val fluid = state.fluidState
				fluid.isFlowing &&
						(fluid.level < 2 || (1..5).all { chunk.getFluidState(x, y + it, z).isFlowing })
			}
		if (flowed) flags.mark(pos, ChunkType.LiquidOld.mask)
	}

	private val FluidState.isFlowing get() = !isEmpty && !isStill

	private fun SafeContext.scanGeneration(chunk: WorldChunk) {
		val flags = flags()
		val pos = chunk.pos.toLong()
		if ((flags.get(pos) and GENERATION_MASK) != 0) return

		val modern =
			when (world.registryKey) {
				World.OVERWORLD -> chunk.anyBlock(GENERATION_MIN_Y, MODERN_OVERWORLD_BLOCKS) { _, _, _, _ -> true }
				World.NETHER -> chunk.anyBlock(GENERATION_MIN_Y, MODERN_NETHER_BLOCKS) { _, _, _, _ -> true }
				World.END -> !world.getBiome(BlockPos(chunk.pos.startX + 8, 64, chunk.pos.startZ + 8)).matchesKey(BiomeKeys.THE_END)
				else -> return
			}
		val type =
			if (modern) ChunkType.ModernGeneration
			else ChunkType.OldGeneration
		flags.mark(pos, type.mask)
	}

	private fun WorldChunk.anyBlock(
		minY: Int,
		blocks: Set<Block>,
		predicate: (BlockState, Int, Int, Int) -> Boolean
	): Boolean {
		sectionArray.forEachIndexed { index, section ->
			val sectionY = bottomY + (index * 16)
			if (minY > sectionY + 15 || section.isEmpty || !section.hasAny { it.block in blocks }) return@forEachIndexed
			val startY = maxOf(minY - sectionY, 0)
			(0..15).forEach { x ->
				(0..15).forEach { z ->
					(startY..15).forEach { y ->
						val state = section.getBlockState(x, y, z)
						if (state.block in blocks && predicate(state, pos.startX + x, sectionY + y, pos.startZ + z)) return true
					}
				}
			}
		}
		return false
	}

	private enum class ChunkType(
		val scale: () -> Double,
		val shown: () -> Boolean,
		val color: () -> Color
	) {
		PaletteNew({ paletteScale }, { paletteNew }, { paletteNewColor }),
		PaletteOld({ paletteScale }, { paletteOld }, { paletteOldColor }),
		LiquidNew({ liquidScale }, { liquidNew }, { liquidNewColor }),
		LiquidOld({ liquidScale }, { liquidOld }, { liquidOldColor }),
		OldGeneration({ generationScale }, { oldGeneration }, { oldGenerationColor }),
		ModernGeneration({ generationScale }, { modernGeneration }, { modernGenerationColor });

		val mask = 1 shl ordinal
	}

	private enum class BiomePalette {
		NoPlains,
		PlainsInPalette,
		PlainsPresent
	}
}
