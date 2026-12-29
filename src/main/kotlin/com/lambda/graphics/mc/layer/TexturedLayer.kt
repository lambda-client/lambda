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

package com.lambda.graphics.mc.layer

import com.mojang.blaze3d.systems.RenderPass
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuTextureView

data class TextureKey(
	val textureView: GpuTextureView,
	val useNearestFilter: Boolean = false
)

abstract class TexturedLayer<V : Any>(name: String, order: Int) : RenderLayer<V, TextureKey>(name, order) {
	override fun bind(pass: RenderPass, key: TextureKey): Boolean {
		val filter = if (key.useNearestFilter) FilterMode.NEAREST else FilterMode.LINEAR
		pass.bindTexture("Sampler0", key.textureView, RenderSystem.getSamplerCache().get(filter))
		return true
	}
}
