package com.killer560.hub.hud;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.util.SlotBox;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;

import java.util.List;

/** Hovering a row of a value list beside a container lights the slots that row stands for, in the theme's accent. */
public final class RowHover {

    private static Object screen;
    private static List<Integer> lit = List.of();

    private RowHover() {
    }

    /** The row under the mouse in a list of equal rows starting {@code pad} down the element's box, else -1. */
    public static int row(ContainerOverlayElement e, int pad, int lineHeight, int rows, double mx, double my) {
        if (e == null || !e.hits(mx, my)) {
            return -1;
        }
        int row = (int) Math.floor(((my - e.drawnY()) / e.drawnScale() - pad) / lineHeight);
        return row >= 0 && row < rows ? row : -1;
    }

    /** Called every frame the list is drawn; {@code covered}: the vanilla slots are hidden, their owner reads {@link #lit}. */
    public static void show(AbstractContainerScreen<?> s, GuiGraphicsExtractor g, List<Integer> slots, boolean covered) {
        screen = s;
        lit = slots;
        if (covered || slots.isEmpty()) {
            return;
        }
        AbstractContainerScreenAccessor acc = (AbstractContainerScreenAccessor) s;
        int accent = ThemeAccent.accent(0xFFFFAA00) & 0xFFFFFF;
        g.nextStratum();
        for (int i : slots) {
            if (i < s.getMenu().slots.size() && SlotHighlights.claim(SlotHighlights.Layer.ROW_HOVER, i)) {

                Slot slot = s.getMenu().slots.get(i);
                SlotBox.drawOver(g, acc.killer560smod$getLeftPos() + slot.x, acc.killer560smod$getTopPos() + slot.y,
                        0x60000000 | accent, 0xFF000000 | accent, SlotStyles.of(SlotHighlights.Layer.ROW_HOVER));
            }
        }
    }

    public static boolean lit(Object s, int slot) {
        return s == screen && lit.contains(slot);
    }

    public static List<Integer> slotsForTest() {
        return lit;
    }
}
