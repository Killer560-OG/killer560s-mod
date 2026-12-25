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
    /** Stream Safe card: All Features, and Only Certain Features (null until {@link #streamSafeOnly} decides it). */
    private static volatile boolean streamSafeAll;
    private static volatile Boolean streamSafeOnly;
    /** Group switches an older file had on, by category; turned into feature ticks on first use. */
    private static final boolean[] oldGroups = new boolean[3];
    private static final String[] GROUP_KEYS = {"streamSafeHud", "streamSafeBlocks", "streamSafeMobs"};
    /** The card's per-feature switches that are on, by {@code StreamSafeOverlay.Key} name. */
    private static final java.util.Set<String> streamSafeNames = java.util.concurrent.ConcurrentHashMap.newKeySet();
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
        streamSafeAll = false;
        streamSafeOnly = null;
        java.util.Arrays.fill(oldGroups, false);
        streamSafeNames.clear();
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
            streamSafeAll = ConfigJson.getBool(obj, "streamSafe", false);
            if (obj.has("streamSafeOnly")) streamSafeOnly = ConfigJson.getBool(obj, "streamSafeOnly", false);
            for (int i = 0; i < GROUP_KEYS.length; i++) oldGroups[i] = ConfigJson.getBool(obj, GROUP_KEYS[i], false);
            com.google.gson.JsonArray names = ConfigJson.getArray(obj, "streamSafeFeatures");
            if (names != null) names.forEach(e -> { if (e.isJsonPrimitive()) streamSafeNames.add(e.getAsString()); });
        } catch (Exception e) {
            active = false;
        }
    }

    private static synchronized void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("active", active);
        obj.addProperty("option", option.name());
        obj.addProperty("streamSafe", streamSafeAll);
        if (streamSafeOnly != null) obj.addProperty("streamSafeOnly", streamSafeOnly);
        for (int i = 0; i < GROUP_KEYS.length; i++) if (oldGroups[i]) obj.addProperty(GROUP_KEYS[i], true);
        com.google.gson.JsonArray names = new com.google.gson.JsonArray();
        streamSafeNames.stream().sorted().forEach(names::add);
        obj.add("streamSafeFeatures", names);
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

    public static boolean streamSafeAll() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return false;
        ensureLoaded();
        return streamSafeAll;
    }

    public static boolean streamSafeOnly() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return false;
        ensureLoaded();
        Boolean only = streamSafeOnly;
        return (only != null ? only : decideOnly()) && !streamSafeAll;
    }

    /** A file from before Only Certain Features: its groups become ticks, and any tick without All Features turns it on. */
    private static synchronized boolean decideOnly() {
        if (streamSafeOnly != null) return streamSafeOnly;
        boolean any = false;
        for (var f : com.killer560.hub.util.StreamSafeOverlay.features()) {
            if (oldGroups[f.category().ordinal()] && !f.get().getAsBoolean()) f.setAndSave().accept(true);
            any |= f.get().getAsBoolean();
        }
        java.util.Arrays.fill(oldGroups, false);
        streamSafeOnly = any && !streamSafeAll;
        if (any) save();
        return streamSafeOnly;
    }

    /** All Features overrides Only Certain Features, which comes back when All Features goes off. */
    public static void setStreamSafeAll(boolean v) {
        streamSafeOnly(); // an older file decides from All Features as it was
        streamSafeAll = v;
        save();
    }

    public static void setStreamSafeOnly(boolean v) {
        streamSafeOnly();
        streamSafeOnly = v;
        streamSafeAll &= !v;
        save();
    }

    public static boolean streamSafeFeature(String name) {
        ensureLoaded();
        return streamSafeNames.contains(name);
    }

    public static void setStreamSafeFeature(String name, boolean v) {
        ensureLoaded();
        if (v ? streamSafeNames.add(name) : streamSafeNames.remove(name)) save();
    }

    public static boolean toggle() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return false;
        ensureLoaded();
        active = !active;
        save();
        return active;
    }
}
