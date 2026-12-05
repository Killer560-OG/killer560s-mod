package com.killer560.hub.objecthider.mixin;

import com.killer560.hub.objecthider.ObjectHiderFeature;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import com.killer560.hub.util.ModLog;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Packet-level cancels the render layer can't express: particle events (identified only by packet flags),
 * mob effect updates (blindness) and falling block / lightning spawns (cheaper than hiding them every frame).
 * Hooks sit after {@code ensureRunningOnSameThread} so they run only on the main thread; {@code require = 0}.
 */
@Mixin(ClientPacketListener.class)
public abstract class ObjectHiderPacketMixin {

    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleParticleEvent",
            at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true, require = 0)
    private void killer560smod$objectHider$onParticlePacket(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
        try {
            if (ObjectHiderFeature.shouldCancelParticlePacket(packet)) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            killer560smod$objectHider$hookThrew("particles", e);
        }
    }

    @Inject(method = "handleUpdateMobEffect",
            at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true, require = 0)
    private void killer560smod$objectHider$onMobEffect(ClientboundUpdateMobEffectPacket packet, CallbackInfo ci) {
        try {
            if (ObjectHiderFeature.shouldCancelMobEffect(packet)) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            killer560smod$objectHider$hookThrew("mobEffect", e);
        }
    }

    @Inject(method = "handleAddEntity",
            at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true, require = 0)
    private void killer560smod$objectHider$onAddEntity(ClientboundAddEntityPacket packet, CallbackInfo ci) {
        try {
            if (ObjectHiderFeature.shouldCancelAddEntity(packet)) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            killer560smod$objectHider$hookThrew("addEntity", e);
        }
    }

    // A throwing clientbound packet hook disconnects the client (onPacketError), so fail closed to a log line.
    @Unique
    private static void killer560smod$objectHider$hookThrew(String what, RuntimeException e) {
        ModLog.get("killer560smod-objecthider").error("[ObjectHider] {} packet hook threw", what, e);
    }
}
