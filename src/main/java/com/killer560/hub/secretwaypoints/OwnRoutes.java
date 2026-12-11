package com.killer560.hub.secretwaypoints;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The player's own Secret Routes: per room name an ordered list of plain waypoints (room-relative block, label),
 * recorded with {@code /route add}. Content he builds, shared by every profile (ProfileData.SHARED_NAMES).
 */
public final class OwnRoutes {

    public record Point(int x, int y, int z, String name) {
    }

    public static final int MAX_ROOMS = 200;
    public static final int MAX_POINTS = 200;
    private static final int MAX_NAME = 40;
    private static final Path FILE = ModPaths.config("killer560smod-secretroutes-own.json");

    private static Map<String, List<Point>> rooms;

    private OwnRoutes() {
    }

    private static synchronized Map<String, List<Point>> rooms() {
        if (rooms == null) {
            rooms = new HashMap<>();
            JsonObject root = ConfigJson.read(FILE);
            JsonObject all = root == null ? null : ConfigJson.getObject(root, "rooms");
            if (all != null) {
                for (String room : all.keySet()) {
                    List<Point> pts = new ArrayList<>();
                    for (var e : ConfigJson.getArray(all, room)) {
                        if (!e.isJsonObject() || pts.size() >= MAX_POINTS) continue;
                        JsonObject o = e.getAsJsonObject();
                        pts.add(new Point(ConfigJson.getInt(o, "x", 0), ConfigJson.getInt(o, "y", 0),
                                ConfigJson.getInt(o, "z", 0), clean(ConfigJson.getString(o, "name", ""))));
                    }
                    if (!pts.isEmpty() && rooms.size() < MAX_ROOMS) rooms.put(room, pts);
                }
            }
        }
        return rooms;
    }

    private static String clean(String name) {
        String n = name == null ? "" : name.strip();
        return n.length() > MAX_NAME ? n.substring(0, MAX_NAME) : n;
    }

    /** The room's points in order, or null when he has recorded none. */
    public static synchronized List<Point> forRoom(String room) {
        List<Point> l = rooms().get(room);
        return l == null || l.isEmpty() ? null : List.copyOf(l);
    }

    public static synchronized List<String> roomNames() {
        return new ArrayList<>(new java.util.TreeSet<>(rooms().keySet()));
    }

    /** Appends a point; false when the room or the route is full. */
    public static synchronized boolean add(String room, Point p) {
        List<Point> l = rooms().get(room);
        if (l == null) {
            if (rooms().size() >= MAX_ROOMS) return false;
            l = new ArrayList<>();
            rooms().put(room, l);
        }
        if (l.size() >= MAX_POINTS) return false;
        l.add(new Point(p.x(), p.y(), p.z(), clean(p.name())));
        save();
        return true;
    }

    /** Removes point {@code index} (0-based), or the last one for -1; the removed point, or null. */
    public static synchronized Point remove(String room, int index) {
        List<Point> l = rooms().get(room);
        if (l == null || l.isEmpty()) return null;
        int i = index < 0 ? l.size() - 1 : index;
        if (i >= l.size()) return null;
        Point p = l.remove(i);
        if (l.isEmpty()) rooms().remove(room);
        save();
        return p;
    }

    /** Drops the room's whole route; how many points it had. */
    public static synchronized int clear(String room) {
        List<Point> l = rooms().remove(room);
        if (l == null) return 0;
        save();
        return l.size();
    }

    /** Forgets the loaded copy so the next read goes back to the file (profile apply, test hook). */
    public static synchronized void reload() {
        rooms = null;
    }

    private static void save() {
        JsonObject all = new JsonObject();
        rooms().forEach((room, pts) -> {
            JsonArray a = new JsonArray();
            for (Point p : pts) {
                JsonObject o = new JsonObject();
                o.addProperty("x", p.x());
                o.addProperty("y", p.y());
                o.addProperty("z", p.z());
                if (!p.name().isEmpty()) o.addProperty("name", p.name());
                a.add(o);
            }
            all.add(room, a);
        });
        JsonObject root = new JsonObject();
        root.add("rooms", all);
        ConfigJson.write(FILE, root);
    }
}
