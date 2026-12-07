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

package com.lambda.module.modules.debug

import com.lambda.Lambda.mc
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.event.events.TickEvent
import com.lambda.event.listener.SafeListener.Companion.listen
import com.lambda.graphics.mc.builder.SDFGlow
import com.lambda.graphics.mc.builder.SDFOutline
import com.lambda.graphics.mc.builder.SDFShadow
import com.lambda.graphics.mc.builder.SDFStyle
import com.lambda.graphics.mc.builder.box
import com.lambda.graphics.mc.builder.image
import com.lambda.graphics.mc.builder.line
import com.lambda.graphics.mc.builder.model
import com.lambda.graphics.mc.builder.text
import com.lambda.graphics.mc.renderer.ChunkedRenderer.Companion.chunkedRenderer
import com.lambda.graphics.mc.renderer.ImmediateRenderer.Companion.immediateRenderer
import com.lambda.graphics.mc.renderer.TickedRenderer.Companion.tickedRenderer
import com.lambda.graphics.outline.OutlineStyle
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.threading.runSafe
import com.lambda.util.extension.prevPos
import com.lambda.util.extension.tickDelta
import com.lambda.util.math.lerp
import com.lambda.util.world.toBlockPos
import net.minecraft.block.Blocks
import net.minecraft.registry.Registries
import net.minecraft.util.Identifier
import net.minecraft.util.math.Box
import net.minecraft.util.math.ChunkPos
import net.minecraft.util.math.Direction
import net.minecraft.util.math.Vec3d
import net.minecraft.util.math.random.Random
import org.joml.Quaternionf
import java.awt.Color

@Suppress("unused")
object ChunkedRendererTest : Module(
	name = "ChunkedRendererTest",
	description = "Test module for ChunkedRenderer",
	tag = ModuleTag.DEBUG,
) {
	var updated = false

	init {
		chunkedRenderer("ChunkedRendererTest", depthTest = { false }) { pos ->
			runSafe {
				if (updated) return@chunkedRenderer
				if (player.chunkPos != ChunkPos(pos.toBlockPos())) return@chunkedRenderer
				updated = true

				val startPos = lerp(mc.tickDelta, player.prevPos, player.pos)
				line(
					startPos,
					startPos.offset(Direction.EAST, 5.0),
					Color.BLUE,
					0.1f
				)
				text(
					"Test sdf font!",
					startPos.offset(Direction.EAST, 5.0),
					style = SDFStyle(
						outline = SDFOutline(),
						glow = SDFGlow(),
						shadow = SDFShadow()
					)
				)

				val imagePos = startPos.offset(Direction.NORTH, 3.0).add(0.0, 1.5, 0.0)
				image(
					texture = Identifier.ofVanilla("textures/item/diamond.png"),
					pos = imagePos,
					size = 0.8f,
					tint = Color.WHITE
				)

				image(
					texture = Identifier.ofVanilla("textures/item/netherite_sword.png"),
					pos = imagePos.offset(Direction.EAST, 2.0),
					size = 0.8f,
					tint = Color.WHITE
				)

				model(Blocks.STONE.defaultState, startPos.offset(Direction.WEST, 2.0).add(0.0, 1.0, 0.0))
			}
		}

		listen<TickEvent.Post> {
			updated = false
		}
	}
}

