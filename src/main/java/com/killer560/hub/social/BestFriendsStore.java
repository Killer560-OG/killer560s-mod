package com.killer560.hub.social;

import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The persisted Party Time Tracker data: {@code config/killer560/social/friends/killer560smod-social/bestfriends.json}.
 * <p>
 * Accumulated data, not a setting, so it stays out of the files {@code profiles.ProfileManager} can overwrite;
 * {@link BestFriendsConfig} is the ordinary settings file.
 * <p>
 * Keyed on UUID, never name; the last known name is refreshed whenever the player is seen on the tab list.
 * <p>
 * Writes run on a daemon thread. {@link BestFriendsTracker} calls {@link #saveAsync()} every 30 s while accruing and
 * on disconnect, so a crash loses at most that window.
 */
public final class BestFriendsStore {

    private static final Logger LOGGER = ModLog.get("killer560smod-bestfriends");

    /** The shared file the records were loaded from (the account signed in then). */
    private static SharedFile file;

    static {
        // The in-game account switcher: queue what this account has for its own file, then read the new account's players.
        SharedRecords.onAccountChange(() -> {
            synchronized (BestFriendsStore.class) {
                if (BestFriendsStore.loaded) {
                    saveAsync();
                    BestFriendsStore.loaded = false;
                    BestFriendsStore.file = null;
                    prefetch();
                }
            }
        });
    }
    private static final int FILE_VERSION = 1;

    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "killer560smod-bestfriends-writer");
        t.setDaemon(true);
        return t;
    });

    /** One tracked player, updated in place by {@link BestFriendsTracker} on every flush. */
    public static final class Record {
        public final UUID uuid;
        public String lastKnownName;
        /** Time partied, in milliseconds. The file also carries {@code totalPartySeconds} for an older jar. */
        public long totalPartyMs;
        public long firstPartiedAtMs;
        public long lastPartiedAtMs;
        /** Dungeon runs completed together, by {@code DungeonState.getFloor()} key ("F1".."F7", "M1".."M7"). */
        public final Map<String, Integer> dungeonRunsByFloor = new LinkedHashMap<>();
        /** Always 0 for now: no verified signal for a finished Kuudra run. Persisted so counting can start later. */
        public int kuudraRuns;

        Record(UUID uuid) {
            this.uuid = uuid;
        }

        public int totalDungeonRuns() {
            int total = 0;
            for (int v : dungeonRunsByFloor.values()) {
                total += v;
            }
            return total;
        }
    }

    private static final Map<UUID, Record> RECORDS = new LinkedHashMap<>();
    private static volatile boolean loaded = false;
    private static boolean dirty = false;

    private BestFriendsStore() {
    }

    public static synchronized void load() {
        SharedFile f = SharedRecords.file(RecordCatalog.BEST_FRIENDS);
        adopt(f, SharedRecords.load(f));
    }

    /** Reads the players off the client thread (world join); used first, the store reads in place. */
    public static void prefetch() {
        if (!loaded) {
            com.killer560.hub.shared.SharedWriter.submit(() -> {
                SharedFile f = SharedRecords.file(RecordCatalog.BEST_FRIENDS);
                JsonObject root = SharedRecords.load(f);
                synchronized (BestFriendsStore.class) {
                    if (!loaded) {
                        adopt(f, root);
                    }
                }
            });
        }
    }

    /** This account's players from every instance; the old per-instance file is folded in. */
    private static void adopt(SharedFile f, JsonObject root) {
        RECORDS.clear();
        loaded = true;
        try {
            file = f;
            JsonArray players = ConfigJson.getArray(root, "players");
            if (players != null) {
                for (JsonElement element : players) {
                    Record record = fromJson(element);
                    if (record != null) {
                        RECORDS.put(record.uuid, record);
                    }
                }
            }
            LOGGER.info("[BestFriends] Loaded {} tracked player(s) from {}", RECORDS.size(), file.path());
        } catch (Exception e) {
            // An unreadable shared file is copied aside by SharedFile before anything replaces it.
            LOGGER.warn("[BestFriends] Could not read the best friends file - starting fresh", e);
            RECORDS.clear();
        }
    }

    private static synchronized void ensureLoaded() {
        if (!loaded) {
            load();
        }
    }

    private static Record fromJson(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        JsonObject obj = element.getAsJsonObject();
        String uuidStr = ConfigJson.getString(obj, "uuid", null);
        if (uuidStr == null) return null;
        UUID uuid;
        try {
            uuid = UUID.fromString(uuidStr);
        } catch (IllegalArgumentException e) {
            return null;
        }
        Record record = new Record(uuid);
        record.lastKnownName = ConfigJson.getString(obj, "lastKnownName", "");
        // An older file has whole seconds only.
        long seconds = ConfigJson.getLong(obj, "totalPartySeconds", 0L);
        record.totalPartyMs = Math.max(0L, ConfigJson.getLong(obj, "totalPartyMs", seconds * 1000L));
        record.firstPartiedAtMs = ConfigJson.getLong(obj, "firstPartiedAtMs", 0L);
        record.lastPartiedAtMs = ConfigJson.getLong(obj, "lastPartiedAtMs", 0L);
        record.kuudraRuns = ConfigJson.getInt(obj, "kuudraRuns", 0);
        JsonObject floors = ConfigJson.getObject(obj, "dungeonRunsByFloor");
        if (floors != null) {
            for (Map.Entry<String, JsonElement> e : floors.entrySet()) {
                try {
                    int v = e.getValue().getAsInt();
                    if (v > 0) {
                        record.dungeonRunsByFloor.put(e.getKey(), v);
                    }
                } catch (Exception ignored) {
                }
            }
        }
        return record;
    }

    private static JsonObject toJson(Record record) {
        JsonObject obj = new JsonObject();
        obj.addProperty("uuid", record.uuid.toString());
        obj.addProperty("lastKnownName", record.lastKnownName == null ? "" : record.lastKnownName);
        obj.addProperty("totalPartyMs", record.totalPartyMs);
        obj.addProperty("totalPartySeconds", record.totalPartyMs / 1000L);
        obj.addProperty("firstPartiedAtMs", record.firstPartiedAtMs);
        obj.addProperty("lastPartiedAtMs", record.lastPartiedAtMs);
        obj.addProperty("kuudraRuns", record.kuudraRuns);
        JsonObject floors = new JsonObject();
        for (Map.Entry<String, Integer> e : record.dungeonRunsByFloor.entrySet()) {
            floors.addProperty(e.getKey(), e.getValue());
        }
        obj.add("dungeonRunsByFloor", floors);
        return obj;
    }

    /** @return the live record for {@code uuid}, created (firstPartiedAtMs = now) if new. Never null. */
    public static synchronized Record getOrCreate(UUID uuid, String name) {
        ensureLoaded();
        Record record = RECORDS.computeIfAbsent(uuid, id -> {
            Record r = new Record(id);
            r.firstPartiedAtMs = System.currentTimeMillis();
            return r;
        });
        if (name != null && !name.isBlank() && !name.equals(record.lastKnownName)) {
            record.lastKnownName = name;
        }
        dirty = true;
        return record;
    }

    /** Read-only snapshot for the menu - never mutate the returned records directly. */
    public static synchronized List<Record> records() {
        ensureLoaded();
        return new ArrayList<>(RECORDS.values());
    }

    /** Every known name, for the render thread: the first ask gets none and has the file read on the writer thread. */
    public static void names(Consumer<String> to) {
        if (!loaded) {
            WRITER.execute(BestFriendsStore::records);
            return;
        }
        synchronized (BestFriendsStore.class) {
            RECORDS.values().forEach(r -> to.accept(r.lastKnownName));
        }
    }

    public static synchronized Record get(UUID uuid) {
        ensureLoaded();
        return RECORDS.get(uuid);
    }

    /** Writes only if something changed since the last save; cheap to call often. */
    public static synchronized void saveIfDirty() {
        if (!dirty) return;
        dirty = false;
        saveAsync();
    }

    /** Forces a write regardless of the dirty flag (used on disconnect). */
    public static synchronized void saveAsync() {
        JsonObject json = snapshotJson();
        SharedFile target = target();
        WRITER.submit(() -> write(target, json));
    }

    /** Writes on THIS thread - for the client stopping, when the daemon writer may never get to run. */
    public static synchronized void saveNow() {
        dirty = false;
        write(target(), snapshotJson());
    }

    private static SharedFile target() { return file != null ? file : SharedRecords.file(RecordCatalog.BEST_FRIENDS); }

    private static JsonObject snapshotJson() {
        ensureLoaded();
        JsonObject root = new JsonObject();
        root.addProperty("version", FILE_VERSION);
        JsonArray array = new JsonArray();
        for (Record record : RECORDS.values()) {
            array.add(toJson(record));
        }
        root.add("players", array);
        return root;
    }

    /** Merged onto the shared file: time partied in another instance meanwhile is added, not overwritten. */
    private static void write(SharedFile target, JsonObject json) { SharedRecords.save(target, json); }
}
