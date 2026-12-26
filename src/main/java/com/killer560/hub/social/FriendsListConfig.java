package com.killer560.hub.social;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The Friends List menu's data: a MIRROR of the real Hypixel {@code /fl} output, kept in sync by
 * {@link FriendsListSync}, which also sends the real {@code /f add} / {@code /f remove} for anything done from the menu.
 * <p>
 * <b>Keyed by NAME, not UUID</b> (unlike {@link BestFriendsStore}): {@code /fl} output only gives a name, and
 * requiring a UUID would block the mirror on a Mojang lookup per friend or need a second list that could disagree with
 * {@code /fl}. A UUID is still resolved lazily per friend (head icon, presence check) but never gates membership.
 * <p>
 * {@link #enabled} is the {@code /fl} toggle: off passes bare {@code /fl} through to Hypixel, on opens
 * {@link FriendsListScreen}. {@code /flcustom} always reaches ours; see {@link FriendsListCommands}.
 */
public final class FriendsListConfig {

    private static final Path CONFIG_PATH =
            ModPaths.config("killer560smod-friendslist.json");

    /** One Hypixel friend, as last mirrored from {@code /fl}. */
    public static final class Friend {
        /** Hypixel's spelling of the name as last seen in {@code /fl}; the identity key. */
        public String name;
        /** Resolved lazily through {@code players.PlayerNames}; null until then. Not persisted (a rename could make it stale). */
        public transient UUID uuid;
        /** True/false when the last {@code /fl} split friends by Online/Offline, else null and {@link FriendsListScreen}
         *  falls back to the tab-list "Nearby now" check. Not persisted. */
        public transient Boolean onlineHint;
        /** What the last {@code /fl} said this friend was doing ("SkyBlock - Garden", "Offline"), null if never seen.
         *  Persisted with {@link #activityAtMs}. */
        public String activity;
        public long activityAtMs;
        /** Local-only annotation, never sent to Hypixel and never affects membership. */
        public String note = "";
        public long firstSeenAtMs;

        Friend(String name) {
            this.name = name;
        }
    }

    private static FriendsListConfig instance;

    private boolean enabled = false;
    private boolean partyFriendsOnTop = true;
    /** Keyed by lowercase name, in Hypixel's listing order ({@link #applyRealSync} rebuilds it each sync). */
    private final Map<String, Friend> friends = new LinkedHashMap<>();
    /** Whether {@code /fl} has ever been parsed (persisted); gates {@link FriendsListScreen}'s "never synced" message. */
    private boolean everSynced = false;
    private long lastSyncedAtMs = 0L;
    /** Set by {@link FriendsListSync} when the parsed {@code /fl} block looked cut short, so the screen does not show a partial list as complete. */
    private boolean lastSyncTruncated = false;

    private FriendsListConfig() {
    }

    public static FriendsListConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        FriendsListConfig cfg = new FriendsListConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            cfg.enabled = ConfigJson.getBool(obj, "enabled", false);
            cfg.partyFriendsOnTop = ConfigJson.getBool(obj, "partyFriendsOnTop", true);
            cfg.everSynced = ConfigJson.getBool(obj, "everSynced", false);
            cfg.lastSyncedAtMs = ConfigJson.getLong(obj, "lastSyncedAtMs", 0L);
            cfg.lastSyncTruncated = ConfigJson.getBool(obj, "lastSyncTruncated", false);
            JsonArray array = ConfigJson.getArray(obj, "friends");
            if (array != null) {
                for (JsonElement element : array) {
                    Friend f = fromJson(element);
                    if (f != null) {
                        cfg.friends.put(f.name.toLowerCase(Locale.US), f);
                    }
                }
            }
        }
        instance = cfg;
    }

    private static Friend fromJson(JsonElement element) {
        if (element == null || !element.isJsonObject()) return null;
        JsonObject obj = element.getAsJsonObject();
        String name = ConfigJson.getString(obj, "name", null);
        if (name == null || name.isBlank()) return null;
        Friend f = new Friend(name);
        f.note = ConfigJson.getString(obj, "note", "");
        f.firstSeenAtMs = ConfigJson.getLong(obj, "firstSeenAtMs", 0L);
        f.activity = ConfigJson.getString(obj, "activity", null);
        f.activityAtMs = ConfigJson.getLong(obj, "activityAtMs", 0L);
        return f;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        obj.addProperty("enabled", enabled);
        obj.addProperty("partyFriendsOnTop", partyFriendsOnTop);
        obj.addProperty("everSynced", everSynced);
        obj.addProperty("lastSyncedAtMs", lastSyncedAtMs);
        obj.addProperty("lastSyncTruncated", lastSyncTruncated);
        JsonArray array = new JsonArray();
        for (Friend f : friends.values()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("name", f.name);
            entry.addProperty("note", f.note == null ? "" : f.note);
            entry.addProperty("firstSeenAtMs", f.firstSeenAtMs);
            if (f.activity != null) {
                entry.addProperty("activity", f.activity);
                entry.addProperty("activityAtMs", f.activityAtMs);
            }
            array.add(entry);
        }
        obj.add("friends", array);
        ConfigJson.write(CONFIG_PATH, obj);
    }

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public boolean isPartyFriendsOnTop() { return partyFriendsOnTop; }

    public void setPartyFriendsOnTop(boolean on) { this.partyFriendsOnTop = on; }

    public boolean isEverSynced() { return everSynced; }

    public long getLastSyncedAtMs() { return lastSyncedAtMs; }

    public boolean isLastSyncTruncated() { return lastSyncTruncated; }

    /** Read-only snapshot in Hypixel's own last-seen listing order. */
    public List<Friend> friends() {
        List<Friend> snap = snapshot;
        if (snap == null) {
            snap = List.copyOf(friends.values());
            snapshot = snap;
        }
        return snap;
    }

    /** The screen reads the list every frame; the copy is rebuilt only when a sync replaces the list. */
    private List<Friend> snapshot;

    public Friend byName(String name) { return name == null ? null : friends.get(name.toLowerCase(Locale.US)); }

    public void setNote(String name, String note) {
        Friend f = byName(name);
        if (f != null) {
            f.note = note == null ? "" : note;
        }
    }

    /** A friend read mid-scan shows at once (the final {@link #applyRealSync} still sets the real order and drops the gone). */
    public void noteScanned(String name, Boolean onlineHint, String activity) {
        Friend f = friends.computeIfAbsent(name.toLowerCase(Locale.US), k -> {
            Friend n = new Friend(name);
            n.firstSeenAtMs = System.currentTimeMillis();
            return n;
        });
        if (onlineHint != null) f.onlineHint = onlineHint;
        if (activity != null) {
            f.activity = activity;
            f.activityAtMs = System.currentTimeMillis();
        }
        snapshot = null;
    }

    /** Hypixel lists online friends first, so once a scan reaches its first offline friend every friend it has not read yet
     *  is offline too: they read offline in the menu at once, while the scan goes on to fill in the rest (the real sync
     *  still sets everything at the end). */
    public void markUnseenOffline(java.util.Set<String> seenLower) {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Friend> e : friends.entrySet()) {
            if (!seenLower.contains(e.getKey())) {
                e.getValue().onlineHint = false;
                e.getValue().activity = "Offline";
                e.getValue().activityAtMs = now;
            }
        }
        snapshot = null;
    }

    /**
     * Replaces the whole mirrored list with what {@link FriendsListSync} just parsed off {@code /fl}: a full replace
     * so it cannot drift from Hypixel, except that a truncated sync keeps the friends it never reached.
     * {@link Friend#note} and {@link Friend#firstSeenAtMs} survive by name match; the caller sets {@link Friend#uuid}
     * and {@link Friend#onlineHint} on the returned objects.
     *
     * @param namesInOrder Hypixel's listing order for this sync.
     * @param truncated    see {@link #lastSyncTruncated}.
     * @return the (possibly reused) {@link Friend} objects in the same order.
     */
    public List<Friend> applyRealSync(List<String> namesInOrder, boolean truncated) {
        Map<String, Friend> next = new LinkedHashMap<>();
        List<Friend> out = new ArrayList<>(namesInOrder.size());
        long now = System.currentTimeMillis();
        for (String name : namesInOrder) {
            if (name == null || name.isBlank()) continue;
            String key = name.toLowerCase(Locale.US);
            Friend f = friends.get(key);
            if (f == null) {
                f = new Friend(name);
                f.firstSeenAtMs = now;
            } else {
                f.name = name; // keep Hypixel's latest-cased spelling
            }
            next.put(key, f);
            out.add(f);
        }
        if (truncated) {
            friends.forEach(next::putIfAbsent); // unread friends (and their notes) are not gone
        }
        friends.clear();
        friends.putAll(next);
        snapshot = null;
        everSynced = true;
        lastSyncedAtMs = now;
        lastSyncTruncated = truncated;
        return out;
    }
}
