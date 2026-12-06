package com.killer560.hub.window;

import com.killer560.hub.windowlayout.WindowMonitors;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Borderless fullscreen: an undecorated window resized/positioned to cover the whole monitor,
 *  as opposed to Minecraft's own real-fullscreen (a dedicated exclusive video mode). Implemented
 *  with raw GLFW calls since {@link Window} has no borderless concept of its own.
 *  <p>
 *  <b>The one-pixel overhang.</b> A borderless window whose client area is <i>exactly</i> the monitor's
 *  video mode gets promoted by Windows' DWM to <i>direct flip</i>: the swap-chain is scanned out straight to the
 *  display and DWM stops compositing that region, which froze desktop-duplication screen recorders and hid the mouse
 *  pointer over the game. Making the window one pixel taller (or wider) than the monitor, with the extra row off the
 *  edge of the desktop, disqualifies the promotion. The visible coverage does not change. */
public final class WindowModeFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-window");

    /** Extra pixels pushed outside the monitor so DWM keeps compositing (see the class javadoc). */
    private static final int OVERHANG = 1;

    private static boolean appliedStartupState = false;

    /** What the real window is currently set to; a profile apply compares the reloaded config with it. */
    private static boolean borderless;

    private WindowModeFeature() {
    }

    /** Re-applies the saved borderless state once, on the first client tick after boot - the GLFW
     *  window isn't guaranteed to exist yet at {@code onInitializeClient()} time, but it always does
     *  by the first tick. */
    public static void tickApplyOnce(Minecraft client) {
        if (!appliedStartupState) {
            appliedStartupState = true;
            if (WindowModeConfig.getInstance().isBorderlessFullscreenEnabled()) {
                enable(client, true);
            }
        }
    }

    /** Profile switch ({@code ProfileManager#applyProfile}): after {@link WindowModeConfig#load()} picked up
     *  a different borderless setting, puts the real window into that state so the next toggle doesn't go
     *  the wrong way. Before the first tick has applied the startup state this does nothing - that tick
     *  reads the freshly loaded config itself. */
    public static void applyConfigAfterReload() {
        if (!appliedStartupState) return;
        Minecraft client = Minecraft.getInstance();
        boolean nowEnabled = WindowModeConfig.getInstance().isBorderlessFullscreenEnabled();
        if (nowEnabled == borderless) return;
        if (nowEnabled) {
            enable(client, false);
        } else {
            disable(client);
        }
    }

    public static void toggle() {
        Minecraft client = Minecraft.getInstance();
        WindowModeConfig cfg = WindowModeConfig.getInstance();
        if (cfg.isBorderlessFullscreenEnabled()) {
            cfg.setBorderlessFullscreenEnabled(false);
            cfg.save();
            disable(client);
        } else {
            cfg.setBorderlessFullscreenEnabled(true);
            cfg.save();
            enable(client, false);
        }
    }

    /** @param fromStartup true when re-applying the saved state on the first tick after boot. The window
     *  at that point is just Minecraft's default startup window, so it must not replace already-saved windowed bounds. */
    private static void enable(Minecraft client, boolean fromStartup) {
        borderless = true;
        Window window = client.getWindow();
        WindowModeConfig cfg = WindowModeConfig.getInstance();

        if (com.killer560.hub.compat.McWindow.isFullscreen(window)) {
            window.setWindowed(cfg.getSavedWindowedWidth(), cfg.getSavedWindowedHeight());
            // setWindowed leaves the separate actuallyFullscreen flag stale, so the next updateFullscreenIfChanged()
            // would run setMode() again and undo the borderless geometry applied below. Flush that sync here.
            window.updateFullscreenIfChanged();
        } else if ((!fromStartup || !cfg.hasSavedWindowedBounds()) && !coversMonitor(window, window.getWidth(), window.getHeight())) {
            // A window that already fills the monitor is not a windowed size worth coming back to.
            cfg.saveWindowedBounds(window.getX(), window.getY(), window.getWidth(), window.getHeight());
            cfg.save();
        }

        Monitor monitor = window.findBestMonitor();
        if (monitor == null) return;
        VideoMode mode = McCompat.currentMode(monitor);
        int[] rect = borderlessRect(McCompat.monitorX(monitor), McCompat.monitorY(monitor), mode.getWidth(), mode.getHeight());

        com.killer560.hub.compat.McWindow.setDecorated(window, false);
        com.killer560.hub.compat.McWindow.setWindowedBounds(window, rect[0], rect[1], rect[2], rect[3]);
        reapplyCursorState(client);
        LOGGER.info("Borderless ON: monitor {}x{} at {},{} -> window {}x{} at {},{} ({} overhang, composited)",
                mode.getWidth(), mode.getHeight(), McCompat.monitorX(monitor), McCompat.monitorY(monitor),
                rect[2], rect[3], rect[0], rect[1], OVERHANG > 0 ? OVERHANG + "px" : "no");
    }

    private static void disable(Minecraft client) {
        borderless = false;
        Window window = client.getWindow();
        WindowModeConfig cfg = WindowModeConfig.getInstance();

        int x = cfg.hasSavedWindowedBounds() ? cfg.getSavedWindowedX() : 100;
        int y = cfg.hasSavedWindowedBounds() ? cfg.getSavedWindowedY() : 100;
        int width = cfg.hasSavedWindowedBounds() ? cfg.getSavedWindowedWidth() : 854;
        int height = cfg.hasSavedWindowedBounds() ? cfg.getSavedWindowedHeight() : 480;
        // Nothing smaller was saved (or the saved size is the full monitor): come back as a normal window, 60% of
        // the monitor's width, 16:9, centered.
        Monitor monitor = window.findBestMonitor();
        if (monitor != null && (!cfg.hasSavedWindowedBounds() || coversMonitor(window, width, height))) {
            VideoMode mode = McCompat.currentMode(monitor);
            width = Math.max(854, Math.round(mode.getWidth() * 0.6f));
            height = Math.max(480, width * 9 / 16);
            x = McCompat.monitorX(monitor) + (mode.getWidth() - width) / 2;
            y = McCompat.monitorY(monitor) + (mode.getHeight() - height) / 2;
            cfg.saveWindowedBounds(x, y, width, height);
            cfg.save();
        }

        com.killer560.hub.compat.McWindow.setDecorated(window, true);
        com.killer560.hub.compat.McWindow.setWindowedBounds(window, x, y, width, height);
        reapplyCursorState(client);
        LOGGER.info("Borderless OFF: window {}x{} at {},{}", width, height, x, y);
    }

    /** Whether a {@code w x h} window is (nearly) the whole monitor it is on - 95% or more both ways. */
    private static boolean coversMonitor(Window window, int w, int h) {
        Monitor monitor = window.findBestMonitor();
        if (monitor == null) return false;
        VideoMode mode = McCompat.currentMode(monitor);
        return w >= mode.getWidth() * 0.95 && h >= mode.getHeight() * 0.95;
    }

    /** The window rect to use for borderless on the monitor {@code (mx, my, mw, mh)}: the monitor itself
     *  plus {@link #OVERHANG} pixels pushed off one edge of that monitor, chosen on the side where no other
     *  monitor is sitting so the sliver lands on empty desktop rather than over a neighboring screen.
     *  @return {x, y, width, height} */
    private static int[] borderlessRect(int mx, int my, int mw, int mh) {
        if (OVERHANG <= 0) return new int[]{mx, my, mw, mh};
        int o = OVERHANG;
        // bottom, right, top, left - first side with nothing next to it wins; bottom is the fallback.
        int[][] candidates = {
                {mx, my, mw, mh + o, mx, my + mh, mw, o},
                {mx, my, mw + o, mh, mx + mw, my, o, mh},
                {mx, my - o, mw, mh + o, mx, my - o, mw, o},
                {mx - o, my, mw + o, mh, mx - o, my, o, mh},
        };
        List<WindowMonitors.MonitorInfo> monitors;
        try {
            monitors = WindowMonitors.list();
        } catch (Throwable t) {
            monitors = List.of();
        }
        for (int[] c : candidates) {
            if (!occupied(monitors, mx, my, mw, mh, c[4], c[5], c[6], c[7])) return new int[]{c[0], c[1], c[2], c[3]};
        }
        int[] fallback = candidates[0];
        return new int[]{fallback[0], fallback[1], fallback[2], fallback[3]};
    }

    /** Whether any monitor other than {@code (mx, my, mw, mh)} overlaps the strip {@code (sx, sy, sw, sh)}. */
    private static boolean occupied(List<WindowMonitors.MonitorInfo> monitors, int mx, int my, int mw, int mh,
                                    int sx, int sy, int sw, int sh) {
        for (WindowMonitors.MonitorInfo m : monitors) {
            if (m.x() == mx && m.y() == my && m.width() == mw && m.height() == mh) continue;
            if (sx < m.x() + m.width() && m.x() < sx + sw && sy < m.y() + m.height() && m.y() < sy + sh) return true;
        }
        return false;
    }

    /** Re-applies the cursor mode after the window geometry changes: Minecraft only issues a GLFW cursor mode when its
     *  own {@code mouseGrabbed} flag flips, so a mode lost to a geometry change would never be corrected. */
    private static void reapplyCursorState(Minecraft client) {
        try {
            Window window = client.getWindow();
            boolean grabbed = client.mouseHandler.isMouseGrabbed() && McCompat.screen(client) == null;
            com.killer560.hub.compat.McWindow.reapplyMouseGrab(window, grabbed, client.mouseHandler.xpos(), client.mouseHandler.ypos());
        } catch (Throwable ignored) {
            // Never let a cursor fix-up break the window toggle itself.
        }
    }
}
