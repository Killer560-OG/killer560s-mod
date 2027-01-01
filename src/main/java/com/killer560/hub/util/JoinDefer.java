package com.killer560.hub.util;

import com.killer560.hub.compat.McCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;

/**
 * Heavy background jobs (floor-graph warm-up, AH scan and index) wait here until the world is up and no level-loading screen
 * has been open for {@link #SETTLE_MS}, so they never compete with chunk loading on a join (joindefer-1130: ~30 s on
 * "Loading terrain..." while all three ran). Any thread; a job just asks {@link #settled()} each time it would start.
 */
public final class JoinDefer {
    public static final long SETTLE_MS = 2000;
    private static Object lastLevel;
    private static long freeSince;

    private JoinDefer() {
    }

    public static boolean settled() {
        Minecraft mc = Minecraft.getInstance();
        return settled(mc == null || mc.player == null ? null : mc.level,
                mc != null && loading(mc), System.currentTimeMillis());
    }

    /** In no world and joining none: what a menu opened from the title screen asks for has nothing to compete with. */
    public static boolean noWorld() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.level == null && !loading(mc);
    }

    /** A check can come before the client has its gui; that counts as still loading. */
    private static boolean loading(Minecraft mc) {
        if (mc.gui == null) return true;
        Screen s = McCompat.screen(mc);
        return s instanceof LevelLoadingScreen || s instanceof ProgressScreen || s instanceof ConnectScreen;
    }

    /** The rule with its inputs given (the testkit's way in): {@code level} null = not in a world. */
    public static synchronized boolean settled(Object level, boolean loadingScreen, long nowMs) {
        if (level == null || loadingScreen) {
            lastLevel = null;
            return false;
        }
        if (level != lastLevel) {
            lastLevel = level;
            freeSince = nowMs;
        }
        return nowMs - freeSince >= SETTLE_MS;
    }
}
