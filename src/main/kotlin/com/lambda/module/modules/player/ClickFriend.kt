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

package com.lambda.module.modules.player

import com.lambda.config.settings.complex.Bind
import com.lambda.config.settings.complex.bindSetting
import com.lambda.context.SafeContext
import com.lambda.interaction.handler.handlers.FriendHandler
import com.lambda.interaction.handler.handlers.FriendHandler.befriend
import com.lambda.interaction.handler.handlers.FriendHandler.isFriend
import com.lambda.interaction.handler.handlers.FriendHandler.unfriend
import com.lambda.module.Module
import com.lambda.module.ModuleTag
import com.lambda.util.CommunicationUtils.info
import com.lambda.util.InputUtils.isSatisfied
import com.lambda.util.world.raycast.RayCastUtils.entityResult
import net.minecraft.client.network.OtherClientPlayerEntity
import org.lwjgl.glfw.GLFW

@Suppress("unused")
object ClickFriend : Module(
    name = "ClickFriend",
    description = "Add or remove friends with a single click",
    tag = ModuleTag.PLAYER,
    modulePriority = 100
) {
    private val friendBind: Bind by bindSetting("Friend Bind", Bind(0, 0, GLFW.GLFW_MOUSE_BUTTON_MIDDLE), "Bind to press to befriend a player")
        .onPress { if (yieldsTo(unfriendBind) && setFriend(true)) it.cancel() }
    private val unfriendBind: Bind by bindSetting("Unfriend Bind", Bind(0, 0, GLFW.GLFW_MOUSE_BUTTON_MIDDLE), "Bind to press to unfriend a player")
        .onPress { if (yieldsTo(friendBind) && setFriend(false)) it.cancel() }

    private fun yieldsTo(other: Bind) = friendBind == unfriendBind || !other.isSatisfied()

    private fun SafeContext.setFriend(friend: Boolean): Boolean {
        val target = mc.crosshairTarget?.entityResult?.entity as? OtherClientPlayerEntity
            ?: return false
        if (target.isFriend == friend) return false

        if (friend && target.befriend()) info(FriendHandler.befriendedText(target.name))
        else if (!friend && target.unfriend()) info(FriendHandler.unfriendedText(target.name))
        return true
    }
}
