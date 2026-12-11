package com.killer560.hub.bugreport.mixin;

import com.killer560.hub.bugreport.EventLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The bug report event log's tap on every packet the client sends (same target as the other send taps); never throws. */
@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class EventLogSendMixin {

    @Inject(method = "send", at = @At("HEAD"), require = 0)
    private void killer560smod$eventLogSend(Packet<?> packet, CallbackInfo ci) {
        try {
            if (Minecraft.getInstance().isSameThread()) {
                EventLog.onSend(packet);
            }
        } catch (Throwable ignored) {
            // a recorder fault never touches the game
        }
    }
}
