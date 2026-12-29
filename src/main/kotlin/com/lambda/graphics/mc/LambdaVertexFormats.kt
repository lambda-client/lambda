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

import com.mojang.blaze3d.vertex.VertexFormat
import com.mojang.blaze3d.vertex.VertexFormatElement

object LambdaVertexFormats {
    val NORMAL_FLOAT: VertexFormatElement = VertexFormatElement.register(
        30,
        0,
        VertexFormatElement.Type.FLOAT,
        VertexFormatElement.Usage.NORMAL,
        3
    )
    
    val LINE_WIDTH_FLOAT: VertexFormatElement = VertexFormatElement.register(
        29,
        0,
        VertexFormatElement.Type.FLOAT,
        VertexFormatElement.Usage.GENERIC,
        1
    )
    
    val ANCHOR_ELEMENT: VertexFormatElement = VertexFormatElement.register(
        20,
        0,
        VertexFormatElement.Type.FLOAT,
        VertexFormatElement.Usage.GENERIC,
        3
    )
    
    val BILLBOARD_DATA_ELEMENT: VertexFormatElement = VertexFormatElement.register(
        21,
        0,
        VertexFormatElement.Type.FLOAT,
        VertexFormatElement.Usage.GENERIC,
        2
    )
    
    val QUAD_CORNER_ELEMENTS: List<VertexFormatElement> = listOf(16, 17, 18).map { id ->
        VertexFormatElement.register(
            id,
            0,
            VertexFormatElement.Type.FLOAT,
            VertexFormatElement.Usage.GENERIC,
            3
        )
    }
    
    val POSITION_COLOR_QUAD: VertexFormat = VertexFormat.builder()
        .add("Position", VertexFormatElement.POSITION)
        .add("Color", VertexFormatElement.COLOR)
        .add("Next", QUAD_CORNER_ELEMENTS[0])
        .add("Opposite", QUAD_CORNER_ELEMENTS[1])
        .add("Previous", QUAD_CORNER_ELEMENTS[2])
        .build()
    
    val POSITION_COLOR_NORMAL_LINE_WIDTH: VertexFormat = VertexFormat.builder()
        .add("Position", VertexFormatElement.POSITION)
        .add("Color", VertexFormatElement.COLOR)
        .add("Normal", NORMAL_FLOAT)
        .add("LineWidth", LINE_WIDTH_FLOAT)
        .build()
    
    val SDF_STYLE_ELEMENT: VertexFormatElement = VertexFormatElement.register(
        23,
        0,
        VertexFormatElement.Type.FLOAT,
        VertexFormatElement.Usage.GENERIC,
        4
    )

    val POSITION_TEXTURE_COLOR_ANCHOR_SDF: VertexFormat = VertexFormat.builder()
        .add("Position", VertexFormatElement.POSITION)
        .add("UV0", VertexFormatElement.UV0)
        .add("Color", VertexFormatElement.COLOR)
        .add("Anchor", ANCHOR_ELEMENT)
        .add("BillboardData", BILLBOARD_DATA_ELEMENT)
        .add("SDFStyle", SDF_STYLE_ELEMENT)
        .build()

    val IMAGE_FORMAT: VertexFormat = VertexFormat.builder()
        .add("Position", VertexFormatElement.POSITION)
        .add("UV0", VertexFormatElement.UV0)
        .add("Color", VertexFormatElement.COLOR)
        .add("Anchor", ANCHOR_ELEMENT)
        .add("BillboardData", BILLBOARD_DATA_ELEMENT)
        .build()

    val MODEL_FORMAT: VertexFormat = VertexFormat.builder()
        .add("Position", VertexFormatElement.POSITION)
        .add("Color", VertexFormatElement.COLOR)
        .add("UV0", VertexFormatElement.UV0)
        .add("Normal", NORMAL_FLOAT)
        .build()

    val POSITION_H: VertexFormatElement = VertexFormatElement.register(
        19,
        0,
        VertexFormatElement.Type.FLOAT,
        VertexFormatElement.Usage.POSITION,
        4
    )

    val OUTLINE_ID_FORMAT: VertexFormat = VertexFormat.builder()
        .add("Position", POSITION_H)
        .add("UV0", VertexFormatElement.UV0)
        .add("Color", VertexFormatElement.COLOR)
        .build()

    @Synchronized
    fun element(
        type: VertexFormatElement.Type,
        usage: VertexFormatElement.Usage,
        count: Int,
        uvIndex: Int = 0
    ): VertexFormatElement {
        val id =
            checkNotNull((VertexFormatElement.MAX_COUNT - 1 downTo 0).firstOrNull { VertexFormatElement.byId(it) == null }) {
                "All ${VertexFormatElement.MAX_COUNT} vertex format element ids are taken"
            }
        return VertexFormatElement.register(id, uvIndex, type, usage, count)
    }

    private fun floats(count: Int) = element(VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.GENERIC, count)

    val DASH_ELEMENT = floats(4)
    val LINE_STYLE_ELEMENT = floats(4)
    val LINE_TANGENT_ELEMENT = floats(3)
    val TUBE_PROGRESS_ELEMENT = floats(4)
    val TUBE_MOTION_ELEMENT = floats(4)
    val TUBE_MOTION_END_ELEMENT = floats(3)
    val TUBE_DRIFT_ELEMENT = floats(3)
    val TUBE_DRIFT_END_ELEMENT = floats(3)

    private fun styledLine() = VertexFormat.builder()
        .add("Position", VertexFormatElement.POSITION)
        .add("Color", VertexFormatElement.COLOR)
        .add("Normal", NORMAL_FLOAT)
        .add("LineWidth", LINE_WIDTH_FLOAT)
        .add("Dash", DASH_ELEMENT)
        .add("Style", LINE_STYLE_ELEMENT)
        .add("Tangent", LINE_TANGENT_ELEMENT)

    val STYLED_LINE: VertexFormat = styledLine().build()

    val TUBE_LINE: VertexFormat = styledLine()
        .add("Progress", TUBE_PROGRESS_ELEMENT)
        .add("Motion", TUBE_MOTION_ELEMENT)
        .add("MotionEnd", TUBE_MOTION_END_ELEMENT)
        .add("Drift", TUBE_DRIFT_ELEMENT)
        .add("DriftEnd", TUBE_DRIFT_END_ELEMENT)
        .build()
}

