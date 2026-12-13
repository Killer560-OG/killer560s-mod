package com.killer560.hub.playerstats.mixin;

import com.killer560.hub.playerstats.PlayerStatsFeature;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Maniac Miner spends mana per block broken. */
@Mixin(ClientPacketListener.class)
public abstract class ManiacBlockMixin {

    @Inject(method = "handleBlockUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$maniacBlock(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        try {
            PlayerStatsFeature.onBlockChanged(packet.getPos());
        } catch (RuntimeException e) {
            ModLog.get("killer560smod-playerstats").error("handleBlockUpdate hook threw", e);
        }
    }

    @Inject(method = "handleChunkBlocksUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$maniacSection(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
        try {
            PlayerStatsFeature.onSectionChanged(packet);
        } catch (RuntimeException e) {
            ModLog.get("killer560smod-playerstats").error("handleChunkBlocksUpdate hook threw", e);
        }
    }
}
