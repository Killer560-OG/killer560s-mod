package com.killer560.hub.gui.tab;

import com.killer560.hub.connectedtextures.ConnectedTexturesConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Connected Textures: one switch, no per-block settings. */
public class ConnectedTexturesTab extends BaseTab {

    public ConnectedTexturesTab() {
        super("Connected Textures");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ConnectedTexturesConfig cfg = ConnectedTexturesConfig.getInstance();
        masterClosed(widgets, "Connected Textures", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild, contentX, contentY, contentWidth);
        return widgets;
    }
}
