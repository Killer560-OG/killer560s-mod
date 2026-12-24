package com.killer560.hub.roomsim;

import net.minecraft.server.level.ServerLevel;

/**
 * Water, lava and fire stand still in the sim: Hypixel's pasted falls and pools never spread, drain or grow, while vanilla's did all three.
 * The water of the Water Board, the one room whose puzzle IS the water flowing, is run by {@code SimWaterPuzzle} itself, by the rules
 * Hypixel's follows.
 *
 * <p>{@code SimStaticWaterMixin} and {@code SimStillFireMixin} cancel their ticks on the integrated server's overworld while
 * {@link SimState#isActive()}. A normal singleplayer world and Hypixel are untouched.
 */
public final class SimStaticWater {

    /** Ticks held still since the game started - the proof the hooks run. Server thread only. */
    private static volatile long frozen = 0;

    private SimStaticWater() {
    }

    /** Whether a water, lava or fire tick must be canceled. */
    public static boolean holdsStill(ServerLevel level) {
        if (!SimState.isActive() || level != level.getServer().overworld()) return false;
        frozen++;
        return true;
    }

    public static long frozenTicks() { return frozen; }
}
