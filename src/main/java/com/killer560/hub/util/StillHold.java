package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;

import java.util.ArrayDeque;

/**
 * Holds a container CLOSE the mod sends while the server still has him moving, sprinting or sneaking, until its last input
 * and sprint are still ({@link AutoHooks#serverStill}); GrimAC's MultiActionsD (default config too) flags
 * a close sent that way, and Auto Close Chest sends one for a chest opened on the run with no screen to release the keys.
 * Chat and commands are NEVER held. The one
 * choke point is the head of {@code Connection.send} ({@link com.killer560.hub.util.mixin.StillHoldMixin}). Order is kept,
 * one held close leaves per {@link #GAP_TICKS} client ticks, bounded by {@link #CAP}.
 */
public final class StillHold {

    private static final int CAP = 32;
    private static final int GAP_TICKS = 10;
    private static final ArrayDeque<Packet<?>> HELD = new ArrayDeque<>();
    private static boolean releasing;
    private static int wait;

    private StillHold() {
    }

    /** Called at the head of {@code Connection.send}; true = this packet is held, cancel the send. */
    public static boolean hold(Packet<?> p) {
        if (releasing || !(p instanceof ServerboundContainerClosePacket)) {
            return false;
        }
        if (Minecraft.getInstance().player == null || (HELD.isEmpty() && AutoHooks.serverStill.getAsBoolean()) || HELD.size() >= CAP) {
            return false;
        }
        HELD.add(p);
        return true;
    }

    /** A close waits for a still tick: whoever drives his keys can let them go for one. */
    public static boolean holding() {
        return !HELD.isEmpty();
    }

    /**
     * A server-opened window (render thread, HEAD of handleOpenScreen) makes every held close stale: the server already
     * replaced the window it was for, and Hypixel closes whatever window is open on any close, so a late one shut the
     * next terminal.
     */
    public static void onServerOpen() {
        if (Minecraft.getInstance().isSameThread()) {
            HELD.clear();
        }
    }

    /**
     * A server close of window N (render thread, HEAD of handleContainerClose) makes a held close for N stale, and Hypixel
     * answers a close of a window it already shut with a close of its own that vanilla applies to whatever is open now.
     */
    public static void onServerClose(int containerId) {
        if (!HELD.isEmpty() && Minecraft.getInstance().isSameThread()) {
            HELD.removeIf(p -> ((ServerboundContainerClosePacket) p).getContainerId() == containerId);
        }
    }

    /** Client tick end: lets one held close go once the server has him still. */
    public static void tick(Minecraft mc) {
        boolean gap = wait > 0;
        if (gap) {
            wait--; // runs out with nothing held too: a close long after the last one waits only for stillness
        }
        if (HELD.isEmpty()) {
            return;
        }
        if (mc.player == null || mc.getConnection() == null) {
            HELD.clear();
            return;
        }
        if (gap || !AutoHooks.serverStill.getAsBoolean()) {
            return;
        }
        releasing = true;
        try {
            mc.getConnection().send(HELD.poll());
        } finally {
            releasing = false;
        }
        wait = GAP_TICKS;
    }
}
