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

package com.lambda.mixin.render;

import com.lambda.module.modules.render.NoRender;
import com.lambda.module.modules.render.WorldColors;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.block.enums.CameraSubmersionType;
import net.minecraft.client.gl.MappableRingBuffer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.fog.FogRenderer;
import net.minecraft.util.math.ColorHelper;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.ByteBuffer;

import static net.minecraft.client.render.fog.FogRenderer.FOG_UBO_SIZE;

@Mixin(FogRenderer.class)
public abstract class FogRendererMixin {
	@Final
	@Shadow
	private GpuBuffer emptyBuffer;

	@Final
	@Shadow
	private MappableRingBuffer fogBuffer;

	@Unique
	private final MappableRingBuffer lambda$skyFogBuffer = new MappableRingBuffer(() -> "Lambda sky fog UBO", 130, FOG_UBO_SIZE);

	@Unique
	@Nullable
	private Vector4f lambda$skyFogColor;

	@Shadow
	protected abstract CameraSubmersionType getCameraSubmersionType(Camera camera);

	@Inject(method = "getFogBuffer", at = @At("HEAD"), cancellable = true)
	private void modify(FogRenderer.FogType fogType, CallbackInfoReturnable<GpuBufferSlice> cir) {
		if (fogType == FogRenderer.FogType.WORLD && NoRender.shouldOmitFog())
			cir.setReturnValue(emptyBuffer.slice(0L, FOG_UBO_SIZE));
	}

	@ModifyExpressionValue(method = "applyFog(Lnet/minecraft/client/render/Camera;ILnet/minecraft/client/render/RenderTickCounter;FLnet/minecraft/client/world/ClientWorld;)Lorg/joml/Vector4f;", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/fog/FogRenderer;getFogColor(Lnet/minecraft/client/render/Camera;FLnet/minecraft/client/world/ClientWorld;IF)Lorg/joml/Vector4f;"))
	private Vector4f modifyFogColor(Vector4f original, @Local(argsOnly = true) Camera camera) {
		boolean recolors = WorldColors.getRecolorsFog() || WorldColors.getRecolorsSky();
		if (!recolors || getCameraSubmersionType(camera) != CameraSubmersionType.ATMOSPHERIC) {
			lambda$skyFogColor = null;
			return original;
		}
		lambda$skyFogColor = new Vector4f(original);
		if (WorldColors.getRecolorsSky()) lambda$setColor(lambda$skyFogColor, WorldColors.skyColor());
		if (WorldColors.getRecolorsFog()) lambda$setColor(original, WorldColors.fogColor());
		return original;
	}

	@Unique
	private static void lambda$setColor(Vector4f target, int color) {
		target.set(ColorHelper.getRedFloat(color), ColorHelper.getGreenFloat(color), ColorHelper.getBlueFloat(color), target.w);
	}

	@WrapOperation(method = "applyFog(Lnet/minecraft/client/render/Camera;ILnet/minecraft/client/render/RenderTickCounter;FLnet/minecraft/client/world/ClientWorld;)Lorg/joml/Vector4f;", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/fog/FogRenderer;applyFog(Ljava/nio/ByteBuffer;ILorg/joml/Vector4f;FFFFFF)V"))
	private void writeSkyFog(FogRenderer instance, ByteBuffer buffer, int offset, Vector4f color, float environmentalStart, float environmentalEnd, float renderDistanceStart, float renderDistanceEnd, float skyEnd, float cloudEnd, Operation<Void> original) {
		original.call(instance, buffer, offset, color, environmentalStart, environmentalEnd, renderDistanceStart, renderDistanceEnd, skyEnd, cloudEnd);
		if (lambda$skyFogColor == null) {
			WorldColors.setSkyFog(null, null);
			return;
		}
		GpuBuffer skyBuffer = lambda$skyFogBuffer.getBlocking();
		try (GpuBuffer.MappedView view = RenderSystem.getDevice().createCommandEncoder().mapBuffer(skyBuffer, false, true)) {
			original.call(instance, view.data(), 0, lambda$skyFogColor, environmentalStart, environmentalEnd, renderDistanceStart, renderDistanceEnd, skyEnd, cloudEnd);
		}
		WorldColors.setSkyFog(fogBuffer.getBlocking(), skyBuffer.slice(0L, FOG_UBO_SIZE));
	}

	@ModifyReturnValue(method = "applyFog(Lnet/minecraft/client/render/Camera;ILnet/minecraft/client/render/RenderTickCounter;FLnet/minecraft/client/world/ClientWorld;)Lorg/joml/Vector4f;", at = @At("RETURN"))
	private Vector4f modifyClearColor(Vector4f original) {
		return lambda$skyFogColor != null ? lambda$skyFogColor : original;
	}

	@Inject(method = "rotate", at = @At("TAIL"))
	private void rotateSkyFog(CallbackInfo ci) {
		lambda$skyFogBuffer.rotate();
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void closeSkyFog(CallbackInfo ci) {
		lambda$skyFogBuffer.close();
	}
}
