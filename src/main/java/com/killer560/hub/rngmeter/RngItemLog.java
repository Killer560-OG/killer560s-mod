package com.killer560.hub.rngmeter;

import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.util.ConfigJson;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Record of every RNG Meter reward item discovered by scanning a menu, keyed by menu title with any "(1/2) " page
 * marker stripped so all pages of a floor accumulate together. Saved sorted to the shared store's
 * {@code rng-item-log.json}.
 */
public final class RngItemLog {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final Map<String, Map<String, Long>> LOG = new ConcurrentHashMap<>();

    private RngItemLog() {
    }

    public static synchronized void load() {
        LOG.clear();
        try {
            JsonObject root = SharedRecords.load(SharedRecords.file(RecordCatalog.RNG_ITEM_LOG));
            for (String group : root.keySet()) {
                JsonObject items = ConfigJson.getObject(root, group);
                if (items == null) continue;
                Map<String, Long> groupMap = new ConcurrentHashMap<>();
                for (String name : items.keySet()) {
                    long value = ConfigJson.getLong(items, name, Long.MIN_VALUE);
                    if (value != Long.MIN_VALUE) groupMap.put(name, value);
                }
                LOG.put(group, groupMap);
            }
        } catch (Exception ignored) {
        }
    }

    /** Merges scanned items into a group (overwriting known names) and saves. */
    public static synchronized void merge(String group, Map<String, Long> items) {
        if (items.isEmpty()) return;
        Map<String, Long> groupMap = LOG.computeIfAbsent(group, k -> new ConcurrentHashMap<>());
        groupMap.putAll(items);
        save();
    }

    /** Drops rewards Hypixel no longer lists in {@code group}: everything outside {@code names}. */
    public static synchronized void retain(String group, java.util.Set<String> names) {
        Map<String, Long> groupMap = LOG.get(group);
        if (groupMap != null && groupMap.keySet().retainAll(names)) save();
    }

    public static Map<String, Long> get(String group) { return LOG.getOrDefault(group, Map.of()); }

    /** One background writer: merge() runs on the render thread. The map is copied under the lock; the last write wins. */
    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-rngmeter-log-writer");
        t.setDaemon(true);
        return t;
    });

    private static void save() {
        Map<String, Object> sorted = new TreeMap<>();
        for (var entry : LOG.entrySet()) {
            sorted.put(entry.getKey(), new TreeMap<>(entry.getValue()));
        }
        JsonObject root = GSON.toJsonTree(sorted).getAsJsonObject();
        com.killer560.hub.shared.SharedFile target = SharedRecords.file(RecordCatalog.RNG_ITEM_LOG);
        WRITER.execute(() -> SharedRecords.save(target, root));
    }
}
