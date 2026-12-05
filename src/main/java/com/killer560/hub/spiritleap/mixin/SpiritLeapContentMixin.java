package com.killer560.hub.spiritleap.mixin;

import com.killer560.hub.spiritleap.SpiritLeapOverlayFeature;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the custom leap menu when a container's slots were last replaced whole (a contents packet) or touched one at a
 * time (a slot packet), so it can take a complete menu on the first frame instead of waiting out its settle window.
 * TAIL only: on the netty thread both handlers bail at their first line and re-queue to the render thread, so TAIL is
 * reached once, there, after the slots are set.
 */
@Mixin(ClientPacketListener.class)
public abstract class SpiritLeapContentMixin {

    @Inject(method = "handleContainerContent", at = @At("TAIL"), require = 0)
    private void killer560smod$leapFullContents(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
        SpiritLeapOverlayFeature.onFullContents(packet.containerId());
    }

    @Inject(method = "handleContainerSetSlot", at = @At("TAIL"), require = 0)
    private void killer560smod$leapSetSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
        SpiritLeapOverlayFeature.onSetSlot(packet.getContainerId());
    }
}
