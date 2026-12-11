package com.killer560.hub.bugreport.mixin;

import com.killer560.hub.bugreport.EventLog;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The bug report event log's taps on the few packets that answer our clicks and open or close containers; never throws. */
@Mixin(ClientPacketListener.class)
public abstract class EventLogReceiveMixin {

    private static final String SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleBlockUpdate", at = @At(value = "INVOKE", target = SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$eventLogBlock(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        try {
            EventLog.onBlockUpdate(packet.getPos(), net.minecraft.world.level.block.Block.getId(packet.getBlockState()));
        } catch (Throwable ignored) {
            // a recorder fault never touches the game
        }
    }

    @Inject(method = "handleOpenScreen", at = @At(value = "INVOKE", target = SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$eventLogOpen(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
        try {
            EventLog.onContainer(0, packet.getContainerId(), packet.getTitle().getString());
        } catch (Throwable ignored) {
            // a recorder fault never touches the game
        }
    }

    @Inject(method = "handleContainerClose", at = @At(value = "INVOKE", target = SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$eventLogClose(ClientboundContainerClosePacket packet, CallbackInfo ci) {
        try {
            EventLog.onContainer(1, packet.getContainerId(), null);
        } catch (Throwable ignored) {
            // a recorder fault never touches the game
        }
    }

    @Inject(method = "handleSetTime", at = @At(value = "INVOKE", target = SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$eventLogTime(ClientboundSetTimePacket packet, CallbackInfo ci) {
        try {
            EventLog.onServerTime();
        } catch (Throwable ignored) {
            // a recorder fault never touches the game
        }
    }
}
