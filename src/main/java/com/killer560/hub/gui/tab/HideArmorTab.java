package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.hidearmor.HideArmorConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Hide Armor: whose worn armor is not drawn, and which of the four slots. Rendering only. */
public class HideArmorTab extends BaseTab {

    public HideArmorTab() {
        super("Hide Armor");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        HideArmorConfig cfg = HideArmorConfig.getInstance();
        if (masterClosed(widgets, "Hide Armor", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild, contentX, contentY, contentWidth)) {
            return widgets;
        }
        int x = contentX + 12;
        int w = contentWidth - 12;
        int y = contentY + 24;
        widgets.add(SettingsButtonWidget.cycleEnum(() -> Component.literal("Hide On: " + cfg.getTarget().label),
                cfg::getTarget, cfg::setTarget, cfg::save).bounds(x, y, w, 20).build());
        y += 24;
        widgets.add(onOffButton("Helmet", cfg::isHelmet, cfg::setHelmet, cfg::save, null, x, y, w, 18));
        y += 22;
        widgets.add(onOffButton("Chestplate", cfg::isChestplate, cfg::setChestplate, cfg::save, null, x, y, w, 18));
        y += 22;
        widgets.add(onOffButton("Leggings", cfg::isLeggings, cfg::setLeggings, cfg::save, null, x, y, w, 18));
        y += 22;
        widgets.add(onOffButton("Boots", cfg::isBoots, cfg::setBoots, cfg::save, null, x, y, w, 18));
        return widgets;
    }
}
