package com.killer560.hub.social;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persisted Party Time Tracker ("Best Friends" / {@code /bestfriends}) SETTINGS: the toggle plus the menu's sort and
 * filter prefs. Off by default.
 * <p>
 * The accumulated per-player time/run data is NOT here: it lives in {@link BestFriendsStore}, because
 * {@code profiles.ProfileManager} overwrites every {@code killer560smod-*.json} setting file and switching profiles
 * must never replace it.
 */
public final class BestFriendsConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-bestfriends.json");

    public enum SortMode {
        TIME("Time Together"), RUNS("Dungeon Runs"), NAME("Name");

        public final String label;

        SortMode(String label) {
            this.label = label;
        }

        public SortMode next() {
            SortMode[] all = values();
            return all[(ordinal() + 1) % all.length];
        }

        public SortMode previous() {
            SortMode[] all = values();
            return all[(all.length + ordinal() - 1) % all.length];
        }
    }

    private static BestFriendsConfig instance;

    private boolean enabled = false;
    private SortMode sortMode = SortMode.TIME;
    /** Menu filter: true = only show players with at least one dungeon run together. */
    private boolean dungeonOnlyFilter = false;

    private BestFriendsConfig() {
    }

    public static BestFriendsConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        if (!Files.exists(CONFIG_PATH)) {
            instance = new BestFriendsConfig();
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            BestFriendsConfig cfg = new BestFriendsConfig();
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.sortMode = ConfigJson.getEnum(obj, "sortMode", SortMode.class, SortMode.TIME);
            cfg.dungeonOnlyFilter = ConfigJson.getBool(obj, "dungeonOnlyFilter", false);
            instance = cfg;
        } catch (Exception e) {
            instance = new BestFriendsConfig();
        }
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("sortMode", sortMode.name());
        obj.addProperty("dungeonOnlyFilter", dungeonOnlyFilter);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** Gated on Skyblock; also the master switch for whether {@link BestFriendsTracker} accrues anything. */
    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    /** Ungated stored value, for the tab's toggle label and for gating the tracker. */
    public boolean getEnabledRaw() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public SortMode getSortMode() { return sortMode; }

    public void setSortMode(SortMode sortMode) { this.sortMode = sortMode; }

    public boolean isDungeonOnlyFilter() { return dungeonOnlyFilter; }

    public void setDungeonOnlyFilter(boolean dungeonOnlyFilter) { this.dungeonOnlyFilter = dungeonOnlyFilter; }
}
