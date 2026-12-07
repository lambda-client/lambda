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

package com.lambda.mixin.entity;

import com.lambda.Lambda;
import com.lambda.interaction.manager.managers.hotbar.HotbarManager;
import com.lambda.interaction.manager.managers.inventory.DeepSwapManager;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerInventory.class)
public class PlayerInventoryMixin {
    @SuppressWarnings({"MixinAnnotationTarget"})
    @ModifyExpressionValue(method = "*", at = @At(value = "FIELD", target = "Lnet/minecraft/entity/player/PlayerInventory;selectedSlot:I", opcode = Opcodes.GETFIELD))
    private int modifySelectedSlot(int original) {
        if (((PlayerInventory) ((Object) this)).player != Lambda.getMc().player) return original;
        if (HotbarManager.isVisualMasked()) return original;
        final int hotbarSlot = HotbarManager.getActiveSlot();
        if (hotbarSlot == -1) return original;
        return hotbarSlot;
    }

    @ModifyReturnValue(method = "getStack", at = @At("RETURN"))
    private ItemStack maskStagedStack(ItemStack original, int slot) {
        if (((PlayerInventory) ((Object) this)).player != Lambda.getMc().player) return original;
        if (!HotbarManager.isVisualMasked()) return original;
        final ItemStack masked = DeepSwapManager.maskedStack(slot, original);
        return masked != null ? masked : original;
    }

    @ModifyReturnValue(method = "getSelectedStack", at = @At("RETURN"))
    private ItemStack maskSelectedStack(ItemStack original) {
        final PlayerInventory inv = (PlayerInventory) (Object) this;
        if (inv.player != Lambda.getMc().player) return original;
        if (!HotbarManager.isVisualMasked()) return original;
        final ItemStack masked = DeepSwapManager.maskedStack(inv.getSelectedSlot(), original);
        return masked != null ? masked : original;
    }
}
