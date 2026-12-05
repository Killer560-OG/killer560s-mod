package com.killer560.hub.mining.chmap;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Settings and saved waypoints for the Crystal Hollows Map tab. Ships OFF; waypoints start empty. Not cheat-gated:
 * opening the map and setting a travel-target marker never sends an interaction or moves the player (see
 * {@link CrystalHollowsMapScreen}).
 */
public final class CrystalHollowsMapConfig {

    private static final Logger LOGGER = ModLog.get("killer560smod-chmap");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-chmap.json");

    public static final float MIN_NAME_SIZE = 0.5f;
    public static final float MAX_NAME_SIZE = 2f;

    private static CrystalHollowsMapConfig instance;

    /** Bumped on every load and save, so the map's cached layout knows a setting or waypoint changed. */
    private static volatile int version;

    private boolean enabled = false;

    /** Sharing, with its own switch under the map (not the mod-wide sharing settings); turning send off still lets him receive. Both default ON. */
    private boolean shareWaypoints = true;
    private boolean receiveWaypoints = true;

    /** Draw a border round each discovered structure, and a waypoint for it: two separate switches. */
    private boolean showBorders = true;
    private boolean showStructureWaypoints = true;

    /** The map as a movable HUD element while in the Crystal Hollows, and the zone quadrants tinted on both views. */
    private float hudNameSize = 1f;
    private boolean showZones = true;
    /** The structures' names beside their markers on the HUD too. */
    private boolean hudNames = true;
    private final List<CrystalHollowsWaypoint> waypoints = new ArrayList<>();

    private CrystalHollowsMapConfig() {
    }

    public static CrystalHollowsMapConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        version++;
        instance = new CrystalHollowsMapConfig();
        if (!Files.exists(CONFIG_PATH)) {
            return;
        }
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            instance.enabled = ConfigJson.getBool(obj, "enabled", false);
            instance.shareWaypoints = ConfigJson.getBool(obj, "shareWaypoints", true);
            instance.receiveWaypoints = ConfigJson.getBool(obj, "receiveWaypoints", true);
            instance.showBorders = ConfigJson.getBool(obj, "showBorders", true);
            instance.showStructureWaypoints = ConfigJson.getBool(obj, "showStructureWaypoints", true);
            instance.hudNameSize = Math.max(MIN_NAME_SIZE, Math.min(MAX_NAME_SIZE, ConfigJson.getFloat(obj, "hudNameSize", 1f)));
            instance.showZones = ConfigJson.getBool(obj, "showZones", true);
            instance.hudNames = ConfigJson.getBool(obj, "hudNames", true);
            JsonArray arr = ConfigJson.getArray(obj, "waypoints");
            if (arr != null) {
                for (JsonElement e : arr) {
                    if (e == null || !e.isJsonObject()) {
                        continue;
                    }
                    JsonObject w = e.getAsJsonObject();
                    instance.waypoints.add(new CrystalHollowsWaypoint(
                            ConfigJson.getString(w, "name", "Waypoint"),
                            ConfigJson.getDouble(w, "x", 0),
                            ConfigJson.getDouble(w, "y", 0),
                            ConfigJson.getDouble(w, "z", 0),
                            ConfigJson.getInt(w, "color", 0)));
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Couldn't read {} - starting fresh", CONFIG_PATH, e);
            instance = new CrystalHollowsMapConfig();
        }
    }

    public void save() {
        version++;
        try {
            JsonObject obj = new JsonObject();
            obj.addProperty("enabled", enabled);
            obj.addProperty("shareWaypoints", shareWaypoints);
            obj.addProperty("receiveWaypoints", receiveWaypoints);
            obj.addProperty("showBorders", showBorders);
            obj.addProperty("showStructureWaypoints", showStructureWaypoints);
            obj.addProperty("hudNameSize", hudNameSize);
            obj.addProperty("showZones", showZones);
            obj.addProperty("hudNames", hudNames);
            JsonArray arr = new JsonArray();
            for (CrystalHollowsWaypoint w : waypoints) {
                JsonObject o = new JsonObject();
                o.addProperty("name", w.name);
                o.addProperty("x", w.x);
                o.addProperty("y", w.y);
                o.addProperty("z", w.z);
                o.addProperty("color", w.color);
                arr.add(o);
            }
            obj.add("waypoints", arr);
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(obj), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("Couldn't save {}", CONFIG_PATH, e);
        }
    }

    public boolean isEnabledRaw() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        com.killer560.hub.util.FeatureBits.changed();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isShareWaypoints() {
        return shareWaypoints;
    }

    public void setShareWaypoints(boolean value) {
        this.shareWaypoints = value;
    }

    public boolean isReceiveWaypoints() {
        return receiveWaypoints;
    }

    public void setReceiveWaypoints(boolean value) {
        this.receiveWaypoints = value;
    }

    public boolean isShowBorders() {
        return showBorders;
    }

    public void setShowBorders(boolean value) {
        this.showBorders = value;
    }

    public boolean isShowStructureWaypoints() {
        return showStructureWaypoints;
    }

    public void setShowStructureWaypoints(boolean value) {
        this.showStructureWaypoints = value;
    }

    public boolean isHudNames() {
        return hudNames;
    }

    public void setHudNames(boolean value) {
        this.hudNames = value;
    }

    /** Size of the area and waypoint names on the HUD map. */
    public float getHudNameSize() {
        return hudNameSize;
    }

    public void setHudNameSize(float v) {
        this.hudNameSize = Math.max(MIN_NAME_SIZE, Math.min(MAX_NAME_SIZE, v));
    }

    public boolean isShowZones() {
        return showZones;
    }

    public void setShowZones(boolean value) {
        this.showZones = value;
    }

    /** Changes on every load and save (see {@link #version}). */
    public static int version() {
        return version;
    }

    public List<CrystalHollowsWaypoint> getWaypoints() {
        return waypoints;
    }

    public void addWaypoint(CrystalHollowsWaypoint waypoint) {
        waypoints.add(waypoint);
    }

    /** Removes waypoint {@code i}; false when there is none. */
    public boolean removeWaypoint(int i) {
        if (i < 0 || i >= waypoints.size()) {
            return false;
        }
        waypoints.remove(i);
        return true;
    }
}
