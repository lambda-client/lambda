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

package com.lambda.config.blocks

import androidx.compose.ui.unit.dp
import com.lambda.config.Config
import com.lambda.config.ConfigBlock
import com.lambda.config.settings.comparable.boolSetting
import com.lambda.config.settings.complex.colorSetting
import com.lambda.config.settings.numeric.floatSetting
import com.lambda.config.settings.numeric.intSetting
import com.lambda.gui.LambdaGui
import java.awt.Color

class WorldLineSettings(override val c: Config) : LineConfig, ConfigBlock {
    override val color by c.colorSetting("Color", Color.WHITE, "The color of the line")
    val distanceScaling by c.boolSetting("Distance Scaling", true, "Line width stays constant on screen regardless of distance")
    val worldWidthSetting by c.intSetting("Width", 5, 1..50, 1) { !distanceScaling }
    val screenWidthSetting by c.floatSetting("Screen Width", 0.5f, 0.025f..5f, 0.025f, "Line width in screen-space (stays constant size). 0.5 is one pixel at 1080p") { distanceScaling }

    override val width: Float
        get() =
            if (distanceScaling) -LambdaGui.screenFraction(screenWidthSetting.dp)
            else worldWidthSetting * 0.001f
}
