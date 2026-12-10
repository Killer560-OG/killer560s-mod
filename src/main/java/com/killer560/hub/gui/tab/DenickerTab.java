package com.killer560.hub.gui.tab;

import com.killer560.hub.denicker.DenickerConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Denicker settings: the switch and the name tag marker. See {@link com.killer560.hub.denicker.DenickerFeature}. */
public class DenickerTab extends BaseTab {

    public DenickerTab() {
        super("Denicker");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        DenickerConfig cfg = DenickerConfig.getInstance();
        int y = contentY;
        if (masterClosed(widgets, "Denicker", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;
        widgets.add(onOffButton("Tag Nicked Players", cfg::isTagNames, cfg::setTagNames, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        return widgets;
    }
}
