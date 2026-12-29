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

package com.lambda.gui.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lambda.Lambda.mc
import com.lambda.gui.core.LocalRedraw
import com.lambda.gui.render.GameCanvases
import com.lambda.gui.render.GameCanvases.drawCanvas
import com.lambda.gui.render.ItemAtlas
import com.lambda.gui.render.ItemAtlas.drawItem
import com.lambda.util.stream
import net.minecraft.client.gui.DrawContext
import net.minecraft.client.render.entity.EntityRenderer
import net.minecraft.client.render.entity.state.EntityRenderState
import net.minecraft.client.render.entity.state.LivingEntityRenderState
import net.minecraft.entity.LivingEntity
import net.minecraft.item.ItemStack
import org.jetbrains.skia.Image
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.roundToInt

internal const val ENTITY_MODEL_SIZE = 30f / 70f
internal const val ENTITY_MODEL_OFFSET = 0.0625f
private const val ENTITY_MODEL_BLEED = 0.5f
private const val ENTITY_MODEL_LIGHT = 15728880

@Composable
fun rememberTexture(path: String): ImageBitmap =
	remember(path) {
		path.stream
			.use { Image.makeFromEncoded(it.readAllBytes()) }
			.toComposeImageBitmap()
	}

@Composable
fun ItemIcon(stack: ItemStack, size: Dp, modifier: Modifier = Modifier, snapped: Boolean = true, damageBar: Boolean = true) {
	val slot = remember { ItemAtlas.Slot() }
	val redraw = LocalRedraw.current
	val density = LocalDensity.current
	val pixels =
		with(density) {
			if (snapped) ItemAtlas.ITEM * (size.toPx() / ItemAtlas.ITEM).roundToInt().coerceAtLeast(1)
			else size.roundToPx().coerceAtLeast(1)
		}
	SideEffect {
		slot.stack = stack
		slot.size = pixels
		slot.damageBar = damageBar
		slot.onImport = redraw
	}
	DisposableEffect(slot) {
		ItemAtlas.add(slot)
		onDispose { ItemAtlas.remove(slot) }
	}
	Spacer(modifier.size(with(density) { pixels.toDp() }).drawBehind { drawItem(slot) })
}

@Composable
fun GameCanvas(
	width: Dp,
	height: Dp,
	modifier: Modifier = Modifier,
	key: Any? = null,
	animated: Boolean = false,
	bleed: Dp = 0.dp,
	draw: DrawContext.(width: Int, height: Int) -> Unit
) {
	val canvas = remember { GameCanvases.Canvas() }
	val redraw = LocalRedraw.current
	val unitsWide = (width + (bleed * 2)).value.roundToInt().coerceAtLeast(1)
	val unitsHigh = (height + (bleed * 2)).value.roundToInt().coerceAtLeast(1)
	val bleedPixels = with(LocalDensity.current) { bleed.toPx() }
	SideEffect {
		canvas.width = unitsWide
		canvas.height = unitsHigh
		canvas.animated = animated
		canvas.onImport = redraw
		canvas.draw = { draw(unitsWide, unitsHigh) }
	}
	DisposableEffect(canvas) {
		GameCanvases.add(canvas)
		onDispose { GameCanvases.remove(canvas) }
	}
	DisposableEffect(key) {
		canvas.invalidate()
		onDispose {}
	}
	Spacer(modifier.size(width, height).drawBehind { drawCanvas(canvas, bleedPixels) })
}

@Composable
fun EntityModel(
	entity: LivingEntity,
	width: Dp,
	height: Dp,
	modifier: Modifier = Modifier,
	clipped: Boolean = true,
	headRotation: Boolean = false
) {
	val bleed =
		if (clipped) 0.dp
		else height * ENTITY_MODEL_BLEED
	GameCanvas(width, height, modifier, animated = true, bleed = bleed) { unitsWide, unitsHigh ->
		val state = entityState(entity, headRotation)
		val size = (unitsHigh - (bleed.value * 2)) * ENTITY_MODEL_SIZE
		addEntity(
			state,
			size,
			Vector3f(0f, (state.height * 0.5f) + ENTITY_MODEL_OFFSET, 0f),
			Quaternionf().rotateZ(PI.toFloat()),
			Quaternionf(),
			0,
			0,
			unitsWide,
			unitsHigh
		)
	}
}

@Suppress("UNCHECKED_CAST")
private fun entityState(
	entity: LivingEntity,
	headRotation: Boolean
): EntityRenderState {
	val renderer = mc.entityRenderDispatcher.getRenderer(entity) as EntityRenderer<LivingEntity, EntityRenderState>
	val state = renderer.getAndUpdateRenderState(entity, mc.gameRenderer.camera.lastTickProgress)
	state.light = ENTITY_MODEL_LIGHT
	state.shadowPieces.clear()
	state.outlineColor = 0
	if (state is LivingEntityRenderState) {
		state.bodyYaw = 180f
		if (!headRotation) {
			state.relativeHeadYaw = 0f
			state.pitch = 0f
		}
		state.width /= state.baseScale
		state.height /= state.baseScale
		state.baseScale = 1f
	}
	return state
}
