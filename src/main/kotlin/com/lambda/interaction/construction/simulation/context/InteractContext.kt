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

package com.lambda.interaction.construction.simulation.context

import com.lambda.context.Automated
import com.lambda.graphics.mc.RenderBuilder
import com.lambda.graphics.mc.builder.box
import com.lambda.interaction.construction.simulation.processing.PreProcessingInfo
import com.lambda.interaction.manager.managers.interacting.InteractRequest
import com.lambda.interaction.manager.managers.rotating.RotationRequest
import net.minecraft.block.BlockState
import net.minecraft.util.hit.BlockHitResult
import net.minecraft.util.math.BlockPos
import net.minecraft.util.math.Box
import java.awt.Color

data class InteractContext(
    override val hitResult: BlockHitResult,
    override val rotationRequest: RotationRequest,
    override var hotbarIndex: Int,
    override val blockPos: BlockPos,
    override var cachedState: BlockState,
    override val expectedState: BlockState,
    val preProcessingInfo: PreProcessingInfo,
    val sneak: Boolean,
    val forceSneak: Boolean,
    val currentDirIsValid: Boolean = false,
    private val automated: Automated
) : BuildContext(), Automated by automated {
    private val baseColor = Color(35, 188, 254, 50)
    private val sideColor = Color(35, 188, 254, 100)

    override val sorter get() = interactConfig.sorter

	val linkedPositions get() = preProcessingInfo.linkedSides.map { blockPos.offset(it) }

    override fun RenderBuilder.render() {
        val box = with(hitResult.pos) {
            Box(
                x - 0.05, y - 0.05, z - 0.05,
                x + 0.05, y + 0.05, z + 0.05,
            ).offset(hitResult.side.doubleVector.multiply(0.05))
        }
        box(box) {
            colors(baseColor, sideColor)
        }
    }

    fun requestDependencies(request: InteractRequest): Boolean {
        val validRotation = if (request.interactConfig.rotate) {
            (rotationRequest.submit(queueIfMismatchedStage = false).done || interactConfig.airPlace.isEnabled) && currentDirIsValid
        } else true
        return validRotation
    }

    override fun canUse() =
        (buildConfig.interactBlocks && !preProcessingInfo.placing) || (buildConfig.placeBlocks && preProcessingInfo.placing)
}
