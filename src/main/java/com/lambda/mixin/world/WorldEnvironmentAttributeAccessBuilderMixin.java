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

package com.lambda.mixin.world;

import com.lambda.module.modules.render.Time;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.util.Identifier;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.WorldEnvironmentAttributeAccess;
import net.minecraft.world.attribute.timeline.Timeline;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.LongSupplier;

@Mixin(WorldEnvironmentAttributeAccess.Builder.class)
public abstract class WorldEnvironmentAttributeAccessBuilderMixin {
    @ModifyVariable(method = "addModificationFromTimeline", at = @At("HEAD"), argsOnly = true)
    private LongSupplier modifyVisualTime(LongSupplier timeSupplier, RegistryEntry<Timeline> timeline, EnvironmentAttribute<?> attribute) {
        Identifier id = Registries.ENVIRONMENTAL_ATTRIBUTE.getId(attribute);
        if (id == null || !id.getPath().startsWith("visual/")) return timeSupplier;
        return () -> Time.INSTANCE.isEnabled() && MinecraftClient.getInstance().isOnThread() ? Time.getTime() : timeSupplier.getAsLong();
    }
}
