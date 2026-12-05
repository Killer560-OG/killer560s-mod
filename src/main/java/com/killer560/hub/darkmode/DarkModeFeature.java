package com.killer560.hub.darkmode;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Dark Mode: ONE black fill at Opacity % over the whole GUI area, drawn once at the very end of the GUI frame by
 * {@code mixin/DarkModeGuiMixin} (after the HUD, screen, tooltips, toasts and debug overlay), so everything darkens at one even
 * level and opening a screen never changes it.
 */
public final class DarkModeFeature {

    /** Frames filled, for the testkit (2950-2953). */
    public static int frameFills;

    private DarkModeFeature() {
    }

    /** Called once per GUI frame by the mixin. */
    public static void frameFill(GuiGraphicsExtractor graphics) {
        DarkModeConfig cfg = DarkModeConfig.getInstance();
        if (!cfg.isEnabled()) {
            return;
        }
        int alpha = Math.round(cfg.getOpacity() * 255f / 100f);
        graphics.fill(0, 0, graphics.guiWidth(), graphics.guiHeight(), alpha << 24);
        frameFills++;
    }
}
