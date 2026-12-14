package com.killer560.hub.gui.tab;

import com.killer560.hub.loadoutkeybinds.KeyMenuConfig;
import com.killer560.hub.loadoutkeybinds.WardrobeKeybindsConfig;

/** Wardrobe Keybinds settings: the Loadout Keybinds tab for Hypixel's Wardrobe menu. */
public class WardrobeKeybindsTab extends KeyMenuTab {

    public WardrobeKeybindsTab() {
        super("Wardrobe Keybinds");
    }

    @Override
    KeyMenuConfig config() {
        return WardrobeKeybindsConfig.getInstance();
    }

    @Override
    String openLabel() {
        return "Open Wardrobe";
    }

    @Override
    void open() {
        com.killer560.hub.util.ServerCommands.toServer("wardrobe");
    }
}
