package com.killer560.hub.streamer;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Cheat build only (every answer is {@code false} on legit): {@code /streamer} toggles it. {@link Option#DISABLE_CHEATS}
 * refuses every automated action; {@link Option#HIDE_CHEAT_UI} keeps cheats running. Both hide the cheat tabs and the
 * word "cheat" from the GUI.
 */
public final class StreamerMode {

    public enum Option {
        DISABLE_CHEATS("Disable cheats"),
        HIDE_CHEAT_UI("Hide cheat UI, keep cheats running");

        public final String label;

        Option(String label) {
            this.label = label;
        }

        public Option next() { return values()[(ordinal() + 1) % values().length]; }
    }

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-streamer.json");

    private static volatile boolean active;
    private static volatile Option option = Option.HIDE_CHEAT_UI;
    private static volatile boolean loaded;

    private StreamerMode() {
    }

    /** Hot path (menu frames, action gate): a plain volatile read once loaded. */
    private static void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    private static synchronized void load() {
        if (loaded) return;
        try {
            readFile();
        } finally {
            loaded = true; // after the read, so a reader that sees it also sees the values
        }
    }

    /** Rereads from defaults, so a file a profile removed reads as off ({@code ProfileManager.reloadAllConfigs}). */
    public static synchronized void reload() {
        active = false;
        option = Option.HIDE_CHEAT_UI;
        try {
            readFile();
        } finally {
            loaded = true;
        }
    }

    private static void readFile() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || !Files.exists(CONFIG_PATH)) return;
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            active = ConfigJson.getBool(obj, "active", false);
            option = ConfigJson.getEnum(obj, "option", Option.class, Option.HIDE_CHEAT_UI);
        } catch (Exception e) {
            active = false;
        }
    }

    private static synchronized void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("active", active);
        obj.addProperty("option", option.name());
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public static boolean active() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return false;
        ensureLoaded();
        return active;
    }

    /** Automated actions are refused: on, with the Disable cheats option. */
    public static boolean disablesCheats() { return active() && option == Option.DISABLE_CHEATS; }

    /** The cheat parts of the GUI are hidden: on, with either option. */
    public static boolean hidesCheatUi() { return active(); }

    public static Option option() {
        ensureLoaded();
        return option;
    }

    public static void setOption(Option value) {
        ensureLoaded();
        option = value == null ? Option.HIDE_CHEAT_UI : value;
        save();
    }

    public static boolean toggle() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return false;
        ensureLoaded();
        active = !active;
        save();
        return active;
    }
}
