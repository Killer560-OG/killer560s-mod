package com.killer560.hub.partyfinder.mixin;

import com.killer560.hub.partyfinder.PartyFinderLoreCache;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Records a menu's lore as the SERVER sent it ({@link PartyFinderLoreCache}), at HEAD of the three container handlers
 * on {@code ClientPacketListener}, before any client code can rewrite it.
 * <p>
 * {@code require = 1} on purpose, overriding {@code defaultRequire: 0}: a silent miss would put the overlay back to
 * reading rewritten lore. Nothing is canceled or touched, and every throw is swallowed so a cache fault cannot break a menu.
 */
@Mixin(ClientPacketListener.class)
public abstract class PartyFinderLoreCacheMixin {

    /** Whether the cache is wanted at all: these hooks sit on every container's packet path, so skip the lore copying while the overlay is off. */
    @Unique
    private static boolean killer560smod$wanted() {
        try {
            return com.killer560.hub.partyfinder.PartyFinderOverlayConfig.getInstance().isEnabledRaw();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Inject(method = "handleContainerContent", at = @At("HEAD"), require = 1)
    private void killer560smod$cacheContent(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
        if (!killer560smod$wanted()) return;
        try {
            PartyFinderLoreCache.onContent(packet.containerId(), packet.items());
        } catch (Throwable ignored) {
            // a cache must not break a container
        }
    }

    @Inject(method = "handleContainerSetSlot", at = @At("HEAD"), require = 1)
    private void killer560smod$cacheSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
        if (!killer560smod$wanted()) return;
        try {
            PartyFinderLoreCache.onSlot(packet.getContainerId(), packet.getSlot(), packet.getItem());
        } catch (Throwable ignored) {
        }
    }

    @Inject(method = "handleContainerClose", at = @At("HEAD"), require = 1)
    private void killer560smod$clearOnClose(ClientboundContainerClosePacket packet, CallbackInfo ci) {
        try {
            PartyFinderLoreCache.clear();
        } catch (Throwable ignored) {
        }
    }
}
