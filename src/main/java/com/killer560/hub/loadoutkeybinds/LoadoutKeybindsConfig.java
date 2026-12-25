package com.killer560.hub.loadoutkeybinds;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;

/** Persisted Loadout Keybinds settings; see {@link LoadoutKeybindsFeature}. */
public final class LoadoutKeybindsConfig extends KeyMenuConfig {

    private static LoadoutKeybindsConfig instance;

    /** Highlight Selected Loadout. */
    private boolean highlightSelected = true;

    /** What each slot's key does; default {@link Mode#ONLY_IN_MENU}. */
    public enum Mode {
        ONLY_IN_MENU("Only In Menu"),
        OPEN_SWAP_CLOSE("Open, Swap, Close");

        private final String label;

        Mode(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private static final java.nio.file.Path FILE = ModPaths.config("killer560smod-loadoutkeybinds.json");

    private LoadoutKeybindsConfig() {
        super(FILE, 12);
    }

    public static LoadoutKeybindsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        LoadoutKeybindsConfig fresh = new LoadoutKeybindsConfig();
        fresh.read();
        instance = fresh;
    }

    @Override
    void readExtra(JsonObject obj) {
        highlightSelected = ConfigJson.getBool(obj, "highlightSelected", true);
    }

    @Override
    void writeExtra(JsonObject obj) {
        obj.addProperty("highlightSelected", highlightSelected);
    }

    public boolean isHighlightSelected() {
        return highlightSelected;
    }

    public void setHighlightSelected(boolean v) {
        highlightSelected = v;
    }
}
