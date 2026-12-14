package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.qol.PickupLogConfig;
import com.killer560.hub.qol.PickupLogFeature;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Item Pickup Log settings - see {@link PickupLogFeature}. */
public class PickupLogTab extends BaseTab {

    public PickupLogTab() {
        super("Item Pickup Log");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        PickupLogConfig cfg = PickupLogConfig.getInstance();
        if (masterClosed(w, "Item Pickup Log", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth)) {
            return w;
        }
        int y = contentY + 24;
        int half = (contentWidth - 4) / 2;
        int colB = contentX + half + 4;
        w.add(onOffButton("Show Removed Items", cfg::isShowRemoved, cfg::setShowRemoved, cfg::save, null,
                contentX, y, half, 18));
        w.add(onOffButton("Count Menu Moves", cfg::isCountMenuMoves, cfg::setCountMenuMoves, cfg::save, null,
                colB, y, half, 18));
        y += 22;
        w.add(onOffButton("Show Item Icon", cfg::isShowIcon, cfg::setShowIcon, cfg::save, requestRebuild,
                contentX, y, half, 18));
        if (cfg.isShowIcon() || isSearchScan()) {
            w.add(onOffButton("Hide Item Name", cfg::isHideName, cfg::setHideName, cfg::save, null,
                    colB, y, half, 18));
        }
        y += 22;
        w.add(steppedSlider(contentX, y, half, 18, Component.literal("Show For: " + cfg.getShowForSec() + " s"),
                PickupLogConfig.MIN_SHOW, PickupLogConfig.MAX_SHOW, cfg.getShowForSec(), 1,
                v -> cfg.setShowForSec((int) v), () -> Component.literal("Show For: " + cfg.getShowForSec() + " s"),
                cfg::save));
        w.add(steppedSlider(colB, y, half, 18, Component.literal("Max Lines: " + cfg.getMaxLines()),
                PickupLogConfig.MIN_LINES, PickupLogConfig.MAX_LINES, cfg.getMaxLines(), 1,
                v -> cfg.setMaxLines((int) v), () -> Component.literal("Max Lines: " + cfg.getMaxLines()),
                cfg::save));
        y += 22;
        w.add(swatchRow(contentX, y, half, "Pickup Text Color", cfg.getTextColor(), PickupLogConfig.DEFAULT_TEXT_COLOR,
                c -> {
                    cfg.setTextColor(c);
                    cfg.save();
                }));
        w.add(SettingsButtonWidget.builder(Component.literal("Clear Pickup Log"), btn -> PickupLogFeature.reset())
                .bounds(colB, y, half, 18).build());
        hudTextRows(w, PickupLogFeature.HUD.id(), "", false, contentX, contentWidth);
        return w;
    }
}
