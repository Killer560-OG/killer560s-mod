package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.util.BoxStyle;
import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.List;

/** The Highlight Style row of a card whose menu slot highlight style lives in {@link SlotStyles}. */
public final class SlotStyleRows {

    private SlotStyleRows() {
    }

    /** Adds the full-width row at {@code y} and returns the next row's y. */
    public static int add(List<AbstractWidget> widgets, SlotHighlights.Layer layer, int x, int y, int width) {
        widgets.add(SettingsButtonWidget.cycling(text(layer), (btn, dir) -> {
            SlotStyles.set(layer, SettingsButtonWidget.step(SlotStyles.of(layer), dir));
            SlotStyles.save();
            btn.setMessage(text(layer));
        }).bounds(x, y, width, 18).build());
        return y + 22;
    }

    private static Component text(SlotHighlights.Layer layer) {
        BoxStyle s = SlotStyles.of(layer);
        return Component.literal("Slot Highlight Style: §6" + s.label);
    }
}
