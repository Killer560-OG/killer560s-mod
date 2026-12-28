package com.killer560.hub.hud;

import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.platform.Window;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.FeatureGuard;

public final class HudElementRegistry {

    private static final List<HudElement> ELEMENTS = new ArrayList<>();
    /** id -> the FIRST registered element with that id. */
    private static final java.util.Map<String, HudElement> BY_ID = new java.util.HashMap<>();
    /** Bumped on every register/unregister, so a per-frame caller can cache what it derives from {@link #all()}. */
    private static int version;

    private HudElementRegistry() {
    }

    /** Elements drawn only over a container (a menu overlay, a Start button). Edit HUD lists one only when it drew in the
     *  last {@link HudSeen#GRACE_MS}, whatever Show Unseen says. */
    private static final java.util.Set<String> CONTAINER_ONLY = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void markContainerOnly(String id) {
        CONTAINER_ONLY.add(id);
    }

    public static boolean isContainerOnly(String id) {
        return CONTAINER_ONLY.contains(id);
    }

    public static void register(HudElement element) {
        ELEMENTS.add(element);
        BY_ID.putIfAbsent(element.id(), element);
        version++;
    }

    /** Removes a previously registered element so it stops showing in the HUD editor and being rendered. */
    public static void unregister(String id) {
        ELEMENTS.removeIf(e -> e.id().equals(id));
        BY_ID.remove(id);
        version++;
        CLAMP_MEMOS.remove(id);
        FAILING.remove(id);
        HudSeen.forget(id);
    }

    public static List<HudElement> all() {
        return ELEMENTS;
    }

    /** Changes whenever the element list does. */
    public static int version() {
        return version;
    }

    /** @return the registered element with this id, or null. A map lookup: per-frame layers call it every frame. */
    public static HudElement byId(String id) {
        return BY_ID.get(id);
    }

    /**
     * Top-left position to draw {@code element} at. A position the player has NOT saved is clamped fully on screen on
     * every resolve (not persisted, so it tracks window and GUI-scale changes). A saved position is returned untouched
     * unless its box is 100% outside the screen; then it is pulled back into view, again without persisting.
     */
    public static int[] resolvePosition(HudElement element) {
        return resolvePosition(element, resolveScale(element));
    }

    /** {@code scale} is {@link #resolveScale}, passed in by {@link #drawAt}, which needs it too. */
    private static int[] resolvePosition(HudElement element, float scale) {
        int[] laid;
        try {
            laid = element.layoutPosition();
        } catch (RuntimeException e) {
            FeatureGuard.caught("HUD element " + element.id() + " position", e);
            laid = null; // a broken layout falls back to the saved position rather than breaking the HUD
        }
        return laid != null ? laid : ownPosition(element, scale);
    }

    /** {@link #resolvePosition} without the element's {@link HudElement#layoutPosition()}: its saved (or default)
     *  position, clamped as usual. For a layoutPosition() that starts from where the element would otherwise be. */
    public static int[] ownPosition(HudElement element) {
        return ownPosition(element, resolveScale(element));
    }

    private static int[] ownPosition(HudElement element, float scale) {
        HudConfig cfg = HudConfig.getInstance();
        int[] pos = cfg.savedPosition(element.id());
        if (pos == null) {
            // Never dragged. Defaults are NOT multiplied (several are computed from the live screen size) and are clamped
            // here. The memo answers an unchanged default without building the int[] getPosition every frame.
            try {
                return memoisedClamp(element, element.defaultX(), element.defaultY(), null, scale);
            } catch (RuntimeException e) {
                FeatureGuard.caught("HUD element " + element.id() + " size", e);
                return new int[]{element.defaultX(), element.defaultY()};
            }
        }
        try {
            // Auto Scale: a saved position is in BASELINE GUI pixels and drawn at that times the factor. Where the factor
            // is not 1 the scaled box is clamped fully on screen (memoized, no per-frame width() calls); at factor 1 a
            // deliberate half-off-screen placement is kept.
            float f = AutoScale.current();
            if (f != 1.0f) {
                return memoisedClamp(element, Math.round(pos[0] * f), Math.round(pos[1] * f), null, scale);
            }
            return rescueIfInvisible(element, pos);
        } catch (RuntimeException e) {
            FeatureGuard.caught("HUD element " + element.id() + " size", e);
            return pos;
        }
    }

    /** Inverse of the Auto Scale step in {@link #resolvePosition} ({@code saved * factor}): what the HUD editor
     *  stores for a box dropped at screen {@code x,y}. Identity when Auto Scale is off or the factor is 1. */
    public static int[] toSaved(int x, int y) {
        float f = AutoScale.current();
        return f == 1.0f ? new int[]{x, y} : new int[]{toSaved(x, f), toSaved(y, f)};
    }

