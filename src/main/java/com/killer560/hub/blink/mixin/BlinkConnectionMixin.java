package com.killer560.hub.blink.mixin;

import com.killer560.hub.blink.BlinkCharge;
import com.killer560.hub.blink.BlinkFeature;
import com.killer560.hub.util.ModLog;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Blink's hold: the head of {@code Connection.send(Packet, ChannelFutureListener, boolean)}, which every outgoing
 * packet passes after every feature's listener-level tap, so holding here delays only the wire. A throw is swallowed
 * and the packet goes.
 */
@Mixin(Connection.class)
public abstract class BlinkConnectionMixin {

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V",
            at = @At("HEAD"), cancellable = true)
    private void killer560smod$blinkHold(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        try {
            if (BlinkFeature.onSend((Connection) (Object) this, packet, listener, flush)) {
                ci.cancel();
            }
        } catch (Throwable t) {
            killer560smod$blink$threw(t);
        }
    }

    /** The RETURN: only a packet that really went (a held one is cancelled at the head) - the look the server has. */
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V",
            at = @At("RETURN"))
    private void killer560smod$blinkWire(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            BlinkCharge.onWire(packet);
        }
    }

    @Unique
    private static void killer560smod$blink$threw(Throwable t) {
        ModLog.get("killer560smod-blink").error("[Blink] send hook threw - the packet still went", t);
    }
}
