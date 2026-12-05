package com.killer560.hub.pathfinding.mixin;

import com.killer560.hub.pathfinding.AutoWalker;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Auto Fairy Souls' knockback and death failsafes: a server velocity packet for the local player goes to
 * {@link AutoWalker#onServerMotion}. Read-only; hooks after ensureRunningOnSameThread and fails closed to a log line.
 */
@Mixin(ClientPacketListener.class)
public abstract class PathMotionPacketMixin {

    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleSetEntityMotion", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$pathMotion(ClientboundSetEntityMotionPacket packet, CallbackInfo ci) {
        try {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null && packet != null && packet.id() == player.getId()) {
                AutoWalker.onServerMotion(packet.movement());
            }
        } catch (RuntimeException e) {
            killer560smod$pathMotionThrew(e);
        }
    }

    /** Death failsafe: the "you died" packet (with immediate respawn the client never sees 0 health). */
    @Inject(method = "handlePlayerCombatKill", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER), require = 0)
    private void killer560smod$pathDeath(net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket packet, CallbackInfo ci) {
        try {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null && packet != null && packet.playerId() == player.getId()) {
                AutoWalker.onServerDeath();
            }
        } catch (RuntimeException e) {
            killer560smod$pathMotionThrew(e);
        }
    }

    @Unique
    private static void killer560smod$pathMotionThrew(RuntimeException e) {
        ModLog.get("killer560smod-pathfinding").error("[Pathfinding] motion packet hook threw", e);
    }
}