@Suppress("unused")
object TickedRendererTest : Module(
	name = "TickedRendererTest",
	description = "Test module for TickedRenderer",
	tag = ModuleTag.DEBUG,
) {
	private val throughWalls by boolSetting("Through Walls", true)

	private val tintedStates by lazy {
		Registries.BLOCK.map { it.defaultState }.filter { state ->
			mc.bakedModelManager.blockModels.getModel(state).getParts(Random.create()).any { part ->
				(Direction.entries + null).any { direction -> part.getQuads(direction).any { it.tintIndex != -1 } }
			}
		}
	}

	init {
		tickedRenderer("TickedRendererTest", depthTest = { !throughWalls }) {
			runSafe {
				val startPos = lerp(mc.tickDelta, player.prevPos, player.pos)
				line(
					startPos,
					startPos.offset(Direction.EAST, 5.0),
					Color.BLUE,
					0.1f
				)
				text(
					"Test sdf font!",
					startPos.offset(Direction.EAST, 5.0),
					style = SDFStyle(
						outline = SDFOutline(),
						glow = SDFGlow(),
						shadow = SDFShadow()
					)
				)

				val imagePos = startPos.offset(Direction.NORTH, 3.0).add(0.0, 1.5, 0.0)
				image(
					texture = Identifier.ofVanilla("textures/item/diamond.png"),
					pos = imagePos,
					size = 0.8f,
					tint = Color.WHITE
				)

				image(
					texture = Identifier.ofVanilla("textures/item/netherite_sword.png"),
					pos = imagePos.offset(Direction.EAST, 2.0),
					size = 0.8f,
					tint = Color.WHITE
				)

				model(Blocks.GOLD_BLOCK.defaultState, startPos.offset(Direction.WEST, 3.0).add(0.0, 1.0, 0.0))

				val tintedPos = startPos.offset(Direction.SOUTH, 3.0)
				tintedStates.forEachIndexed { index, state ->
					val pos = tintedPos.offset(Direction.EAST, index % 8 * 1.5).offset(Direction.SOUTH, index / 8 * 3.5)
					model(state, pos)
					model(state, pos.offset(Direction.SOUTH, 1.5), tinted = false)
					text(state.block.name.string, pos.add(0.5, 1.4, 0.5), size = 0.2f)
				}
			}
		}
	}
}

@Suppress("unused")
object ImmediateRendererTest : Module(
	name = "ImmediateRendererTest",
	description = "Test module for ImmediateRenderer",
	tag = ModuleTag.DEBUG,
) {
	private val throughWalls by boolSetting("Through Walls", true)

	init {
		immediateRenderer("ImmediateRendererTest", depthTest = { !throughWalls }) {
			runSafe {
				val startPos = lerp(mc.tickDelta, player.prevPos, player.pos)
				line(
					startPos,
					startPos.offset(Direction.EAST, 5.0),
					Color.BLUE,
					0.1f
				)
				text(
					"Test sdf font!",
					startPos.offset(Direction.EAST, 5.0),
					style = SDFStyle(
						outline = SDFOutline(),
						glow = SDFGlow(),
						shadow = SDFShadow()
					)
				)

				val imagePos = startPos.offset(Direction.NORTH, 3.0).add(0.0, 1.5, 0.0)
				image(
					texture = Identifier.ofVanilla("textures/item/diamond.png"),
					pos = imagePos,
					size = 0.8f,
					tint = Color.WHITE
				)

				image(
					texture = Identifier.ofVanilla("textures/item/netherite_sword.png"),
					pos = imagePos.offset(Direction.EAST, 2.0),
					size = 0.8f,
					tint = Color.WHITE
				)

				val time = System.currentTimeMillis() % 2000L / 2000f
				val rotation = Quaternionf().rotateY(time * Math.PI.toFloat() * 2f)

				model(
					Blocks.DIAMOND_BLOCK.defaultState,
					startPos.offset(Direction.WEST, 4.0).add(0.0, 1.0, 0.0),
					scale = Vec3d(0.7, 0.7, 0.7),
					rotation = rotation,
					centered = true
				)

				withOutline(OutlineStyle(Color.CYAN)) {
					box(Box(startPos.add(3.0, 1.0, 3.0), startPos.add(4.0, 2.0, 4.0))) {
						fillColor(Color(255, 255, 255, 60))
						hideOutline()
					}

					text(
						"Outlined Text in Immediate!",
						startPos.add(3.5, 2.5, 3.5),
						size = 0.4f,
						style = SDFStyle(color = Color.WHITE)
					)
				}
			}
		}
	}
}