    /**
     * The saved value that draws back at exactly {@code screen} ({@code Math.round(saved * f) == screen}) when one
     * exists, else the nearest. Above factor 1 not every screen pixel is reachable, so the rounded value's neighbors are tried too.
     */
    static int toSaved(int screen, float f) {
        int s = Math.round(screen / f);
        int best = s;
        int bestErr = Math.abs(Math.round(s * f) - screen);
        for (int c = s - 1; c <= s + 1 && bestErr > 0; c++) {
            int err = Math.abs(Math.round(c * f) - screen);
            if (err < bestErr) {
                best = c;
                bestErr = err;
            }
        }
        return best;
    }

    /**
     * Memo for the never-dragged (unsaved-position) clamp path, so an element whose feature is off does not rebuild its
     * line lists through {@code width()}/{@code height()} every frame.
     * <p>
     * The clamp result changes only with the raw position, scale, screen size (compared exactly) or the element's own
     * measured size (re-measured at most once per {@link #CLAMP_REFRESH_MS}, and not at all while the element has not
     * drawn recently, see {@link HudSeen}).
     */
    private static final class ClampMemo {
        int rawX;
        int rawY;
        float scale;
        int screenW;
        int screenH;
        int[] result;
        long measuredAtMs;
    }

    private static final long CLAMP_REFRESH_MS = 250L;

    private static final java.util.Map<String, ClampMemo> CLAMP_MEMOS = new java.util.HashMap<>();

    /** {@code pos} may be null: the Auto Scale path allocates the array only when the memo misses. */
    private static int[] memoisedClamp(HudElement element, int rawX, int rawY, int[] pos, float scale) {
        Minecraft client = Minecraft.getInstance();
        Window window = client == null ? null : client.getWindow();
        if (window == null) {
            return pos != null ? pos : new int[]{rawX, rawY};
        }
        // Read straight off the window: screenSize() allocated an array per element per frame.
        int screenW = window.getGuiScaledWidth();
        int screenH = window.getGuiScaledHeight();
        ClampMemo memo = CLAMP_MEMOS.get(element.id());
        if (memo != null && memo.rawX == rawX && memo.rawY == rawY && memo.scale == scale
                && memo.screenW == screenW && memo.screenH == screenH
                // Within the TTL nothing needs re-measuring; beyond it, only a live element (or one previewed in the
                // HUD editor) can have changed size.
                && (System.currentTimeMillis() - memo.measuredAtMs < CLAMP_REFRESH_MS
                    || (!editorOpen() && !HudSeen.drawnRecently(element.id())))) {
            return memo.result;
        }
        if (memo == null) {
            memo = new ClampMemo();
            CLAMP_MEMOS.put(element.id(), memo);
        }
        if (pos == null) {
            pos = new int[]{rawX, rawY};
        }
        memo.rawX = rawX;
        memo.rawY = rawY;
        memo.scale = scale;
        memo.screenW = screenW;
        memo.screenH = screenH;
        memo.measuredAtMs = System.currentTimeMillis();
        memo.result = clampIntoScreen(element, pos, new int[]{screenW, screenH});
        return memo.result;
    }

    /** Elements whose last draw threw, by id. */
    private static final java.util.Map<String, DrawFailure> FAILING = new java.util.HashMap<>();

    /**
     * Draws {@code element} in game at its HUD-editor position and scale: push, translate, scale, render, pop. A throw
     * from the element never takes the HUD frame down: see {@link DrawFailure}.
     */
    public static void drawAt(net.minecraft.client.gui.GuiGraphicsExtractor graphics, HudElement element) {
        if (element == null || CoversHud.active()) {
            return;
        }
        DrawFailure failing = FAILING.isEmpty() ? null : FAILING.get(element.id());
        if (failing != null && failing.resting()) {
            return;
        }
        if (com.killer560.hub.perfprobe.PerfProbe.ENABLED) {
            com.killer560.hub.perfprobe.PerfProbe.enterHud(); // debug-only per-element timer
        }
        // Stutter attribution (Performance HUD): this element's share of the frame, only while measured.
        long stutterT0 = com.killer560.hub.util.ModCallbackTimes.active ? System.nanoTime() : 0L;
        graphics.pose().pushMatrix();
        try {
            float scale = resolveScale(element);
            int[] pos = resolvePosition(element, scale);
            graphics.pose().translate(pos[0], pos[1]);
            graphics.pose().scale(scale, scale);
            HudTextStyle.drawBackground(graphics, element);
            element.render(graphics, 0, 0);
            if (failing != null) {
                FAILING.remove(element.id());
            }
        } catch (Throwable t) {
            FAILING.put(element.id(), DrawFailure.of(failing, "HUD element", element.id(), t));
        } finally {
            graphics.pose().popMatrix();
            if (com.killer560.hub.perfprobe.PerfProbe.ENABLED) {
                com.killer560.hub.perfprobe.PerfProbe.exitHud(element, element.id());
            }
            if (stutterT0 != 0L) {
                com.killer560.hub.util.ModCallbackTimes.add(
                        com.killer560.hub.util.ModCallbackTimes.hudSlot(element, element.id()), stutterT0);
            }
        }
    }

