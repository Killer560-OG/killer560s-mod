package com.killer560.hub.runedisabler.mixin;

import com.killer560.hub.runedisabler.RuneDisabler;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hides rune effects, on the main thread. Several mixins inject after the same call and run in the order they are applied,
 * so the high priority puts these behind every other reader of the packet. A throw here would disconnect him: caught.
 */
@Mixin(value = ClientPacketListener.class, priority = 1500)
public abstract class RuneDisablerPacketMixin {

    private static final String ENSURE_SAME_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleParticleEvent", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true, require = 0)
    private void killer560smod$runeParticles(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
        try {
            if (RuneDisabler.onParticles(packet)) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            // drawn as usual
        }
    }

    @Inject(method = "handleSoundEvent", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true, require = 0)
    private void killer560smod$runeSound(ClientboundSoundPacket packet, CallbackInfo ci) {
        try {
            if (RuneDisabler.onSound(packet)) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            // played as usual
        }
    }

    @Inject(method = "handleAddEntity", at = @At(value = "INVOKE", target = ENSURE_SAME_THREAD, shift = At.Shift.AFTER),
            cancellable = true, require = 0)
    private void killer560smod$runeLightning(ClientboundAddEntityPacket packet, CallbackInfo ci) {
        try {
            if (RuneDisabler.onEntity(packet)) {
                ci.cancel();
            }
        } catch (RuntimeException e) {
            // spawned as usual
        }
    }
}
