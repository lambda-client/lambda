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
import com.lambda.config.settings.complex.colorSetting
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.GpuBufferSlice
import java.awt.Color

@Suppress("unused")
object WorldColors : Module(
    name = "WorldColors",
    description = "Changes the color of the sky, clouds and fog",
    tag = ModuleTag.RENDER,
) {
	private val customSky by boolSetting("Custom Sky", true)
	private val skyColor by colorSetting("Sky Color", Color(255, 24, 75), "The color of your sky") { customSky }
	private val customFog by boolSetting("Custom Fog", true)
	private val fogColor by colorSetting("Fog Color", Color(255, 24, 75, 255), "The color of distance fog") { customFog }
	private val customClouds by boolSetting("Custom Clouds", false)
	private val cloudColor by colorSetting("Cloud Color", Color(255, 24, 75)) { customClouds }
	private val customWaterFog by boolSetting("Custom Water Fog", true)
	private val waterFogColor by colorSetting("Water Fog Color", Color(255, 24, 75, 255), "The color of your water fog") { customWaterFog }

	@JvmStatic val recolorsSky get() = customSky && isEnabled
	@JvmStatic val recolorsFog get() = customFog && isEnabled

	private const val ALPHA_MASK = 0xFF000000.toInt()
	private const val RGB_MASK = 0x00FFFFFF

	private var fogBuffer: GpuBuffer? = null
	private var skyFog: GpuBufferSlice? = null

	private val Color.opaque get() = rgb or ALPHA_MASK

	@JvmStatic
	fun skyColor() = skyColor.opaque

	@JvmStatic
	fun skyColor(base: Int) =
		if (recolorsSky) skyColor()
		else base

	@JvmStatic
	fun fogColor() = fogColor.opaque

	@JvmStatic
	fun setSkyFog(fogBuffer: GpuBuffer?, skyFog: GpuBufferSlice?) {
		this.fogBuffer = fogBuffer
		this.skyFog = skyFog
	}

	@JvmStatic
	fun skyFog(original: GpuBufferSlice) =
		skyFog?.takeIf { original.buffer() === fogBuffer } ?: original

	@JvmStatic
	fun cloudColor(base: Int) =
		if (customClouds && isEnabled) (base and ALPHA_MASK) or (cloudColor.rgb and RGB_MASK)
		else base

	@JvmStatic
	fun waterFogColor(base: Int) =
		if (customWaterFog && isEnabled) waterFogColor.opaque
		else base
}
