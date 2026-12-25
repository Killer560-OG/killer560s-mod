package com.killer560.hub.loadoutkeybinds;

import com.killer560.hub.util.ModPaths;

/** Persisted Wardrobe Keybinds settings: nine slot keys. */
public final class WardrobeKeybindsConfig extends KeyMenuConfig {

    private static WardrobeKeybindsConfig instance;

    private static final java.nio.file.Path FILE = ModPaths.config("killer560smod-wardrobekeybinds.json");

    private WardrobeKeybindsConfig() {
        super(FILE, 9);
    }

    public static WardrobeKeybindsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        WardrobeKeybindsConfig fresh = new WardrobeKeybindsConfig();
        fresh.read();
        instance = fresh;
    }
}
