package com.killer560.hub.bugreport.mixin;

import com.killer560.hub.bugreport.EventLog;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The event recorder's check that an attack or interact really went out: a cancel inside the client never gets here. */
@Mixin(Connection.class)
public abstract class EventLogWireMixin {

    @Inject(method = "sendPacket", at = @At("TAIL"), require = 0)
    private void killer560smod$eventLogWire(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        EventLog.onWire(packet);
    }
}
