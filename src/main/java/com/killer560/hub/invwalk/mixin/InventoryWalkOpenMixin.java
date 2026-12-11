package com.killer560.hub.invwalk.mixin;

import com.killer560.hub.invwalk.MenuChain;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Menu Chain: {@code handleOpenScreen(ClientboundOpenScreenPacket)} on {@code ClientPacketListener} (26.2 and 26.3), render
 * thread only (the netty pass hands the packet over and throws). HEAD starts a chain or drops an open he must not see;
 * TAIL fills a fresh copy of his menu with the old one's items.
 */
@Mixin(ClientPacketListener.class)
public abstract class InventoryWalkOpenMixin {

    @Inject(method = "handleOpenScreen", at = @At("HEAD"), cancellable = true)
    private void killer560smod$invWalkOpen(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread() && mc.player != null && MenuChain.onOpen(mc, packet)) {
            ci.cancel();
        }
    }

    @Inject(method = "handleOpenScreen", at = @At("TAIL"))
    private void killer560smod$invWalkOpened(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
        if (Minecraft.getInstance().isSameThread()) {
            MenuChain.afterOpen(Minecraft.getInstance());
        }
    }
}
