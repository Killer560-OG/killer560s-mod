package com.killer560.hub.privacy.mixin;

import com.killer560.hub.privacy.Fingerprint;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fingerprint Scramble: a pack push starts that pack's answer floors (the INVALID_URL answer goes inside this method). */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class FingerprintPackMixin {

    @Inject(method = "handleResourcePackPush", at = @At("HEAD"))
    private void killer560smod$packPush(ClientboundResourcePackPushPacket packet, CallbackInfo ci) {
        Fingerprint.notePackPush(packet.id());
    }
}
