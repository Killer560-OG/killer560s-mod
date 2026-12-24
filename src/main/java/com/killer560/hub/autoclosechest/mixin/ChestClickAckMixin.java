package com.killer560.hub.autoclosechest.mixin;

import com.killer560.hub.util.ModLog;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The server's block-click acks, and the new levels that restart their numbering ({@code util/ChestWindows}). Observes only. */
@Mixin(ClientPacketListener.class)
public abstract class ChestClickAckMixin {

    @Inject(method = {"handleLogin", "handleRespawn"}, at = @At("HEAD"))
    private void killer560smod$newLevelAcks(CallbackInfo ci) {
        com.killer560.hub.util.ChestWindows.newLevel();
    }

    @Inject(method = "handleBlockChangedAck", at = @At("HEAD"))
    private void killer560smod$noteClickAck(ClientboundBlockChangedAckPacket packet, CallbackInfo ci) {
        try {
            com.killer560.hub.util.ChestWindows.noteAck(packet.sequence());
        } catch (RuntimeException e) {
            // A throw out of a clientbound packet hook disconnects him (ClientCommonPacketListenerImpl.onPacketError).
            ModLog.get("killer560smod-autoclosechest").error("[AutoCloseChest] block ack hook threw", e);
        }
    }

    /** Client thread only: the network thread's pass ends in the hand-over to it. */
    @Inject(method = "handleBlockChangedAck", at = @At("TAIL"))
    private void killer560smod$noteClickAckApplied(ClientboundBlockChangedAckPacket packet, CallbackInfo ci) {
        com.killer560.hub.util.ChestWindows.noteApplied(packet.sequence());
    }
}
