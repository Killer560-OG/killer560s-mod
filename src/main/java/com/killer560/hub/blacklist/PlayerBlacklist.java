package com.killer560.hub.blacklist;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.players.PlayerNames;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * The player's own list of people they do not want in a party, each with a reason. It stays on this PC: nothing uploads,
 * shares or exports it, and bug reports leave its file out ({@code ReportPrivacy}). An entry is known by account once a name
 * lookup answered, so a name change does not hide anyone; until then the name alone counts. Client thread only.
 */
public final class PlayerBlacklist {

    public static final IslandConfig CFG = IslandConfig.of("dungeon", "blacklist").flag("sound", false).flag("kickOnJoin", false);

    static final int MAX = 500;
    public static final int MAX_REASON = 80;

    private static final Path FILE = ModPaths.config("killer560smod-blacklist-players.json");

    public static final class Entry {
        private String name;
        private UUID uuid;
        private String reason;
        /** Its name was checked this session ({@link #refresh}). */
        private boolean checked;

        private Entry(String name, UUID uuid, String reason) {
            this.name = name;
            this.uuid = uuid;
            this.reason = reason;
        }

        public String name() {
            return name;
        }

        public String reason() {
            return reason;
        }
    }

    /** Oldest first. */
    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static final Map<String, Entry> BY_NAME = new HashMap<>();
    private static final Map<UUID, Entry> BY_ID = new HashMap<>();
    private static boolean loaded;

    private PlayerBlacklist() {
    }

    static void load() {
        loaded = true;
        ENTRIES.clear();
        JsonArray players = ConfigJson.getArray(ConfigJson.read(FILE), "players");
        if (players != null) {
            boolean broken = false;
            for (JsonElement el : players) {
                JsonObject o = el.isJsonObject() ? el.getAsJsonObject() : null;
                String name = ConfigJson.getString(o, "name", "");
                if (!PlayerNames.isName(name)) {
                    broken = true;
                } else if (ENTRIES.size() < MAX) {
                    ENTRIES.add(new Entry(name, uuid(ConfigJson.getString(o, "uuid", null)), cut(ConfigJson.getString(o, "reason", ""))));
                }
            }
            if (broken || players.size() > MAX) ConfigJson.backupBroken(FILE);
        }
        index();
    }

    private static UUID uuid(String text) {
        try {
            return text == null ? null : UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String cut(String reason) {
        String s = reason.strip();
        return s.length() > MAX_REASON ? s.substring(0, MAX_REASON) : s;
    }

    private static void index() {
        BY_NAME.clear();
        BY_ID.clear();
        for (Entry e : ENTRIES) {
            BY_NAME.put(e.name.toLowerCase(Locale.ROOT), e);
            if (e.uuid != null) BY_ID.put(e.uuid, e);
        }
    }

    public static void save() {
        JsonArray players = new JsonArray();
        for (Entry e : ENTRIES) {
            JsonObject o = new JsonObject();
            o.addProperty("name", e.name);
            if (e.uuid != null) o.addProperty("uuid", e.uuid.toString());
            o.addProperty("reason", e.reason);
            players.add(o);
        }
        JsonObject root = new JsonObject();
        root.add("players", players);
        ConfigJson.write(FILE, root.toString()); // as text: other players' names stay out of the bug report's event list
    }

    /** Oldest first. */
    public static List<Entry> entries() {
        if (!loaded) load();
        return Collections.unmodifiableList(ENTRIES);
    }

    /** The entry for a player now called {@code name}, whose account is {@code id} when known: the same account, or the same name unless it is known to belong to another account now. */
    static Entry match(String name, UUID id) {
        entries();
        Entry byId = id == null ? null : BY_ID.get(id);
        if (byId != null) return byId;
        Entry byName = BY_NAME.get(name.toLowerCase(Locale.ROOT));
        return byName == null || id != null && byName.uuid != null ? null : byName;
    }

    /** The entry for {@code name} while the feature is on, else null. Asks no server. */
    public static Entry find(String name) {
        return !CFG.isEnabled() || entries().isEmpty() ? null : match(name, PlayerNames.uuidFor(name));
    }

    /** Puts {@code name} on the list, or gives the entry it has the new {@code reason} (kept when that is blank); null when the name is none or the list is full. */
    public static Entry add(String name, String reason) {
        if (!PlayerNames.isName(name)) return null;
        Entry e = match(name, PlayerNames.uuidFor(name));
        if (e == null) {
            if (ENTRIES.size() >= MAX) return null;
            e = new Entry(name, null, cut(reason));
            ENTRIES.add(e);
            index();
            refresh(e);
        } else if (!reason.isBlank()) {
            e.reason = cut(reason);
        }
        save();
        return e;
    }

    /** Takes off the player listed as {@code name}, or listed under an older name of theirs. */
    static boolean remove(String name) {
        entries();
        Entry listed = BY_NAME.get(name.toLowerCase(Locale.ROOT));
        return remove(listed != null ? listed : match(name, PlayerNames.uuidFor(name)));
    }

    public static boolean remove(Entry e) {
        if (!ENTRIES.remove(e)) return false;
        index();
        save();
        return true;
    }

    public static void setReason(Entry e, String reason) {
        e.reason = cut(reason);
    }

    /** Once a session: asks for the entry's account, or for the name that account has now. */
    public static void refresh(Entry e) {
        if (e.checked) return;
        e.checked = true;
        if (e.uuid == null) {
            PlayerNames.resolveAsync(e.name, id -> {
                if (id != null) changed(e, e.name, id);
            });
        } else {
            PlayerNames.resolveAsync(e.uuid, now -> {
                if (now != null) changed(e, now, e.uuid);
            });
        }
    }

    private static void changed(Entry e, String name, UUID id) {
        if (!ENTRIES.contains(e) || name.equals(e.name) && id.equals(e.uuid)) return;
        e.name = name;
        e.uuid = id;
        index();
        save();
    }
}
