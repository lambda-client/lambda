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

import com.lambda.event.EventFlow;
import com.lambda.event.events.WorldEvent;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.world.ClientChunkManager;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientChunkManager.ClientChunkMap.class)
public class ClientChunkMapMixin {
	@ModifyExpressionValue(method = "set", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/atomic/AtomicReferenceArray;getAndSet(ILjava/lang/Object;)Ljava/lang/Object;"))
	private Object onChunkReplaced(Object replaced, int index, WorldChunk chunk) {
		if (replaced instanceof WorldChunk replacedChunk && replacedChunk != chunk) EventFlow.post(new WorldEvent.ChunkEvent.Unload(replacedChunk));
		return replaced;
	}

	@ModifyExpressionValue(method = "unloadChunk", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/atomic/AtomicReferenceArray;compareAndSet(ILjava/lang/Object;Ljava/lang/Object;)Z"))
	private boolean onChunkRemoved(boolean removed, int index, WorldChunk chunk) {
		if (removed) EventFlow.post(new WorldEvent.ChunkEvent.Unload(chunk));
		return removed;
	}
}
