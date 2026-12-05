package com.killer560.hub.hud;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;

/**
 * Default spots for the F7/M7 boss HUDs: one column on the RIGHT, under the status-effect icons and above the vanilla
 * sidebar (centered on the right edge, about y 200-340 at 540 GUI px high), clear of the left column where chat and the
 * Split Timers already sit:
 * <pre>
 *   y 56   Tick Timers (up to 3 lines)
 *   y 98   Maxor's Crystals (P1) / P3 Status (P3) - never on screen together
 *   y 350  Team Melody (P3), under the sidebar: its teammate rows (and boards) can run 120 px tall
 * </pre>
 * Only defaults: a position the player saved is never moved (the HUD editor's own rule).
 */
public final class F7HudSlots {

    /** The column's box: its left edge is this far from the screen's right edge. */
    static final int COLUMN_FROM_RIGHT = 170;
    public static final int TICK_TIMERS = 56;
    public static final int MAXOR_CRYSTALS = 98;
    public static final int P3_STATUS = 98;
    public static final int TEAM_MELODY = 350;

    private F7HudSlots() {
    }

    /** The column's x on the current screen (GUI pixels); 10 when no window is up yet. */
    public static int x(int slotY) {
        Minecraft client = Minecraft.getInstance();
        Window window = client == null ? null : client.getWindow();
        return window == null ? 10 : Math.max(10, window.getGuiScaledWidth() - COLUMN_FROM_RIGHT);
    }

    public static int y(int slotY) {
        return slotY;
    }
}
