package com.killer560.hub.roomsim.mixin;

import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * Lets the sim's tab list build a player-info packet from hand-made entries: every public constructor takes
 * {@code ServerPlayer}s, so the packet is built with none and the private final entry list is set afterward.
 */
@Mixin(ClientboundPlayerInfoUpdatePacket.class)
public interface SimPlayerInfoPacketAccessor {

    @Mutable
    @Accessor("entries")
    void killer560smod$setEntries(List<ClientboundPlayerInfoUpdatePacket.Entry> entries);
}
