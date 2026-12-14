package com.killer560.hub.hud;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.UiHooks;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

/**
 * Default spot of the buttons drawn on a container menu (Start Croesus / ETable / Auto Anvil, the two Reclaim buttons):
 * under the menu, else beside it, else above it; never over its slots or the Inventory Search bar.
 */
public final class ContainerButtonSpot {

    public static final int WIDTH = 110;
    public static final int HEIGHT = 20;
    /** The button whose dragged position the others follow until they are dragged themselves. */
    private static final String SHARED_ID = "croesus_start_button";
    private static final int GAP = 4;
    /** {left, top, width, height} of the last menu seen, for Edit HUD. */
    private static int[] last;

    private ContainerButtonSpot() {
    }

    /** {x, y} for button {@code n} of the {@code count} that show together. */
    public static int[] spot(String id, int n, int count) {
        Screen screen = McCompat.screen(Minecraft.getInstance());
        int[] m = menu(screen);
        HudElement self = HudElementRegistry.byId(id);
        float scale = self == null ? 1f : HudElementRegistry.resolveScale(self);
        int w = Math.round(WIDTH * scale);
        int h = Math.round(HEIGHT * scale);
        HudElement shared = HudElementRegistry.byId(SHARED_ID);
        if (!id.equals(SHARED_ID) && shared != null && HudConfig.getInstance().savedPosition(SHARED_ID) != null) {
            int[] p = HudElementRegistry.resolvePosition(shared).clone();
            p[0] += count == 1 ? 0 : n == 0 ? -(WIDTH / 2 + 3) : WIDTH / 2 + 3;
            if (p[0] + w <= m[0] || p[0] >= m[0] + m[2] || p[1] + h <= m[1] || p[1] >= m[1] + m[3]) {
                return p;
            }
        }
        int row = count * w + (count - 1) * GAP;
        int x = m[0] + (m[2] - row) / 2;
        int below = m[1] + m[3] + GAP;
        if (fits(screen, x, below, row, h, scale)) {
            return new int[]{x + n * (w + GAP), below};
        }
        int stack = count * h + (count - 1) * GAP;
        int y = Math.max(0, m[1] + m[3] - stack);
        for (int side : new int[]{m[0] + m[2] + GAP, m[0] - GAP - w}) {
            if (fits(screen, side, y, w, stack, scale)) {
                return new int[]{side, y + n * (h + GAP)};
            }
        }
        return new int[]{x + n * (w + GAP), Math.max(0, m[1] - GAP - h)};
    }

    /** The default own scale: 1, or smaller on a window so small that a full button fits neither under nor beside the menu. */
    public static float fitScale(int count) {
        Screen screen = McCompat.screen(Minecraft.getInstance());
        int[] m = menu(screen);
        float global = HudConfig.getInstance().getEffectiveGlobalScale();
        int w = Math.round(WIDTH * global);
        int h = Math.round(HEIGHT * global);
        int row = count * w + (count - 1) * GAP;
        int stack = count * h + (count - 1) * GAP;
        int side = Math.max(m[0], Minecraft.getInstance().getWindow().getGuiScaledWidth() - m[0] - m[2]) - GAP;
        if (side >= w || fits(screen, m[0] + (m[2] - row) / 2, m[1] + m[3] + GAP, row, h, global)
                || m[1] - GAP >= stack) {
            return 1f;
        }
        return Math.max(0.3f, side / (WIDTH * global));
    }

    private static int[] menu(Screen screen) {
        if (screen instanceof AbstractContainerScreen<?>) {
            AbstractContainerScreenAccessor a = (AbstractContainerScreenAccessor) screen;
            last = new int[]{a.killer560smod$getLeftPos(), a.killer560smod$getTopPos(),
                    a.killer560smod$getImageWidth(), a.killer560smod$getImageHeight()};
        }
        if (last != null) {
            return last;
        }
        var window = Minecraft.getInstance().getWindow(); // no menu seen yet: a double chest
        return new int[]{window.getGuiScaledWidth() / 2 - 88, window.getGuiScaledHeight() / 2 - 111, 176, 222};
    }

    private static boolean fits(Screen screen, int x, int y, int w, int h, float scale) {
        var window = Minecraft.getInstance().getWindow();
        int pad = (int) Math.ceil(3 * scale); // ContainerOverlayElement keeps 3 px clear of the search bar
        return x >= 0 && y >= 0 && x + w <= window.getGuiScaledWidth() && y + h <= window.getGuiScaledHeight()
                && UiHooks.keepAbove.y(screen, x, y, w + pad, h + pad) == y;
    }
}
