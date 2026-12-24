package com.killer560.hub.carrytracker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.SkyblockGate;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Carry Tracker settings, {@code killer560smod-carrytracker.json}. The carries themselves are records (shared store). */
public final class CarryTrackerConfig {

    /** A client as older versions kept it here, until {@link CarryTracker} moves it into the records. */
    record OldClient(String name, int runs) {
    }

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-carrytracker.json");
    private static CarryTrackerConfig instance;

    private boolean enabled = false;
    private boolean hud = false;
    private boolean finishedAlert = false;
    private boolean removeWhenDone = false;
    private final List<OldClient> oldClients = new ArrayList<>();
    /** Bumped by the switches, so the HUD rebuilds its rows. */
    private volatile int rev;

    private static final BoolFields<CarryTrackerConfig> BOOLS = new BoolFields<CarryTrackerConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("hud", false, c -> c.hud, (c, v) -> c.hud = v)
            .add("finishedAlert", false, c -> c.finishedAlert, (c, v) -> c.finishedAlert = v)
            .add("removeWhenDone", false, c -> c.removeWhenDone, (c, v) -> c.removeWhenDone = v);

    private CarryTrackerConfig() {
    }

    public static CarryTrackerConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        CarryTrackerConfig cfg = new CarryTrackerConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
            // Before these had switches they came with the tracker.
            cfg.hud |= cfg.enabled && !obj.has("hud");
            cfg.finishedAlert |= cfg.enabled && !obj.has("finishedAlert");
            int runs = obj.get("defaultRuns") != null && obj.get("defaultRuns").isJsonPrimitive()
                    ? obj.get("defaultRuns").getAsInt() : 5;
            if (obj.get("tracked") instanceof JsonArray arr) {
                for (JsonElement e : arr) {
                    JsonObject o = e.isJsonObject() ? e.getAsJsonObject() : null;
                    String name = o == null ? e.getAsString() : o.get("name").getAsString();
                    cfg.oldClients.add(new OldClient(name, Math.max(1, o != null && o.has("runs") ? o.get("runs").getAsInt() : runs)));
                }
            }
        }
        instance = cfg;
    }

    public synchronized void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        if (!oldClients.isEmpty()) {
            JsonArray arr = new JsonArray();
            for (OldClient c : oldClients) {
                JsonObject o = new JsonObject();
                o.addProperty("name", c.name());
                o.addProperty("runs", c.runs());
                arr.add(o);
            }
            obj.add("tracked", arr);
        }
        ConfigJson.write(CONFIG_PATH, obj);
    }

    synchronized List<OldClient> takeOldClients() {
        List<OldClient> out = List.copyOf(oldClients);
        oldClients.clear();
        return out;
    }

    public boolean isEnabled() { return enabled && SkyblockGate.allows(); }

    public boolean getEnabledRaw() { return enabled; }

    public void setEnabled(boolean v) { enabled = v; rev++; }

    public boolean isHud() { return hud; }

    public void setHud(boolean v) { hud = v; rev++; }

    public boolean isFinishedAlert() { return finishedAlert; }

    public void setFinishedAlert(boolean v) { finishedAlert = v; }

    public boolean isRemoveWhenDone() { return removeWhenDone; }

    public void setRemoveWhenDone(boolean v) { removeWhenDone = v; }

    public int rev() { return rev; }
}
