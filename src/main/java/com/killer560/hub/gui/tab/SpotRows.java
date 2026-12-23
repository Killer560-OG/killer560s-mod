package com.killer560.hub.gui.tab;

import com.killer560.hub.f7spots.SpotList;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** The two-column rows the F7/M7 spot cards are made of; each returns the next row's y. */
final class SpotRows {

    static final int GAP = 4;

    private SpotRows() {
    }

    static int pair(List<AbstractWidget> widgets, Runnable save, int x, int y, int w,
                    String left, BooleanSupplier getLeft, Consumer<Boolean> setLeft,
                    String right, BooleanSupplier getRight, Consumer<Boolean> setRight) {
        int half = (w - GAP) / 2;
        widgets.add(BaseTab.onOffButton(left, getLeft, setLeft, save, null, x, y, half, 18));
        widgets.add(BaseTab.onOffButton(right, getRight, setRight, save, null, x + half + GAP, y, w - half - GAP, 18));
        return y + 22;
    }

    /** The player's own spots: a button that saves one and, once there is one, a button that deletes the newest. */
    static int own(List<AbstractWidget> widgets, String addLabel, Runnable add, SpotList<?> spots, Runnable save,
                   Runnable rebuild, int x, int y, int w) {
        int saved = spots.all().size();
        boolean any = saved > 0 || BaseTab.isSearchScan();
        int half = (w - GAP) / 2;
        widgets.add(SettingsButtonWidget.builder(Component.literal(addLabel), btn -> {
            add.run();
            rebuild.run();
        }).bounds(x, y, any ? half : w, 18).build());
        if (any) {
            widgets.add(SettingsButtonWidget.builder(Component.literal("Remove Last Spot: " + saved + " saved"), btn -> {
                spots.removeLast();
                save.run();
                rebuild.run();
            }).bounds(x + half + GAP, y, w - half - GAP, 18).build());
        }
        return y + 22;
    }
}
