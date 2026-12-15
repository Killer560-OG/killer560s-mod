package com.killer560.hub.gui.tab;

import com.killer560.hub.maxor.MaxorConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Maxor Aggro Sphere settings, see {@link com.killer560.hub.maxor.MaxorAggroSphere}. Default OFF. */
public class MaxorAggroSphereTab extends BaseTab {

    public MaxorAggroSphereTab() {
        super("Maxor Aggro Sphere");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        MaxorConfig cfg = MaxorConfig.getInstance();
        widgets.add(onOffButton("Aggro Sphere", cfg::getAggroSphereRaw, cfg::setAggroSphere, cfg::save, null,
                contentX, contentY, contentWidth, 20));
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int col2X = contentX + colW + gap;
        int y = contentY + 26;
        widgets.add(MaxorTab.toggle(contentX, y, colW, "Aggro Through Walls", cfg::isAggroThroughWalls, cfg::setAggroThroughWalls));
        widgets.add(MaxorTab.toggle(col2X, y, colW, "Aggro Match Theme", cfg::isAggroTheme, cfg::setAggroTheme));
        y += 22;
        widgets.add(MaxorTab.colorButton(contentX, y, colW, "Aggro Color", cfg.getAggroColor(),
                MaxorConfig.DEFAULT_AGGRO_COLOR, cfg::setAggroColor));
        widgets.add(MaxorTab.colorButton(col2X, y, colW, "Aggro Color (You Closest)", cfg.getAggroSelfColor(),
                MaxorConfig.DEFAULT_AGGRO_SELF_COLOR, cfg::setAggroSelfColor));
        dependents(widgets, requestRebuild, "Aggro Sphere", cfg.getAggroSphereRaw(), "*");
        return widgets;
    }
}
