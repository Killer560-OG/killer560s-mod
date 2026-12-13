package com.killer560.hub.gui.tab;

import com.killer560.hub.freecam.FreecamConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Freecam settings: the switch, camera speed, fly through blocks and where it starts. See {@link com.killer560.hub.freecam.FreecamFeature}. */
public class FreecamTab extends BaseTab {

    public FreecamTab() {
        super("Freecam");
    }

    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        FreecamConfig cfg = FreecamConfig.getInstance();
        int y = contentY;
        if (masterClosed(widgets, "Freecam", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;
        widgets.add(steppedSlider(contentX, y, contentWidth, 20, Component.literal("Speed: " + (int) cfg.getSpeed() + " blocks/s"),
                FreecamConfig.MIN_SPEED, FreecamConfig.MAX_SPEED, cfg.getSpeed(), 1, v -> cfg.setSpeed((float) v),
                () -> Component.literal("Speed: " + (int) cfg.getSpeed() + " blocks/s"), cfg::save));
        y += 26;
        widgets.add(onOffButton("Pass Through Blocks", cfg::isPassThroughBlocks, cfg::setPassThroughBlocks, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Start At Player", cfg::isStartAtPlayer, cfg::setStartAtPlayer, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        y += 22;
        widgets.add(onOffButton("Scroll Changes Speed", cfg::isScrollSpeed, cfg::setScrollSpeed, cfg::save,
                requestRebuild, contentX, y, contentWidth, 18));
        return widgets;
    }
}
