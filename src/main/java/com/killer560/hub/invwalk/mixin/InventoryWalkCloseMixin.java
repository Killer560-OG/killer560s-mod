package com.killer560.hub.invwalk.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The server closed a container ({@code handleContainerClose}, render thread only): {@code util/StillHold} hears it for
 * Auto Close Chest.
 */
@Mixin(ClientPacketListener.class)
public abstract class InventoryWalkCloseMixin {

    @Inject(method = "handleContainerClose", at = @At("HEAD"))
    private void killer560smod$invWalkServerClose(ClientboundContainerClosePacket packet, CallbackInfo ci) {
        if (Minecraft.getInstance().isSameThread()) {
            com.killer560.hub.util.StillHold.onServerClose(packet.getContainerId());
        }
    }
}
