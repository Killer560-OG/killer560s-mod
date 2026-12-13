package com.killer560.hub.endernodes.mixin;

import com.killer560.hub.endernodes.EnderNodes;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A mined node goes at once. */
@Mixin(ClientPacketListener.class)
public abstract class EnderNodeBlockMixin {

    @Inject(method = "handleBlockUpdate", at = @At("RETURN"), require = 0)
    private void killer560smod$enderNodeBlock(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
        try {
            EnderNodes.onBlockChanged(packet.getPos());
        } catch (RuntimeException e) {
            ModLog.get("killer560smod-endernodes").error("handleBlockUpdate hook threw", e);
        }
    }
}
