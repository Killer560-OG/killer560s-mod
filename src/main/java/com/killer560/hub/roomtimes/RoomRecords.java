package com.killer560.hub.roomtimes;

import com.google.gson.JsonObject;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedFile;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ConfigJson;

import java.util.HashMap;
import java.util.Map;

/** The account's room times ({@link RecordCatalog#ROOM_TIMES}): floor, then room, then its clears and its full sets of secrets. */
public final class RoomRecords {

    /** The best and the summed time in ms over {@code count} times; all 0 before the first. */
    public record Times(long best, long total, long count) {
        static final Times NONE = new Times(0L, 0L, 0L);

        public long average() { return count == 0L ? 0L : total / count; }
    }

    public record Room(Times clear, Times secrets) {
        static final Room NONE = new Room(Times.NONE, Times.NONE);
    }

    private static volatile Map<String, Map<String, Room>> floors = Map.of();
    /** The signed-in account's record, from the first question on. */
    private static volatile SharedFile file;

    static {
        SharedRecords.onAccountChange(() -> {
            synchronized (RoomRecords.class) {
                file = null;
                floors = Map.of();
            }
        });
    }

    private RoomRecords() {
    }

    /** Floor ("F7") to room name to times; a new map after every change, empty while the file is being read for the first time. */
    static Map<String, Map<String, Room>> all() {
        if (file == null) {
            SharedFile f = file = SharedRecords.file(RecordCatalog.ROOM_TIMES);
            SharedWriter.submit(() -> show(f, SharedRecords.load(f)));
        }
        return floors;
    }

    static Times of(String floor, String room, boolean secrets) {
        Room r = all().getOrDefault(floor, Map.of()).getOrDefault(room, Room.NONE);
        return secrets ? r.secrets : r.clear;
    }

    static void add(String floor, String room, boolean secrets, long ms) {
        all();
        SharedFile f = file;
        String what = secrets ? "secrets" : "clear";
        SharedWriter.submit(() -> show(f, SharedRecords.update(f, null, root -> {
            JsonObject r = child(child(root, floor), room);
            Times was = times(r, what);
            r.addProperty(what + "Best", was.count == 0L ? ms : Math.min(was.best, ms));
            r.addProperty(what + "Total", was.total + ms);
            r.addProperty(what + "Count", was.count + 1L);
        })));
    }

    /** On the writer thread. */
    private static void show(SharedFile f, JsonObject root) {
        Map<String, Map<String, Room>> out = new HashMap<>();
        for (String floor : root.keySet()) {
            JsonObject rooms = ConfigJson.getObject(root, floor);
            if (rooms == null) continue;
            Map<String, Room> byName = new HashMap<>();
            for (String room : rooms.keySet()) {
                JsonObject r = ConfigJson.getObject(rooms, room);
                if (r != null) byName.put(room, new Room(times(r, "clear"), times(r, "secrets")));
            }
            out.put(floor, Map.copyOf(byName));
        }
        synchronized (RoomRecords.class) {
            if (file == f) floors = Map.copyOf(out);
        }
    }

    private static Times times(JsonObject room, String what) {
        return new Times(ConfigJson.getLong(room, what + "Best", 0L), ConfigJson.getLong(room, what + "Total", 0L),
                ConfigJson.getLong(room, what + "Count", 0L));
    }

    private static JsonObject child(JsonObject parent, String key) {
        JsonObject o = ConfigJson.getObject(parent, key);
        if (o == null) {
            parent.add(key, o = new JsonObject());
        }
        return o;
    }
}
