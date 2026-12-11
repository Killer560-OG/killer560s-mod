package com.killer560.hub.autoroutes.mixin;

import com.killer560.hub.autoroutes.AwaitEvents;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Auto Routes' await: an item pickup, and who picked it up. Hooks right after
 * {@code PacketUtils.ensureRunningOnSameThread} (main thread, before vanilla removes the item entity). Read-only.
 */
@Mixin(ClientPacketListener.class)
public abstract class AwaitEventsPacketMixin {

    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleTakeItemEntity", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$awaitTakeItem(ClientboundTakeItemEntityPacket packet, CallbackInfo ci) {
        if (!com.killer560.hub.modules.Modules.installed("autoroutes")) {
            return;
        }
        try {
            AwaitEvents.onTakeItem(packet.getItemId(), packet.getPlayerId());
        } catch (RuntimeException ignored) {
            // never breaks packet handling
        }
    }
}
