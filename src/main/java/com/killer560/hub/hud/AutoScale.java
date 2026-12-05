package com.killer560.hub.hud;

import com.killer560.hub.compat.McCompat;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Auto Scale (monitor): makes everything the mod draws take up the same FRACTION of the window on any monitor and at
 * any Minecraft GUI Scale. The baseline is 2560x1440 at GUI Scale 3, where the factor is exactly 1.0.
 * <p>
 * The GUI scale is divided out: a box {@code w} GUI pixels wide is {@code w * guiScale} real pixels, so keeping the
 * baseline fraction on a window of height {@code H} at GUI scale {@code g} needs {@code F = 3 * (H / 1440) / g}.
 * {@link Window#getGuiScale()} (the effective scale, not the option, which is 0 for Auto) is used so Minecraft's own
 * scaling is not applied twice.
 * <p>
 * The window ratio is {@code min(W / 2560, H / 1440)}: on an ultrawide height wins (factor stays 1.0); on a narrow
 * window width wins, so the 853x480 baseline layout always fits.
 * <p>
 * A factor within {@link #DEAD_BAND} of 1.0 is 1.0 (a non-integer scale softens the bitmap font), and it is never below
 * {@code 1 / guiScale}. The window's real framebuffer size is used, not the monitor's.
 */
public final class AutoScale {

    /** The baseline: a 2560x1440 monitor at GUI Scale 3. Factor 1.0 there by definition. */
    public static final int REFERENCE_WIDTH = 2560;
    public static final int REFERENCE_HEIGHT = 1440;
    public static final int REFERENCE_GUI_SCALE = 3;
    /** |factor - 1| below this snaps to exactly 1.0 (see the class comment). */
    public static final float DEAD_BAND = 0.06f;

    /** The factor each open mod screen was laid out with; the mouse and render pose must use THAT number. Weak so closed screens go. */
    private static final Map<Screen, Float> SCREEN_FACTORS = new WeakHashMap<>();

    private AutoScale() {
    }

    /** The pure scale math, with no Minecraft state: framebuffer size and the effective GUI scale in, factor out. */
    public static float factor(int framebufferWidth, int framebufferHeight, int guiScale) {
        if (framebufferWidth <= 0 || framebufferHeight <= 0 || guiScale <= 0) {
            return 1.0f;
        }
        double ratio = Math.min(framebufferWidth / (double) REFERENCE_WIDTH,
                framebufferHeight / (double) REFERENCE_HEIGHT);
        double f = REFERENCE_GUI_SCALE * ratio / guiScale;
        return Math.abs(f - 1.0) < DEAD_BAND ? 1.0f : (float) Math.max(f, 1.0 / guiScale);
    }

    /** The factor right now, or 1.0 when Auto Scale is off or there is no window yet. Cheap: four int reads. */
    public static float current() {
        if (!HudConfig.getInstance().isAutoScale()) {
            return 1.0f;
        }
        Minecraft client = Minecraft.getInstance();
        Window window = client == null ? null : client.getWindow();
        if (window == null) {
            return 1.0f;
        }
        return factor(window.getWidth(), window.getHeight(), window.getGuiScale());
    }

    /** The menus follow HUD Scale only inside this range: at 5% a menu would be unreadable and unclickable. */
    public static final float MENU_MIN_HUD_SCALE = 0.5f;
    public static final float MENU_MAX_HUD_SCALE = 3.0f;
    /** HUD Scale never makes a menu's layout canvas smaller than this, so the whole menu (ModScreen's panel plus its
     *  non-scrolling sidebar for the testing jar's 12 categories) stays on screen. */
    public static final int MENU_MIN_LAYOUT_WIDTH = 500;
    public static final int MENU_MIN_LAYOUT_HEIGHT = 430;
    /** How near a whole number of screen pixels per GUI pixel a menu factor must be to snap onto it (keeps font pixels crisp). */
    public static final float CRISP_SNAP = 0.15f;

    /**
     * The factor the mod's own screens are drawn at: Auto Scale times HUD Scale. At HUD Scale 100% this is exactly
     * {@link #current()}. Otherwise HUD Scale is held to {@link #MENU_MIN_HUD_SCALE}..{@link #MENU_MAX_HUD_SCALE}, growth
     * is capped where the canvas would drop under {@link #MENU_MIN_LAYOUT_WIDTH}x{@link #MENU_MIN_LAYOUT_HEIGHT}, a font
     * pixel is never smaller than a screen pixel, and a factor within {@link #CRISP_SNAP} of a whole number is snapped.
     */
    public static float menuFactor() {
        float base = current();
        float hud = HudConfig.getInstance().getGlobalScale();
        if (hud == 1.0f) {
            return base;
        }
        Minecraft client = Minecraft.getInstance();
        Window window = client == null ? null : client.getWindow();
        if (window == null) {
            return base;
        }
        return menuFactor(base, hud, window.getGuiScaledWidth(), window.getGuiScaledHeight(), window.getGuiScale());
    }

    /** {@link #menuFactor()}'s math with no Minecraft state, for the testkit. */
    public static float menuFactor(float base, float hudScale, int guiWidth, int guiHeight, int guiScale) {
        if (hudScale == 1.0f || guiWidth <= 0 || guiHeight <= 0 || guiScale <= 0) {
            return base;
        }
        float hud = Math.max(MENU_MIN_HUD_SCALE, Math.min(MENU_MAX_HUD_SCALE, hudScale));
        double f = base * hud;
        double fit = Math.min(guiWidth / (double) MENU_MIN_LAYOUT_WIDTH, guiHeight / (double) MENU_MIN_LAYOUT_HEIGHT);
        if (f > base && f > fit) {
            f = Math.max(base, fit);
        }
        double pixels = f * guiScale;
        double whole = Math.rint(pixels);
        if (whole >= 1 && Math.abs(pixels - whole) <= CRISP_SNAP) {
            // Snapping UP only where that still fits, or the snap itself could push a capped menu off screen.
            if (whole <= pixels || whole / guiScale <= Math.max(base, fit)) {
                f = whole / guiScale;
            }
        }
        return (float) Math.max(f, 1.0 / guiScale);
    }

    /**
     * Which screens are scaled: the mod's own (every screen class under {@code com.killer560.hub}). Vanilla screens the
     * mod only decorates scale through {@link HudElementRegistry#resolveScale}. The HUD editor stays unscaled: its boxes
     * ARE the in-game HUD.
     */
    public static boolean scalesScreen(Screen screen) {
        return screen != null && !(screen instanceof HudEditorScreen)
                && screen.getClass().getName().startsWith("com.killer560.hub.");
    }

    /** Called by the Screen mixin as it lays a screen out: decides and remembers that screen's factor. */
    public static float layoutFactor(Screen screen) {
        float f = scalesScreen(screen) ? menuFactor() : 1.0f;
        synchronized (SCREEN_FACTORS) {
            SCREEN_FACTORS.put(screen, f);
        }
        return f;
    }

    /** The factor {@code screen} was last laid out with; 1.0 if it never was (or is not one of ours). */
    public static float appliedFactor(Screen screen) {
        if (screen == null) {
            return 1.0f;
        }
        Float f;
        synchronized (SCREEN_FACTORS) {
            f = SCREEN_FACTORS.get(screen);
        }
        return f == null ? 1.0f : f;
    }

    /** True when {@code screen}'s layout is stale (Auto Scale toggled while it was open) and must be laid out again. */
    public static boolean needsRelayout(Screen screen) {
        float want = scalesScreen(screen) ? menuFactor() : 1.0f;
        return want != appliedFactor(screen);
    }

    /** The factor of whatever screen is open now, for converting the mouse into that screen's coordinates. */
    public static float openScreenFactor() {
        Minecraft client = Minecraft.getInstance();
        return client == null ? 1.0f : appliedFactor(McCompat.screen(client));
    }

    /** Screen-space size in GUI pixels divided by the factor, rounded UP so the scaled layout reaches the far edge. */
    public static int layoutSize(int guiPixels, float factor) {
        return factor == 1.0f || factor <= 0f ? guiPixels : (int) Math.ceil(guiPixels / factor);
    }
}
