package com.killer560.hub.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Holds his movement while automation clicks his own inventory with no screen open: Hypixel sends a click made while
 * moving to limbo ("Bad client inventory move."). Input is blanked ({@code MoveHoldMixin}) and the key mappings are
 * left alone, so keys he still holds resume. A lease: it ends by itself a few ticks after the last {@link #hold}.
 */
public final class MoveHold {

    private static final int LEASE = 3;
    private static int lease;
    private static int stillTicks;
    private static Vec3 last;

    private MoveHold() {
    }

    public static void hold() {
        hold(LEASE);
    }

    /** As {@link #hold()} for that many movement ticks, never cutting a longer hold short. */
    public static void hold(int ticks) {
        lease = Math.max(lease, ticks);
    }

    private static int keysUp;

    /** His walking keys count as up for the next {@code ticks} movement ticks, his sneak stays: an earlier call's rest is dropped. */
    public static void keysUp(int ticks) {
        keysUp = ticks;
    }

    /** Once per movement tick, from the input mixin. @return true while only the sneak of this tick's input counts */
    public static boolean takeKeysUp() {
        return keysUp > 0 && keysUp-- > 0;
    }

    /** Once per movement tick, from the input mixin. @return true while this tick's input is to be blank */
    public static boolean tick(Vec3 pos) {
        if (lease <= 0) {
            last = null;
            return false;
        }
        lease--;
        stillTicks = pos.equals(last) ? stillTicks + 1 : 0;
        last = pos;
        return true;
    }

    /** True once the server has seen him stop: no keys or sprint sent, and no movement for two ticks. */
    public static boolean stopped(LocalPlayer player) {
        return lease > 0 && stillTicks >= 2 && player.position().equals(last) && AutoHooks.serverStill.getAsBoolean();
    }
}
