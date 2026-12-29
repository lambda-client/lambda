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

package com.lambda.mixin.network;

import com.lambda.Lambda;
import com.lambda.event.EventFlow;
import com.lambda.event.events.*;
import com.lambda.interaction.manager.managers.inventory.InventoryManager;
import com.lambda.interaction.manager.managers.rotating.RotationManager;
import com.lambda.module.modules.movement.Velocity;
import com.lambda.module.modules.render.NoRender;
import com.lambda.pathing.session.OwnStateEcho;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPosition;
import net.minecraft.entity.ItemEntity;
import net.minecraft.network.packet.s2c.play.*;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public class ClientPlayNetworkHandlerMixin {
    @Shadow
    private ClientWorld world;

    @Unique
    private static boolean keepRotation;

    @Inject(method = "onGameJoin(Lnet/minecraft/network/packet/s2c/play/GameJoinS2CPacket;)V", at = @At("TAIL"))
    void injectJoinPacket(GameJoinS2CPacket packet, CallbackInfo ci) {
        EventFlow.post(new WorldEvent.Join());
    }

    @Inject(method = "onPlayerRespawn(Lnet/minecraft/network/packet/s2c/play/PlayerRespawnS2CPacket;)V", at = @At("TAIL"))
    void injectRespawnPacket(PlayerRespawnS2CPacket packet, CallbackInfo ci) {
        EventFlow.post(new WorldEvent.Respawn());
    }

    @Inject(method = "handlePlayerListAction(Lnet/minecraft/network/packet/s2c/play/PlayerListS2CPacket$Action;Lnet/minecraft/network/packet/s2c/play/PlayerListS2CPacket$Entry;Lnet/minecraft/client/network/PlayerListEntry;)V", at = @At("TAIL"))
    void injectPlayerList(PlayerListS2CPacket.Action action, PlayerListS2CPacket.Entry receivedEntry, PlayerListEntry currentEntry, CallbackInfo ci) {
        if (action != PlayerListS2CPacket.Action.UPDATE_LISTED) return;

        var name = currentEntry.getProfile().name();
        var uuid = currentEntry.getProfile().id();

        if (receivedEntry.listed()) {
            EventFlow.post(new WorldEvent.Player.Join(name, uuid, currentEntry));
        } else EventFlow.post(new WorldEvent.Player.Leave(name, uuid, currentEntry));
    }

    @Inject(method = "onUpdateSelectedSlot", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/network/PacketApplyBatcher;)V", shift = At.Shift.AFTER), cancellable = true)
    private void onUpdateSelectedSlot(UpdateSelectedSlotS2CPacket packet, CallbackInfo ci) {
        if (EventFlow.post(new InventoryEvent.HotbarSlot.Sync(packet.slot())).isCanceled()) ci.cancel();
    }

    @Inject(method = "onItemPickupAnimation", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/NetworkThreadUtils;forceMainThread(Lnet/minecraft/network/packet/Packet;Lnet/minecraft/network/listener/PacketListener;Lnet/minecraft/network/PacketApplyBatcher;)V", shift = At.Shift.AFTER))
    private void onItemPickupAnimation(ItemPickupAnimationS2CPacket packet, CallbackInfo ci) {
        if (!(world.getEntityById(packet.getEntityId()) instanceof ItemEntity item)) return;
        EventFlow.post(new EntityEvent.ItemPickupAnimation(item, world.getEntityById(packet.getCollectorEntityId()), packet.getStackAmount()));
    }

    @Inject(method = "onScreenHandlerSlotUpdate", at = @At("TAIL"))
    private void onScreenHandlerSlotUpdate(ScreenHandlerSlotUpdateS2CPacket packet, CallbackInfo ci) {
        EventFlow.post(new InventoryEvent.SlotUpdate(packet.getSyncId(), packet.getRevision(), packet.getSlot(), packet.getStack()));
    }

    /**
     * Sets seenInsecureChatWarning to {@link NoRender#getNoChatVerificationToast()}
     * <pre>{@code
     * this.secureChatEnforced = packet.enforcesSecureChat();
     * if (this.serverInfo != null && !this.seenInsecureChatWarning && !this.isSecureChatEnforced()) {
     * SystemToast systemToast = SystemToast.create(this.client, SystemToast.Type.UNSECURE_SERVER_WARNING, UNSECURE_SERVER_TOAST_TITLE, UNSECURE_SERVER_TOAST_TEXT);
     * this.client.getToastManager().add(systemToast);
     * this.seenInsecureChatWarning = true;
     * }
     * }</pre>
     */
    @ModifyExpressionValue(method = "onGameJoin(Lnet/minecraft/network/packet/s2c/play/GameJoinS2CPacket;)V", at = @At(value = "FIELD", target = "Lnet/minecraft/client/network/ClientPlayNetworkHandler;seenInsecureChatWarning:Z", ordinal = 0, opcode = Opcodes.GETFIELD))
    public boolean onServerMetadata(boolean original) {
        return (NoRender.getNoChatVerificationToast() && NoRender.INSTANCE.isEnabled()) || original;
    }

    /**
     * Cancels the player velocity if {@link Velocity#getExplosion()} is true
     * <pre>{@code
     * 	public void onExplosion(ExplosionS2CPacket packet) {
     * 		NetworkThreadUtils.forceMainThread(packet, this, this.client);
     * 		Vec3d vec3d = packet.center();
     * 		this.client
     * 			.world
     * 			.playSoundClient(
     * 				vec3d.getX(),
     * 				vec3d.getY(),
     * 				vec3d.getZ(),
     * 				packet.explosionSound().value(),
     * 				SoundCategory.BLOCKS,
     * 				4.0F,
     * 				(1.0F + (this.client.world.random.nextFloat() - this.client.world.random.nextFloat()) * 0.2F) * 0.7F,
     * 				false
     * 			);
     * 		this.client.world.addParticleClient(packet.explosionParticle(), vec3d.getX(), vec3d.getY(), vec3d.getZ(), 1.0, 0.0, 0.0);
     * 		packet.playerKnockback().ifPresent(this.client.player::addVelocityInternal);
     * }
     * }</pre>
     */
    @Inject(method = "onExplosion(Lnet/minecraft/network/packet/s2c/play/ExplosionS2CPacket;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/packet/s2c/play/ExplosionS2CPacket;playerKnockback()Ljava/util/Optional;"), cancellable = true)
    void injectVelocity(ExplosionS2CPacket packet, CallbackInfo ci) {
        if (Velocity.INSTANCE.isEnabled() && Velocity.getExplosion()) ci.cancel();
    }

    @WrapMethod(method = "onScreenHandlerSlotUpdate")
    private void wrapOnScreenHandlerSlotUpdate(ScreenHandlerSlotUpdateS2CPacket packet, Operation<Void> original) {
        InventoryManager.onSlotUpdate(packet, original);
    }

    @WrapMethod(method = "onInventory")
    private void wrapOnInventory(InventoryS2CPacket packet, Operation<Void> original) {
        InventoryManager.onInventoryUpdate(packet, original);
    }

    @WrapMethod(method = "onSetCursorItem")
    private void wrapOnSetCursorItem(SetCursorItemS2CPacket packet, Operation<Void> original) {
        InventoryManager.onCursorUpdate(packet, original);
    }

    @WrapMethod(method = "onEntityTrackerUpdate")
    private void wrapOnEntityTrackerUpdate(EntityTrackerUpdateS2CPacket packet, Operation<Void> original) {
        OwnStateEcho.tracked(packet, original);
    }

    @WrapMethod(method = "onEntityAttributes")
    private void wrapOnEntityAttributes(EntityAttributesS2CPacket packet, Operation<Void> original) {
        OwnStateEcho.attributes(packet, original);
    }

    @WrapMethod(method = "sendChatMessage(Ljava/lang/String;)V")
    void onSendMessage(String content, Operation<Void> original) {
        var event = new ChatEvent.Send(content);

        if (!EventFlow.post(event).isCanceled())
            original.call(event.getMessage());
    }

    @Inject(method = "onOverlayMessage", at = @At("HEAD"), cancellable = true)
    void onOverlayMessage(OverlayMessageS2CPacket packet, CallbackInfo ci) {
        if (NoRender.INSTANCE.isEnabled() && NoRender.getNo2b2tActionText() && packet.text().getString().equals("2b2t.org")) {
            ci.cancel();
        }
    }

    @ModifyExpressionValue(method = "setPosition", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/EntityPosition;apply(Lnet/minecraft/entity/EntityPosition;Lnet/minecraft/entity/EntityPosition;Ljava/util/Set;)Lnet/minecraft/entity/EntityPosition;", ordinal = 0))
    private static EntityPosition modifyPosition(EntityPosition original, @Local(argsOnly = true) EntityPosition pos, @Local(argsOnly = true) Entity entity) {
        if (entity != Lambda.getMc().player) return original;
        return handleForceRotate(original, pos.yaw(), pos.pitch());
    }

    @ModifyExpressionValue(method = "setPosition", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/EntityPosition;apply(Lnet/minecraft/entity/EntityPosition;Lnet/minecraft/entity/EntityPosition;Ljava/util/Set;)Lnet/minecraft/entity/EntityPosition;", ordinal = 1))
    private static EntityPosition modifyLastPosition(EntityPosition original, @Local(argsOnly = true) Entity entity) {
        if (entity != Lambda.getMc().player || !keepRotation) return original;
        return original.withRotation(entity.lastYaw, entity.lastPitch);
    }

    @ModifyExpressionValue(method = "onPlayerRotation", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/EntityPosition;apply(Lnet/minecraft/entity/EntityPosition;Lnet/minecraft/entity/EntityPosition;Ljava/util/Set;)Lnet/minecraft/entity/EntityPosition;"))
    private EntityPosition modifyRotation(EntityPosition original, @Local(argsOnly = true) PlayerRotationS2CPacket packet) {
        return handleForceRotate(original, packet.yaw(), packet.pitch());
    }

    @Unique
    private static EntityPosition handleForceRotate(EntityPosition original, float yaw, float pitch) {
        var player = Lambda.getMc().player;
        keepRotation = EventFlow.post(new PlayerEvent.ServerForceRotate(yaw, pitch)).isCanceled();
        RotationManager.resetYaw(original.yaw(), !keepRotation);
        RotationManager.resetPitch(original.pitch(), !keepRotation);
        return keepRotation ? original.withRotation(player.getYaw(), player.getPitch()) : original;
    }
}
