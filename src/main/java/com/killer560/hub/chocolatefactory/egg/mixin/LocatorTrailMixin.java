package com.killer560.hub.chocolatefactory.egg.mixin;

import com.killer560.hub.chocolatefactory.egg.LocatorTrail;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reads the Egglocator's particle trail from the level-particles packet just after
 * {@code PacketUtils.ensureRunningOnSameThread}. At HEAD the handler runs twice per packet (first on the Netty thread,
 * where the packet is re-queued and the call throws), so every point arrived twice, half of them racing the render thread.
 */
@Mixin(ClientPacketListener.class)
public abstract class LocatorTrailMixin {

    @Inject(method = "handleParticleEvent", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V",
            shift = At.Shift.AFTER), require = 0)
    private void killer560smod$locatorTrail(ClientboundLevelParticlesPacket packet, CallbackInfo ci) {
        long now = System.currentTimeMillis();
        try {
            LocatorTrail.onParticlePacket(packet, now);
        } catch (RuntimeException e) {
            // A throw here would disconnect him (onPacketError); a particle packet is not worth that.
        }
        // The Wishing Compass Solver (Mining) reads the same happy-villager trails in the Crystal Hollows.
        try {
            if (com.killer560.hub.util.RemoveFor20.ACTIVE) {
                com.killer560.hub.mining.compass.WishingCompassSolver.onParticlePacket(packet, now);
            }
        } catch (RuntimeException e) {
            // Same: never disconnect over a particle.
        }
        try {
            if (com.killer560.hub.util.RemoveFor20.ACTIVE) {
                com.killer560.hub.foraging.InvisibugHighlight.onParticlePacket(packet);
            }
        } catch (RuntimeException e) {
            // Same.
        }
        try {
            com.killer560.hub.endernodes.EnderNodes.onParticlePacket(packet);
        } catch (RuntimeException e) {
            // Same.
        }
    }
}
