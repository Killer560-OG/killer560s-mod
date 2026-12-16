package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.loadoutkeybinds.KeyMenuConfig;
import com.killer560.hub.loadoutkeybinds.LoadoutKeybindsConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.List;

/** Loadout Keybinds settings, see {@link com.killer560.hub.loadoutkeybinds.LoadoutKeybindsFeature}. */
public class LoadoutKeybindsTab extends KeyMenuTab {

    public LoadoutKeybindsTab() {
        super("Loadout Keybinds");
    }

    @Override
    KeyMenuConfig config() {
        return LoadoutKeybindsConfig.getInstance();
    }

    @Override
    String openLabel() {
        return "Open Loadouts";
    }

    @Override
    int extraRows(List<AbstractWidget> widgets, int x, int y, int width) {
        LoadoutKeybindsConfig cfg = LoadoutKeybindsConfig.getInstance();
        widgets.add(SettingsButtonWidget.builder(onOff("Highlight Selected Loadout", cfg.isHighlightSelected()), btn -> {
                    boolean now = !cfg.isHighlightSelected();
                    cfg.setHighlightSelected(now);
                    cfg.save();
                    btn.setMessage(onOff("Highlight Selected Loadout", now));
                }).bounds(x, y, width, 18).build());
        return SlotStyleRows.add(widgets, com.killer560.hub.util.SlotHighlights.Layer.LOADOUT, x, y + 24, width) + 2;
    }
}
