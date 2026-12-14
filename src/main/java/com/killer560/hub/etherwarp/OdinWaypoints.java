package com.killer560.hub.etherwarp;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Reads Odin's dungeon waypoint export: room name to a list of {@code x, y, z, color "#RRGGBBAA", filled, depth, aabb,
 * title}, as JSON or as that JSON gzipped and Base64'd. Its room frame is ours (clay corner, absolute y). The bundled
 * Default set is a file of the same shape.
 */
public final class OdinWaypoints {

    private static final Logger LOGGER = ModLog.get("killer560smod-etherwarp");
    static final int MAX_CHARS = 2 * 1024 * 1024;

    private static Map<String, List<EtherwarpWaypoint>> defaults;

    private OdinWaypoints() {
    }

    /** The built-in set for a room, read from the jar on first use. */
    public static List<EtherwarpWaypoint> defaults(String room) {
        if (defaults == null) {
            try (InputStream in = OdinWaypoints.class.getResourceAsStream("/assets/killer560smod/etherwarp/default-waypoints.json")) {
                defaults = parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (Exception e) {
                LOGGER.error("[Etherwarp] The built-in waypoints could not be read", e);
                defaults = Map.of();
            }
        }
        return defaults.getOrDefault(room, List.of());
    }

    /** @throws IllegalArgumentException when {@code text} is not an export. */
    static Map<String, List<EtherwarpWaypoint>> parse(String text) {
        try {
            String json = text.strip();
            if (!json.startsWith("{")) {
                try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(Base64.getMimeDecoder().decode(json)))) {
                    byte[] bytes = in.readNBytes(MAX_CHARS + 1);
                    if (bytes.length > MAX_CHARS) {
                        throw new IOException("too large");
                    }
                    json = new String(bytes, StandardCharsets.UTF_8);
                }
            }
            Map<String, List<EtherwarpWaypoint>> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> room : JsonParser.parseString(json).getAsJsonObject().entrySet()) {
                List<EtherwarpWaypoint> list = new ArrayList<>();
                for (JsonElement el : room.getValue().getAsJsonArray()) {
                    JsonObject o = el.getAsJsonObject();
                    JsonObject p = o.has("blockPos") ? o.getAsJsonObject("blockPos") : o;
                    int n = list.size() + 1;
                    String title = o.has("title") && !o.get("title").isJsonNull() ? o.get("title").getAsString().strip() : "";
                    list.add(new EtherwarpWaypoint(null, title.isEmpty() ? "Waypoint " + n : title, room.getKey(),
                            (int) p.get("x").getAsDouble(), (int) p.get("y").getAsDouble(), (int) p.get("z").getAsDouble(), n,
                            look(o)));
                }
                if (!list.isEmpty()) {
                    out.put(room.getKey(), list);
                }
            }
            return out;
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("not an Odin waypoint export", e);
        }
    }

    private static EtherwarpWaypoint.Look look(JsonObject o) {
        if (!o.has("color") || !o.get("color").isJsonPrimitive()) {
            return null;
        }
        long rgba = Long.parseLong(o.get("color").getAsString().replace("#", ""), 16);
        float[] box = null;
        JsonObject a = o.has("aabb") ? o.getAsJsonObject("aabb") : null;
        if (a != null && a.has("minX")) {
            String[] keys = {"minX", "minY", "minZ", "maxX", "maxY", "maxZ"};
            float[] b = new float[6];
            boolean whole = true;
            for (int i = 0; i < 6; i++) {
                b[i] = a.get(keys[i]).getAsFloat();
                whole &= Math.abs(b[i] - (i < 3 ? 0 : 1)) < 0.01f;
            }
            box = whole ? null : b;
        }
        return new EtherwarpWaypoint.Look((int) (rgba >>> 8 | rgba << 24),
                o.has("filled") && o.get("filled").getAsBoolean(), !o.has("depth") || o.get("depth").getAsBoolean(), box);
    }
}
