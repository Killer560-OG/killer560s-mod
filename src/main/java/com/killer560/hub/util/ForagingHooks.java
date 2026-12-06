package com.killer560.hub.util;

import java.util.function.Consumer;

import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;

/** Where core and other features ask the Foraging module without naming it; the module sets them, a jar without it keeps the no-ops. */
public final class ForagingHooks {

    /** Tree Gift Messages in Chat Tidy: what to do with a chat line, and whether a chat line is the gift separator. */
    public interface GiftFilter {
        /** 0 shows the line, 1 hides it, 2 hides it and retracts the separator before it. */
        int verdict(String plain, long now);

        boolean separator(String plain);
    }

    public static volatile GiftFilter gifts = new GiftFilter() {
        @Override
        public int verdict(String plain, long now) {
            return 0;
        }

        @Override
        public boolean separator(String plain) {
            return false;
        }
    };
    /** The Invisibug Highlight reads particle packets. */
    public static volatile Consumer<ClientboundLevelParticlesPacket> invisibugParticle = p -> { };
    /** The Beacon Tuner reads sound packets. */
    public static volatile Consumer<ClientboundSoundPacket> beaconSound = p -> { };

    private ForagingHooks() {
    }
}
