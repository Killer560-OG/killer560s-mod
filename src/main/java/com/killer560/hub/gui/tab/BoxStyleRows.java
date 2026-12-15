package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.util.BoxStyle;
import com.killer560.hub.util.BoxStyles;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.List;

/** The shared Box Style + Fill Opacity row of a card whose world box style lives in {@link BoxStyles}. */
public final class BoxStyleRows {

    private BoxStyleRows() {
    }

    /** Adds the row at {@code y} (style left, fill opacity right) and returns the next row's y. */
    public static int add(List<AbstractWidget> widgets, BoxStyles.Key key, int x, int y, int width) {
        int half = (width - 4) / 2;
        widgets.add(SettingsButtonWidget.cycling(styleText(key), (btn, dir) -> {
            key.setStyle(SettingsButtonWidget.step(key.style(), dir));
            BoxStyles.save();
            btn.setMessage(styleText(key));
        }).bounds(x, y, half, 18).build());
        widgets.add(BaseTab.normSlider(x + half + 4, y, width - half - 4, 18, () -> "Fill Opacity: " + key.fillOpacity() + "%",
                key.fillOpacity() / 100.0, v -> key.setFillOpacity((int) Math.round(v * 100)), BoxStyles::save));
        return y + 22;
    }

    public static Component styleText(BoxStyles.Key key) {
        BoxStyle s = key.style();
        return Component.literal("Box Style: §6" + s.label);
    }
}
