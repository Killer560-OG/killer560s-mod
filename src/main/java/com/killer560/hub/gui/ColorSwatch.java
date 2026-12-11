package com.killer560.hub.gui;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

/** Button label for a color setting - "Label: ■" with the square drawn in the setting's real color instead of the
 *  button's white text. */
public final class ColorSwatch {

    private ColorSwatch() {
    }

    public static MutableComponent label(String label, int argb) {
        return Component.literal(label + ": ").append(
                Component.literal("■").withStyle(Style.EMPTY.withColor(TextColor.fromRgb(argb & 0xFFFFFF))));
    }

    /** A color row: the label with its swatch, opening the color picker. */
    public static net.minecraft.client.gui.components.AbstractWidget button(String label, int argb, int defaultArgb,
            java.util.function.IntConsumer set, int x, int y, int w) {
        return SettingsButtonWidget.builder(label(label, argb), btn -> {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            com.killer560.hub.compat.McCompat.setScreen(client, new ColorPickerScreen(
                    com.killer560.hub.compat.McCompat.screen(client), label, argb, defaultArgb, set::accept));
        }).bounds(x, y, w, 18).build();
    }
}
