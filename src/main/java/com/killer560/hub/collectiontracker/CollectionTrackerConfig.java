package com.killer560.hub.collectiontracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Collection Tracker settings ({@code killer560smod-collectiontracker.json}): the switch, the mode, up to {@link #MAX_SELECTED} picked collection ids in pick order, and Show Rate. */
public final class CollectionTrackerConfig {

    public static final int MAX_SELECTED = 30;
    public static final int RECENT_MIN = 10, RECENT_MAX = 300;
    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-collectiontracker.json");

    private static CollectionTrackerConfig instance;

    private boolean enabled = false;
    private boolean showRate = true;
    private boolean onlyRecent = false;
    private int recentSeconds = 60;
    /** Null until chosen: anything collected while nothing is picked, else the picks. */
    private Boolean anything;
    private final List<String> selected = new ArrayList<>();

    private CollectionTrackerConfig() {
    }

    public static CollectionTrackerConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        CollectionTrackerConfig cfg = new CollectionTrackerConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", cfg.enabled);
            cfg.showRate = ConfigJson.getBool(obj, "showRate", cfg.showRate);
            cfg.onlyRecent = ConfigJson.getBool(obj, "onlyRecent", cfg.onlyRecent);
            // Set the field, never the setter: it calls selectionChanged, which needs the instance this load has not stored yet.
            cfg.recentSeconds = Math.max(RECENT_MIN, Math.min(RECENT_MAX,
                    ConfigJson.getInt(obj, "recentSeconds", cfg.recentSeconds)));
            JsonArray arr = ConfigJson.getArray(obj, "selected");
            if (arr != null) {
                for (JsonElement e : arr) {
                    if (e.isJsonPrimitive() && cfg.selected.size() < MAX_SELECTED && !cfg.selected.contains(e.getAsString())) {
                        cfg.selected.add(e.getAsString());
                    }
                }
            }
            if (obj.has("anything")) {
                cfg.anything = ConfigJson.getBool(obj, "anything", false);
            } else if (!cfg.selected.isEmpty()) {
                cfg.anything = false;
            }
        }
        instance = cfg;
        CollectionTracker.selectionChanged();
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("showRate", showRate);
        obj.addProperty("onlyRecent", onlyRecent);
        obj.addProperty("recentSeconds", recentSeconds);
        JsonArray arr = new JsonArray();
        selected.forEach(arr::add);
        obj.add("selected", arr);
        if (anything != null) obj.addProperty("anything", anything);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled && com.killer560.hub.util.SkyblockGate.allows(); }

    public boolean isEnabledRaw() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isShowRate() { return showRate; }

    public void setShowRate(boolean showRate) {
        this.showRate = showRate;
        CollectionTracker.selectionChanged();
    }

    public boolean isOnlyRecent() { return onlyRecent; }

    public void setOnlyRecent(boolean onlyRecent) {
        this.onlyRecent = onlyRecent;
        CollectionTracker.selectionChanged();
    }

    public int getRecentSeconds() { return recentSeconds; }

    public void setRecentSeconds(int seconds) {
        recentSeconds = Math.max(RECENT_MIN, Math.min(RECENT_MAX, seconds));
        CollectionTracker.selectionChanged();
    }

    /** True: track every collection item gained. False: only the picks. */
    public boolean isAnything() { return anything == null ? selected.isEmpty() : anything; }

    public void setAnything(boolean anything) {
        this.anything = anything;
        CollectionTracker.selectionChanged();
    }

    public List<String> getSelected() { return selected; }

    public boolean isSelected(String id) { return selected.contains(id); }

    public void setSelected(String id, boolean on) {
        if (id == null || id.isBlank()) return;
        if (anything == null) anything = false;
        if (!on) {
            selected.remove(id);
        } else if (!selected.contains(id) && selected.size() < MAX_SELECTED) {
            selected.add(id);
        }
        CollectionTracker.selectionChanged();
    }
}
