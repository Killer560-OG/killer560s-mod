package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.ConfigJson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Keeps {@link SimFloorLayout}'s recent-rooms memory across restarts; separate because that class has no Minecraft or Fabric classes under it. */
public final class SimRecencyStore {

    private static final Path PATH =
            ModPaths.config("killer560smod-sim-recent.json");

    private static boolean loaded;

    private SimRecencyStore() {
    }

    /** Loads the saved memory into the generator, once per session. */
    public static synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        if (!Files.exists(PATH)) return;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            Map<String, Double> saved = new HashMap<>();
            for (Map.Entry<String, JsonElement> e : o.entrySet()) {
                saved.put(e.getKey(), e.getValue().getAsDouble());
            }
            SimFloorLayout.restoreRecency(saved);
        } catch (Exception ignored) {
            // Unreadable file: start with no memory.
        }
    }

    /** Writes the generator's memory out. Called after each generated floor. */
    public static synchronized void save() {
        JsonObject o = new JsonObject();
        for (Map.Entry<String, Double> e : SimFloorLayout.recencySnapshot().entrySet()) {
            o.addProperty(e.getKey(), Math.round(e.getValue() * 1000.0) / 1000.0);
        }
        ConfigJson.write(PATH, o);
    }
}
