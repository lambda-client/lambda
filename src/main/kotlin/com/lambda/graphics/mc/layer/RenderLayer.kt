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

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.systems.RenderPass
import net.minecraft.client.render.BufferBuilder

abstract class RenderLayer<V : Any, K : Any>(val name: String, val order: Int) {
	abstract val pipeline: RenderPipeline
	open val outlinePipeline: RenderPipeline get() = pipeline

	abstract fun write(builder: BufferBuilder, vertices: List<V>)

	open fun prepare() {}

	open fun bind(pass: RenderPass, key: K) = true

	@Suppress("UNCHECKED_CAST")
	internal fun writeAll(builder: BufferBuilder, vertices: List<Any>) = write(builder, vertices as List<V>)

	@Suppress("UNCHECKED_CAST")
	internal fun bindAny(pass: RenderPass, key: Any) = bind(pass, key as K)
}
