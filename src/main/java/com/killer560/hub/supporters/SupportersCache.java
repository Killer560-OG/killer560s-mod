package com.killer560.hub.supporters;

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
import java.util.UUID;

/** Last-good {@code GET /supporters} response, so a relay outage changes nothing across restarts. A network cache, not a setting. */
final class SupportersCache {

    private static final Logger LOGGER = ModLog.get("killer560smod-supporters");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-supporters-cache.json");

    private SupportersCache() {
    }

    record Loaded(int version, List<SupporterEntry> entries) {
    }

    static Loaded load() {
        if (!Files.exists(CONFIG_PATH)) return new Loaded(-1, List.of());
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            int version = ConfigJson.getInt(obj, "version", -1);
            List<SupporterEntry> out = new ArrayList<>();
            JsonArray arr = ConfigJson.getArray(obj, "supporters");
            if (arr != null) {
                for (JsonElement el : arr) {
                    try {
                        if (el == null || !el.isJsonObject()) continue;
                        JsonObject o = el.getAsJsonObject();
                        UUID uuid = UUID.fromString(ConfigJson.getString(o, "uuid", ""));
                        String name = ConfigJson.getString(o, "name", "");
                        float scale = ConfigJson.getFloat(o, "scale", 1.0f);
                        out.add(new SupporterEntry(uuid, name, scale, SupporterEntry.colorsFrom(o.get("colors")),
                                SupporterEntry.animationFrom(o.get("animation")),
                                com.killer560.hub.trail.TrailSpec.fromJson(o.get("trail")),
                                SupporterEntry.mobFrom(o.get("mob"))));
                    } catch (Exception badEntry) {
                        // one bad row must not lose the rest
                    }
                }
            }
            return new Loaded(version, List.copyOf(out));
        } catch (Exception e) {
            LOGGER.warn("[Supporters] Could not read {}: {}", CONFIG_PATH.getFileName(), e.toString());
            return new Loaded(-1, List.of());
        }
    }

    static void save(int version, List<SupporterEntry> entries) {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject obj = new JsonObject();
            obj.addProperty("note", "Cached GET /supporters response - a network cache, not a setting. "
                    + "Safe to delete; it refetches from the relay.");
            obj.addProperty("version", version);
            JsonArray arr = new JsonArray();
            for (SupporterEntry e : entries) {
                JsonObject o = new JsonObject();
                o.addProperty("uuid", e.uuid().toString());
                o.addProperty("name", e.rawName());
                o.addProperty("scale", e.scale());
                if (e.colors() != null) {
                    o.add("colors", SupporterEntry.colorsJson(e.colors()));
                }
                if (e.animation() != null) {
                    o.add("animation", SupporterEntry.animationJson(e.animation()));
                }
                if (e.trail() != null) {
                    o.add("trail", e.trail().toJson());
                }
                if (e.mob() != null) {
                    o.addProperty("mob", e.mob());
                }
                arr.add(o);
            }
            obj.add("supporters", arr);
            Files.writeString(CONFIG_PATH, GSON.toJson(obj), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[Supporters] Failed to save {}", CONFIG_PATH.getFileName(), e);
        }
    }
}
