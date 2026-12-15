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

import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.comparable.enumSetting
import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.context.SafeContext
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.builder.text
import com.lambda.graphics.mc.renderer.TickedRenderer.Companion.tickedRenderer
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.KeyCode
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.hit.HitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import net.minecraft.util.math.Vec3d
import java.awt.Color
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

object MeasuringTape : Module(
	name = "MeasuringTape",
	description = "Select two blocks to measure the distance between them",
	tag = ModuleTag.RENDER
) {
	private enum class Mode {
		Line,
		Legs
	}

	private val mode by enumSetting("Mode", Mode.Line, "Line: straight tape. Legs: along X, then Y, then Z")
	private val reach by intSetting("Reach", 64, 5..256, 1, "How far away a block can be selected", " blocks")
	private val inclusive by boolSetting("Inclusive", true, "Counts both end blocks in the per-axis numbers")
	private val maxBlocks by intSetting("Max Blocks", 256, 16..1024, 16, "Maximum amount of boxes to render")
	private val depthTest by boolSetting("Depth Test", true, "Hides the tape behind terrain")

	private val stripeA by colorSetting("Stripe A", Color(255, 255, 255, 70))
	private val stripeB by colorSetting("Stripe B", Color(0, 0, 0, 70))
	private val drawEdges by boolSetting("Edges", true, "Outlines every box so the dark stripes stay visible")
	private val edgeColor by colorSetting("Edge Color", Color(255, 255, 255, 160)) { drawEdges }

	private val label by boolSetting("Label", true, "Shows the measurement above the end block")
	private val labelSize by floatSetting("Label Size", 0.5f, 0.1f..2f, 0.05f) { label }
	private val chatResult by boolSetting("Chat Result", true, "Prints the measurement in chat when the second point is set")

	@Suppress("unused")
	private val selectBind by bindSetting("Select", Bind(KeyCode.G.code, 0), "Marks the block you are looking at")
		.onPress { select() }

	private var first: BlockPos? = null
	private var second: BlockPos? = null

	private data class PathKey(val from: BlockPos, val to: BlockPos, val mode: Mode, val max: Int)

	private var cachedKey: PathKey? = null
	private var cachedPath: List<BlockPos> = emptyList()

	init {
		onDisable {
			first = null
			second = null
		}

		tickedRenderer("MeasuringTape Ticked Renderer", { depthTest }) {
			runSafe {
				val from = first ?: return@runSafe
				val to = second ?: lookedAtBlock() ?: from

				path(from, to).forEachIndexed { index, pos ->
					// Slightly larger than the block to avoid z-fighting with its faces
					box(Box(pos).expand(0.002)) {
						colors(if (index % 2 == 0) stripeA else stripeB, edgeColor)
						if (!drawEdges) hideOutline()
					}
				}

				if (label) text(describe(from, to), Vec3d.ofCenter(to).add(0.0, 1.0, 0.0), labelSize)
			}
		}
	}

	private fun SafeContext.select() {
		val target = lookedAtBlock() ?: return
		val from = first

		if (from == null || second != null) {
			first = target
			second = null
			info("Point A: ${target.toShortString()}")
			return
		}

		second = target
		if (chatResult) info(describe(from, target))
	}

	private fun SafeContext.lookedAtBlock(): BlockPos? {
		val hit = player.raycast(reach.toDouble(), 1f, false) as? BlockHitResult ?: return null
		if (hit.type != HitResult.Type.BLOCK) return null
		return hit.blockPos.toImmutable()
	}

	private fun describe(from: BlockPos, to: BlockPos): String {
		val dx = to.x - from.x
		val dy = to.y - from.y
		val dz = to.z - from.z
		val extra = if (inclusive) 1 else 0
		val straight = sqrt((dx * dx + dy * dy + dz * dz).toDouble())

		return "X ${abs(dx) + extra}  Y ${abs(dy) + extra}  Z ${abs(dz) + extra}  |  ${"%.2f".format(straight)}"
	}

	private fun path(from: BlockPos, to: BlockPos): List<BlockPos> {
		val key = PathKey(from, to, mode, maxBlocks)
		if (key != cachedKey) {
			cachedKey = key
			cachedPath = when (mode) {
				Mode.Line -> straightPath(from, to)
				Mode.Legs -> axisPath(from, to)
			}.take(maxBlocks)
		}
		return cachedPath
	}

	private fun straightPath(from: BlockPos, to: BlockPos): List<BlockPos> {
		val dx = to.x - from.x
		val dy = to.y - from.y
		val dz = to.z - from.z
		val steps = maxOf(abs(dx), abs(dy), abs(dz))
		if (steps == 0) return listOf(from)

		return (0..steps).map { step ->
			val progress = step.toDouble() / steps
			BlockPos(
				from.x + (dx * progress).roundToInt(),
				from.y + (dy * progress).roundToInt(),
				from.z + (dz * progress).roundToInt()
			)
		}
	}

	private fun axisPath(from: BlockPos, to: BlockPos): List<BlockPos> = buildList {
		var x = from.x
		var y = from.y
		var z = from.z
		add(BlockPos(x, y, z))

		while (x != to.x) { x += (to.x - x).sign; add(BlockPos(x, y, z)) }
		while (y != to.y) { y += (to.y - y).sign; add(BlockPos(x, y, z)) }
		while (z != to.z) { z += (to.z - z).sign; add(BlockPos(x, y, z)) }
	}
}
