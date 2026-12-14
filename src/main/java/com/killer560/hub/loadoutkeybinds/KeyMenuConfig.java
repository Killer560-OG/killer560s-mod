package com.killer560.hub.loadoutkeybinds;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.Keys;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** The settings Loadout Keybinds and Wardrobe Keybinds share; off by default. */
public abstract class KeyMenuConfig {

    // Default keys: 1-9, 0, minus, equals, left to right.
    private static final int[] DEFAULT_KEYS = {
            Keys.NUM_1, Keys.NUM_2, Keys.NUM_3, Keys.NUM_4,
            Keys.NUM_5, Keys.NUM_6, Keys.NUM_7, Keys.NUM_8,
            Keys.NUM_9, Keys.NUM_0, Keys.MINUS, Keys.EQUAL
    };

    private final Path path;
    private boolean enabled = false;
    private int nextPageKey = Keys.RIGHT;
    private int previousPageKey = Keys.LEFT;
    /** A key that opens the menu from anywhere. -1 = unbound. */
    private int openKey = -1;
    /** Close the menu once a slot key's swap is confirmed. */
    private boolean autoClose = false;
    private final int[] slotKeys;
    private final LoadoutKeybindsConfig.Mode[] slotModes;

    KeyMenuConfig(Path path, int slots) {
        this.path = path;
        slotKeys = Arrays.copyOf(DEFAULT_KEYS, slots);
        slotModes = new LoadoutKeybindsConfig.Mode[slots];
        Arrays.fill(slotModes, LoadoutKeybindsConfig.Mode.ONLY_IN_MENU);
    }

    /** Reads the file into this fresh instance; a missing or broken file leaves the defaults. */
    final void read() {
        if (!Files.exists(path)) {
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            enabled = ConfigJson.getBool(obj, "enabled", false);
            nextPageKey = ConfigJson.getInt(obj, "nextPageKey", Keys.RIGHT);
            previousPageKey = ConfigJson.getInt(obj, "previousPageKey", Keys.LEFT);
            openKey = ConfigJson.getInt(obj, "openKey", -1);
            autoClose = ConfigJson.getBool(obj, "autoClose", false);
            JsonArray arr = ConfigJson.getArray(obj, "slotKeys");
            if (arr != null) {
                for (int i = 0; i < slotKeys.length && i < arr.size(); i++) {
                    try {
                        slotKeys[i] = arr.get(i).getAsInt();
                    } catch (Exception ignored) {
                        // Malformed element: keep that slot's default key.
                    }
                }
            }
            JsonArray modes = ConfigJson.getArray(obj, "slotModes");
            if (modes != null) {
                for (int i = 0; i < slotModes.length && i < modes.size(); i++) {
                    try {
                        slotModes[i] = LoadoutKeybindsConfig.Mode.valueOf(modes.get(i).getAsString());
                    } catch (Exception ignored) {
                        // Unknown or malformed: keep Only In Menu.
                    }
                }
            }
            readExtra(obj);
        } catch (Exception e) {
            // Unreadable: the defaults, and whatever was read before the failure.
        }
    }

    void readExtra(JsonObject obj) {
    }

    void writeExtra(JsonObject obj) {
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("nextPageKey", nextPageKey);
        obj.addProperty("previousPageKey", previousPageKey);
        obj.addProperty("openKey", openKey);
        obj.addProperty("autoClose", autoClose);
        writeExtra(obj);
        JsonArray arr = new JsonArray();
        for (int key : slotKeys) {
            arr.add(key);
        }
        obj.add("slotKeys", arr);
        JsonArray modes = new JsonArray();
        for (LoadoutKeybindsConfig.Mode mode : slotModes) {
            modes.add(mode.name());
        }
        obj.add("slotModes", modes);
        ConfigJson.write(path, obj);
    }

    public boolean isEnabled() {
        return enabled && com.killer560.hub.util.SkyblockGate.allows();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int slotCount() {
        return slotKeys.length;
    }

    public int getNextPageKey() {
        return nextPageKey;
    }

    public void setNextPageKey(int nextPageKey) {
        this.nextPageKey = nextPageKey;
    }

    public int getPreviousPageKey() {
        return previousPageKey;
    }

    public void setPreviousPageKey(int previousPageKey) {
        this.previousPageKey = previousPageKey;
    }

    public int getOpenKey() {
        return openKey;
    }

    public void setOpenKey(int openKey) {
        this.openKey = openKey;
    }

    public boolean isAutoClose() {
        return autoClose;
    }

    public void setAutoClose(boolean autoClose) {
        this.autoClose = autoClose;
    }

    public int getSlotKey(int index) {
        return slotKeys[index];
    }

    public void setSlotKey(int index, int key) {
        slotKeys[index] = key;
    }

    public LoadoutKeybindsConfig.Mode getSlotMode(int index) {
        return slotModes[index];
    }

    public void setSlotMode(int index, LoadoutKeybindsConfig.Mode mode) {
        slotModes[index] = mode == null ? LoadoutKeybindsConfig.Mode.ONLY_IN_MENU : mode;
    }
}
