package com.killer560.hub.storagesearch;

import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Per-key time a Storage Overlay page was last closed (its cache stores none). A key with no entry falls back
 *  to the cache file's modified time, shown as "before" so it never claims to be fresher than it is. */
public final class StorageSearchTimestamps {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH =
            ModPaths.config("killer560smod-storagesearch-timestamps.json");
    private static final Path OVERLAY_CACHE_PATH =
            ModPaths.config("killer560smod-storageoverlay-cache.json");

    private static final Map<String, Long> TIMES = new HashMap<>();
    private static boolean loaded = false;

    private StorageSearchTimestamps() {
    }

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        if (!Files.exists(PATH)) return;
        try {
            JsonObject obj = JsonParser.parseString(Files.readString(PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String key : obj.keySet()) {
                TIMES.put(key, ConfigJson.getLong(obj, key, -1L));
            }
        } catch (Exception ignored) {
        }
    }

    public static void mark(String key, long timeMs) {
        ensureLoaded();
        TIMES.put(key, timeMs);
        Map<String, Long> snapshot = new HashMap<>(TIMES);
        StorageSearchDiskWriter.write(PATH, () -> {
            JsonObject obj = new JsonObject();
            for (Map.Entry<String, Long> e : snapshot.entrySet()) {
                obj.addProperty(e.getKey(), e.getValue());
            }
            return GSON.toJson(obj);
        });
    }

    /** @return the recorded time for {@code key}, or -1 if none recorded. */
    public static long get(String key) {
        ensureLoaded();
        Long t = TIMES.get(key);
        return t == null ? -1L : t;
    }

    /** @return the Storage Overlay cache file's last-modified time, or -1 if it doesn't exist. */
    public static long overlayCacheFileTime() {
        try {
            return Files.exists(OVERLAY_CACHE_PATH) ? Files.getLastModifiedTime(OVERLAY_CACHE_PATH).toMillis() : -1L;
        } catch (Exception e) {
            return -1L;
        }
    }

    /** "just now" / "5m ago" / "3h ago" / "2d ago". */
    public static String ago(long timeMs) {
        long diff = Math.max(0, System.currentTimeMillis() - timeMs);
        long min = diff / 60_000L;
        if (min < 1) return "just now";
        if (min < 60) return min + "m ago";
        long hours = min / 60;
        return hours < 48 ? hours + "h ago" : (hours / 24) + "d ago";
    }
}
