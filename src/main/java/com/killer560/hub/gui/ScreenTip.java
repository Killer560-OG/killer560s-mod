package com.killer560.hub.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The menu-styled hover box the mod's own screens draw for a button description (the color picker, the screenshot editor). */
public final class ScreenTip {

    private ScreenTip() {
    }

    /** Gives a control on one of the mod's own screens {@code text} as its hover description; returns it. */
    public static <T extends net.minecraft.client.gui.components.AbstractWidget> T tip(T widget, String text) {
        widget.setTooltip(net.minecraft.client.gui.components.Tooltip.create(HoverText.vanilla(text)));
        return widget;
    }

    /** Draws {@code text}'s hover box next to the mouse, kept on screen; call after the widgets so it is on top. */
    public static void draw(GuiGraphicsExtractor graphics, String text, int mouseX, int mouseY, int screenW, int screenH) {
        ScreenChrome.tooltipNear(graphics, text, mouseX, mouseY, screenW, screenH, 0, MenuStyle.OR);
    }
}