    /** The scale {@code element} is DRAWN at: its own scale times the global HUD scale times Auto Scale. Draw sites, the
     *  clamp and the editor's box all use this so they measure the same box. */
    public static float resolveScale(HudElement element) {
        return elementScale(element) * HudConfig.getInstance().getEffectiveGlobalScale();
    }

    /** The element's own stored scale, without the global multiplier - what the HUD editor scrolls and saves. */
    public static float elementScale(HudElement element) {
        try {
            float laid = element.layoutScale();
            if (laid > 0f) {
                return laid; // a layout's shared scale (see HudElement#layoutScale)
            }
        } catch (RuntimeException e) {
            // a broken layout falls back to the saved scale, as resolvePosition does for its position
            FeatureGuard.caught("HUD element " + element.id() + " scale", e);
        }
        float fallback;
        try {
            fallback = element.defaultScale();
        } catch (RuntimeException e) {
            FeatureGuard.caught("HUD element " + element.id() + " scale", e);
            fallback = 1.0f;
        }
        return HudConfig.getInstance().getScale(element.id(), fallback);
    }

    /** Scaled on-screen size of {@code element}: {width, height}. */
    private static int[] scaledSize(HudElement element) {
        float scale = resolveScale(element);
        return new int[]{
                Math.max(1, Math.round(element.width() * scale)),
                Math.max(1, Math.round(element.height() * scale))};
    }

    private static boolean editorOpen() {
        Minecraft client = Minecraft.getInstance();
        return client != null && McCompat.screen(client) instanceof HudEditorScreen;
    }

    private static int[] screenSize() {
        Minecraft client = Minecraft.getInstance();
        Window window = client == null ? null : client.getWindow();
        return window == null ? null : new int[]{window.getGuiScaledWidth(), window.getGuiScaledHeight()};
    }

    /** Moves the box so the whole of it is inside the screen; a box larger than the screen pins to the top/left. */
    private static int[] clampIntoScreen(HudElement element, int[] pos) {
        int[] screen = screenSize();
        return screen == null ? pos : clampIntoScreen(element, pos, screen);
    }

    private static int[] clampIntoScreen(HudElement element, int[] pos, int[] screen) {
        int[] size = scaledSize(element);
        int x = Math.max(0, Math.min(pos[0], screen[0] - size[0]));
        int y = Math.max(0, Math.min(pos[1], screen[1] - size[1]));
        return x == pos[0] && y == pos[1] ? pos : new int[]{x, y};
    }

    /** Leaves a saved position alone unless not one pixel of the box is on screen any more. */
    private static int[] rescueIfInvisible(HudElement element, int[] pos) {
        Minecraft client = Minecraft.getInstance();
        Window window = client == null ? null : client.getWindow();
        if (window == null) {
            return pos;
        }
        // Top-left corner on screen means at least that pixel is visible: skip width()/height() on this per-frame path.
        if (pos[0] >= 0 && pos[0] < window.getGuiScaledWidth() && pos[1] >= 0 && pos[1] < window.getGuiScaledHeight()) {
            return pos;
        }
        int[] screen = screenSize();
        int[] size = scaledSize(element);
        boolean visible = pos[0] < screen[0] && pos[0] + size[0] > 0 && pos[1] < screen[1] && pos[1] + size[1] > 0;
        return visible ? pos : clampIntoScreen(element, pos);
    }

    /** Whether {@code element}'s own setting is on; an exception counts as yes so a broken check cannot make an element
     *  uneditable. Only half of what the HUD editor asks; the other half is {@link HudSeen}. */
    public static boolean isEnabledInSettings(HudElement element) {
        try {
            return element.isEnabledInSettings();
        } catch (Throwable t) {
            FeatureGuard.caught("HUD element " + element.id() + " switch", t);
            return true;
        }
    }
}
