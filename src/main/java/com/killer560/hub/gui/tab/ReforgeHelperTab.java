package com.killer560.hub.gui.tab;

import com.killer560.hub.reforge.ReforgeHelperConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Reforge Helper settings - see {@code reforge.ReforgeHelperFeature}. */
public class ReforgeHelperTab extends BaseTab {

    public ReforgeHelperTab() {
        super("Reforge Helper");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ReforgeHelperConfig cfg = ReforgeHelperConfig.getInstance();
        int y = contentY;
        widgets.add(onOffButton("Reforge Helper", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth, 20));
        y += 24;
        if (!cfg.isEnabledRaw() && !isSearchScan()) {
            return widgets;
        }
        widgets.add(com.killer560.hub.gui.ColorSwatch.button("Wanted Color", cfg.getColor(), ReforgeHelperConfig.DEFAULT_COLOR,
                argb -> {
                    cfg.setColor(argb);
                    cfg.save();
                }, contentX, y, contentWidth));
        y += 24;
        y = SlotStyleRows.add(widgets, com.killer560.hub.util.SlotHighlights.Layer.REFORGE, contentX, y, contentWidth);
        return widgets;
    }
}
