package com.killer560.hub.players;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ConfigJson;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Persisted UUID -&gt; last-known-name cache backing {@link PlayerNames}. A network cache, not a setting; written only
 * through {@link PlayerNames}.
 */
final class PlayerNameCache {

    private static final Logger LOGGER = ModLog.get("killer560smod-players");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-playernames.json");

    /** Hard cap on entries; the oldest-refreshed are trimmed first. */
    static final int MAX_ENTRIES = 4096;
    /** How stale an unchanged name's timestamp may get before a sighting refreshes it (see {@link #put}). */
    static final long SEEN_REFRESH_MS = 10L * 60L * 1000L;

    private record Entry(String name, long updatedAtMs) {
    }

    private static volatile PlayerNameCache instance;

    private final Map<UUID, Entry> byUuid = new ConcurrentHashMap<>();
    /** Reverse index kept in step with {@link #byUuid} so {@link #uuidOf} is O(1) (read in per-frame lookups). */
    private final Map<String, UUID> byName = new ConcurrentHashMap<>();
    private volatile boolean dirty = false;

    private PlayerNameCache() {
    }

    static synchronized PlayerNameCache getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    static synchronized void load() {
        PlayerNameCache cache = new PlayerNameCache();
        if (Files.exists(CONFIG_PATH)) {
            try {
                JsonObject root = JsonParser.parseString(Files.readString(CONFIG_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
                JsonObject names = ConfigJson.getObject(root, "names");
                if (names != null) {
                    for (String rawUuid : names.keySet()) {
                        try {
                            UUID id = UUID.fromString(rawUuid);
                            JsonObject entry = ConfigJson.getObject(names, rawUuid);
                            String name = entry == null ? null : ConfigJson.getString(entry, "name", null);
                            long updatedAt = entry == null ? 0L : ConfigJson.getLong(entry, "updatedAt", 0L);
                            if (name != null && !name.isBlank()) {
                                cache.byUuid.put(id, new Entry(name, updatedAt));
                                cache.byName.put(name.toLowerCase(Locale.ROOT), id);
                            }
                        } catch (Exception badEntry) {
                            // one malformed UUID/entry must not lose the rest of the cache
                        }
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("[PlayerNames] Could not read {}: {}", CONFIG_PATH.getFileName(), e.toString());
            }
        }
        instance = cache;
    }

    synchronized void save() {
        try {
            trim();
            Files.createDirectories(CONFIG_PATH.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("note", "UUID -> last-known name cache shared by every feature that stores a "
                    + "player by UUID instead of IGN (Class Overrides, Leap Order, friends/bestfriends). Not a "
                    + "user setting - safe to delete, it just rebuilds from lookups.");
            JsonObject names = new JsonObject();
            for (Map.Entry<UUID, Entry> e : byUuid.entrySet()) {
                JsonObject entry = new JsonObject();
                entry.addProperty("name", e.getValue().name());
                entry.addProperty("updatedAt", e.getValue().updatedAtMs());
                names.add(e.getKey().toString(), entry);
            }
            root.add("names", names);
            Files.writeString(CONFIG_PATH, GSON.toJson(root), StandardCharsets.UTF_8);
            dirty = false;
        } catch (Exception e) {
            LOGGER.warn("[PlayerNames] Failed to save {}", CONFIG_PATH.getFileName(), e);
        }
    }

    /** Oldest-updated entries first once past {@link #MAX_ENTRIES}. */
    private void trim() {
        if (byUuid.size() <= MAX_ENTRIES) return;
        List<Map.Entry<UUID, Entry>> sorted = new ArrayList<>(byUuid.entrySet());
        sorted.sort(Comparator.comparingLong(e -> e.getValue().updatedAtMs()));
        int toRemove = byUuid.size() - MAX_ENTRIES;
        for (int i = 0; i < toRemove; i++) {
            UUID id = sorted.get(i).getKey();
            Entry e = byUuid.remove(id);
            if (e != null) {
                byName.remove(e.name().toLowerCase(Locale.ROOT), id);
            }
        }
    }

    String nameOf(UUID id) {
        if (id == null) return null;
        Entry e = byUuid.get(id);
        return e == null ? null : e.name();
    }

    long updatedAtOf(UUID id) {
        if (id == null) return 0L;
        Entry e = byUuid.get(id);
        return e == null ? 0L : e.updatedAtMs();
    }

    UUID uuidOf(String name) { return name == null ? null : byName.get(name.trim().toLowerCase(Locale.ROOT)); }

    /** Records/refreshes a resolved pair; callers batch these and save once. */
    void put(UUID id, String name, long atMs) {
        if (id == null || name == null || name.isBlank()) return;
        Entry existing = byUuid.get(id);
        // An unchanged name refreshes its timestamp only once per SEEN_REFRESH_MS, or every tab-list scan would dirty and rewrite the file.
        if (existing != null && existing.name().equals(name) && atMs - existing.updatedAtMs() < SEEN_REFRESH_MS) return;
        if (existing != null && !existing.name().equalsIgnoreCase(name)) {
            // A rename: drop the stale reverse-index entry so the old name stops resolving to this UUID.
            byName.remove(existing.name().toLowerCase(Locale.ROOT), id);
        }
        byUuid.put(id, new Entry(name, atMs));
        byName.put(name.toLowerCase(Locale.ROOT), id);
        dirty = true;
    }

    boolean isDirty() { return dirty; }
}
