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

package com.lambda.graphics.mc

import com.lambda.config.blocks.LineConfig
import com.lambda.graphics.util.DirectionMask
import net.minecraft.util.math.Direction
import java.awt.Color

class BoxBuilder(lineConfig: LineConfig?) {
    var outlineSides: Int = DirectionMask.ALL
    var fillSides: Int = DirectionMask.ALL

    var outlineMode: DirectionMask.OutlineMode = DirectionMask.OutlineMode.And
    var lineWidth = lineConfig?.width ?: -0.0005f

    var fillBottomNorthWest: Color = lineConfig?.color ?: Color.WHITE
    var fillBottomNorthEast: Color = lineConfig?.color ?: Color.WHITE
    var fillBottomSouthWest: Color = lineConfig?.color ?: Color.WHITE
    var fillBottomSouthEast: Color = lineConfig?.color ?: Color.WHITE

    var fillTopNorthWest: Color = lineConfig?.color ?: Color.WHITE
    var fillTopNorthEast: Color = lineConfig?.color ?: Color.WHITE
    var fillTopSouthWest: Color = lineConfig?.color ?: Color.WHITE
    var fillTopSouthEast: Color = lineConfig?.color ?: Color.WHITE

    var lineColor: Color = lineConfig?.color ?: Color.WHITE

    @RenderDsl
    fun allColors(color: Color) {
        outlineColor(color)
        fillColor(color)
    }

    @RenderDsl
    fun colors(fill: Color, outline: Color) {
        fillColor(fill)
        outlineColor(outline)
    }

    @RenderDsl
    fun fillColor(color: Color) {
        fillBottomNorthWest = color
        fillBottomNorthEast = color
        fillBottomSouthWest = color
        fillBottomSouthEast = color
        fillTopNorthWest = color
        fillTopNorthEast = color
        fillTopSouthWest = color
        fillTopSouthEast = color
    }

    @RenderDsl
    fun outlineColor(color: Color) {
        lineColor = color
    }

    @RenderDsl
    fun fillGradientY(bottom: Color, top: Color) {
        fillBottomNorthWest = bottom
        fillBottomNorthEast = bottom
        fillBottomSouthWest = bottom
        fillBottomSouthEast = bottom
        fillTopNorthWest = top
        fillTopNorthEast = top
        fillTopSouthWest = top
        fillTopSouthEast = top
    }

    @RenderDsl
    fun fillGradientX(west: Color, east: Color) {
        fillBottomNorthWest = west
        fillBottomSouthWest = west
        fillTopNorthWest = west
        fillTopSouthWest = west
        fillBottomNorthEast = east
        fillBottomSouthEast = east
        fillTopNorthEast = east
        fillTopSouthEast = east
    }

    @RenderDsl
    fun fillGradientZ(north: Color, south: Color) {
        fillBottomNorthWest = north
        fillBottomNorthEast = north
        fillTopNorthWest = north
        fillTopNorthEast = north
        fillBottomSouthWest = south
        fillBottomSouthEast = south
        fillTopSouthWest = south
        fillTopSouthEast = south
    }

    @RenderDsl
    fun lineWidth(lineWidth: Float) {
        this.lineWidth = lineWidth
    }

    @RenderDsl
    fun showSides(vararg directions: Direction) {
        showFillSides(*directions)
        showOutlineSides(*directions)
    }

    @RenderDsl
    fun showSides(mask: Int) {
        showFillSides(mask)
        showOutlineSides(mask)
    }

    @RenderDsl
    fun hideSides(vararg directions: Direction) {
        hideFillSides(*directions)
        hideOutlineSides(*directions)
    }

    @RenderDsl
    fun hideSides(mask: Int) {
        hideFillSides(mask)
        hideOutlineSides(mask)
    }

    @RenderDsl
    fun hideOutline() {
        outlineSides = DirectionMask.NONE
    }

    @RenderDsl
    fun hideFill() {
        fillSides = DirectionMask.NONE
    }

    @RenderDsl
    fun outlineOnly() {
        outlineSides = DirectionMask.ALL
        fillSides = DirectionMask.NONE
    }

    @RenderDsl
    fun fillOnly() {
        outlineSides = DirectionMask.NONE
        fillSides = DirectionMask.ALL
    }

    @RenderDsl
    fun showFillSides(vararg directions: Direction) {
        directions.forEach { fillSides = fillSides or DirectionMask.run { it.mask } }
    }

    @RenderDsl
    fun showFillSides(mask: Int) {
        fillSides = fillSides or mask
    }

    @RenderDsl
    fun hideFillSides(vararg directions: Direction) {
        directions.forEach { fillSides = fillSides and DirectionMask.run { it.mask }.inv() }
    }

    @RenderDsl
    fun hideFillSides(mask: Int) {
        fillSides = fillSides and mask.inv()
    }

    @RenderDsl
    fun showOutlineSides(vararg directions: Direction) {
        directions.forEach { outlineSides = outlineSides or DirectionMask.run { it.mask } }
    }

    @RenderDsl
    fun showOutlineSides(mask: Int) {
        outlineSides = outlineSides or mask
    }

    @RenderDsl
    fun hideOutlineSides(vararg directions: Direction) {
        directions.forEach { outlineSides = outlineSides and DirectionMask.run { it.mask }.inv() }
    }

    @RenderDsl
    fun hideOutlineSides(mask: Int) {
        outlineSides = outlineSides and mask.inv()
    }

    @RenderDsl
    fun outlineMode(outlineMode: DirectionMask.OutlineMode) {
        this.outlineMode = outlineMode
    }
}