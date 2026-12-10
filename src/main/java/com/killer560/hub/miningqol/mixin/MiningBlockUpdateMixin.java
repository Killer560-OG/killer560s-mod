package com.killer560.hub.miningqol.mixin;

import com.killer560.hub.compat.McPackets;
import com.killer560.hub.miningqol.MiningHighlights;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Block highlights follow the server's block changes the tick they arrive. At RETURN (as LiveMapPacketListenerMixin does):
 * the network-thread call throws to reschedule, so RETURN runs once, on the client thread, after the change is in.
 * Each hook is caught: a throw out of a packet hook disconnects.
 */
@Mixin(ClientPacketListener.class)
public abstract class MiningBlockUpdateMixin {

    @Inject(method = "handleBlockUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$miningBlock(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        try {
            if (com.killer560.hub.util.RemoveFor20.ACTIVE) {
                MiningHighlights.onBlockChanged(packet.getPos());
                com.killer560.hub.miningqol.CommissionProgress.onBlockChanged(packet.getPos());
            }
            if (com.killer560.hub.modules.Modules.installed("playerstats")) {
                com.killer560.hub.playerstats.PlayerStatsFeature.onBlockChanged(packet.getPos());
            }
            if (com.killer560.hub.modules.Modules.installed("endernodes")) {
                com.killer560.hub.endernodes.EnderNodes.onBlockChanged(packet.getPos());
            }
        } catch (RuntimeException e) {
            killer560smod$mining$threw("blockUpdate", e);
        }
    }

    @Inject(method = "handleChunkBlocksUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$miningSection(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
        try {
            if (com.killer560.hub.util.RemoveFor20.ACTIVE) {
                MiningHighlights.onSectionChanged(packet);
            }
            if (com.killer560.hub.modules.Modules.installed("playerstats")) {
                com.killer560.hub.playerstats.PlayerStatsFeature.onSectionChanged(packet);
            }
        } catch (RuntimeException e) {
            killer560smod$mining$threw("sectionUpdate", e);
        }
    }

    @Inject(method = "handleLevelChunkWithLight", at = @At("RETURN"), require = 0)
    private void killer560smod$miningChunk(ClientboundLevelChunkWithLightPacket packet, CallbackInfo ci) {
        try {
            if (com.killer560.hub.util.RemoveFor20.ACTIVE) {
                MiningHighlights.onChunkLoaded(McPackets.chunkX(packet), McPackets.chunkZ(packet));
            }
        } catch (RuntimeException e) {
            killer560smod$mining$threw("levelChunk", e);
        }
    }

    @Unique
    private static void killer560smod$mining$threw(String what, RuntimeException e) {
        ModLog.get("killer560smod-miningqol").error("[MiningQol] {} packet hook threw", what, e);
    }
}
