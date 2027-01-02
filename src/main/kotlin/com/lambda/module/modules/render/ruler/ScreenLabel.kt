package com.lambda.module.modules.render.ruler

import com.lambda.Lambda
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.minecraft.client.MinecraftClient
import net.minecraft.util.Identifier

object ScreenLabel {
    @Volatile
    var text: String? = null

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val OFFSET_BELOW_CROSSHAIR = 14

    fun register() {
        HudElementRegistry.addLast(Identifier.of(Lambda.MOD_ID, "ruler_label")) { context, _ ->
            val label = text ?: return@addLast
            val client = MinecraftClient.getInstance()
            if (client.options.hudHidden || client.currentScreen != null) return@addLast

            context.drawCenteredTextWithShadow(
                client.textRenderer,
                label,
                context.scaledWindowWidth / 2,
                context.scaledWindowHeight / 2 + OFFSET_BELOW_CROSSHAIR,
                WHITE,
            )
        }
    }
}
