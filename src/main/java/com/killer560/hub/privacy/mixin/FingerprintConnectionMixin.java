package com.killer560.hub.privacy.mixin;

import com.killer560.hub.privacy.Fingerprint;
import com.killer560.hub.privacy.FirmamentGuard;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fingerprint Scramble's one choke point: sendPacket carries every serverbound packet, sent now or once connected. */
@Mixin(Connection.class)
public abstract class FingerprintConnectionMixin {

    @Shadow
    private void sendPacket(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
    }

    /** FirmamentGuard's backstop; FirmamentGuard.check finds it by name. */
    @Inject(method = "sendPacket", at = @At("HEAD"), cancellable = true)
    private void killer560smod$hideFromFirmament(Packet<?> packet, ChannelFutureListener listener, boolean flush,
                                                 CallbackInfo ci) {
        if (FirmamentGuard.drop(packet)) {
            ci.cancel();
        }
    }

    @Inject(method = "sendPacket", at = @At("HEAD"), cancellable = true)
    private void killer560smod$scramble(Packet<?> packet, ChannelFutureListener listener, boolean flush,
                                        CallbackInfo ci) {
        if (!Fingerprint.active()) {
            return;
        }
        Packet<?> out = Fingerprint.rewrite((Connection) (Object) this, packet);
        if (out == packet) {
            return;
        }
        ci.cancel();
        if (out != null) {
            Fingerprint.pass(() -> sendPacket(out, listener, flush));
        }
    }
}
