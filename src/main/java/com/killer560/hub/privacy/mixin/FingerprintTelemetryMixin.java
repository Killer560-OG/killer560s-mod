package com.killer560.hub.privacy.mixin;

import com.killer560.hub.privacy.Fingerprint;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.telemetry.ClientTelemetryManager;
import net.minecraft.client.telemetry.TelemetryEventSender;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Fingerprint Scramble: nothing goes to the game's telemetry while it is on. */
@Mixin(ClientTelemetryManager.class)
public abstract class FingerprintTelemetryMixin {

    @ModifyReturnValue(method = "createEventSender", at = @At("RETURN"))
    private TelemetryEventSender killer560smod$quiet(TelemetryEventSender sender) {
        return (type, build) -> {
            if (!Fingerprint.active()) {
                sender.send(type, build);
            }
        };
    }
}
