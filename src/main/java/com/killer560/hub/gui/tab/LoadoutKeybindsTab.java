package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.loadoutkeybinds.KeyMenuConfig;
import com.killer560.hub.loadoutkeybinds.LoadoutKeybindsConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.List;

/** Loadout Keybinds settings, see {@link com.killer560.hub.loadoutkeybinds.LoadoutKeybindsFeature}. */
public class LoadoutKeybindsTab extends KeyMenuTab {

    /** The Open Loadouts button's label (the testkit presses it by this text). */
    public static final String OPEN_LOADOUTS_LABEL = "Open Loadouts";

    public LoadoutKeybindsTab() {
        super("Loadout Keybinds");
    }

    /** Sends {@code /loadouts} to the server; true if it went (false with no connection). */
    public static boolean openLoadouts() {
        return com.killer560.hub.util.ServerCommands.toServer("loadouts");
    }

    @Override
    KeyMenuConfig config() {
        return LoadoutKeybindsConfig.getInstance();
    }

    @Override
    String openLabel() {
        return OPEN_LOADOUTS_LABEL;
    }

    @Override
    void open() {
        openLoadouts();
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
        return y + 24;
    }
}
