package com.killer560.hub.etherwarp;

import com.killer560.hub.util.ModPaths;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Saved etherwarp waypoints, in their own file ({@code killer560smod-etherwarp-waypoints.json}) apart from
 * {@link EtherwarpWaypointsConfig}'s settings, like {@code RouteStore}. Positions are room-relative (see
 * {@link EtherwarpWaypoint}), so they persist and stay valid however a room is rotated or placed. Callers {@link #save()}
 * after every mutation.
 */
public final class EtherwarpWaypointsStore {

    private static final Logger LOGGER = ModLog.get("killer560smod-etherwarp");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH =
            ModPaths.config("killer560smod-etherwarp-waypoints.json");

    private static List<EtherwarpWaypoint> waypoints;

    private EtherwarpWaypointsStore() {
    }

    public static List<EtherwarpWaypoint> all() {
        if (waypoints == null) {
            load();
        }
        return waypoints;
    }

    /** Every waypoint saved for this room template, in placement order. */
    public static List<EtherwarpWaypoint> forRoom(String roomName) {
        List<EtherwarpWaypoint> out = new ArrayList<>();
        if (roomName == null) {
            return out;
        }
        for (EtherwarpWaypoint w : all()) {
            if (roomName.equals(w.roomName)) {
                out.add(w);
            }
        }
        out.sort((a, b) -> Integer.compare(a.order, b.order));
        return out;
    }

    /** The next placement-order number for a new waypoint in this room: one past the highest saved, so numbers never reuse a gap. */
    public static int nextOrder(String roomName) {
        int max = 0;
        for (EtherwarpWaypoint w : forRoom(roomName)) {
            max = Math.max(max, w.order);
        }
        return max + 1;
    }

    /** Bumped by every change to the saved list, so a renderer can cache what it derives from it. */
    private static int version;

    public static int version() {
        return version;
    }

    // add, remove and clearRoom are the only ways the list changes, and each records itself here, so every caller is
    // undoable. In memory only, never saved.

    /** How many changes {@code /ew undo} can walk back. */
    static final int HISTORY_MAX = 50;

    public enum Kind { ADD, DELETE, CLEAR, IMPORT }

    /** One change: applying it forward removes {@code removed} and puts {@code added} back; undo does the opposite. The
     *  waypoint objects are kept, so an undone delete returns with its id, name and number intact. */
    public record Change(Kind kind, String roomName, List<EtherwarpWaypoint> added, List<EtherwarpWaypoint> removed) {
    }

    private static final java.util.ArrayDeque<Change> UNDO = new java.util.ArrayDeque<>();
    private static final java.util.ArrayDeque<Change> REDO = new java.util.ArrayDeque<>();

    private static void record(Change change) {
        UNDO.push(change);
        while (UNDO.size() > HISTORY_MAX) {
            UNDO.removeLast();
        }
        REDO.clear();
    }

    /** Takes {@code remove} out of the list and puts {@code add} in; undoing a change is the same call with the two swapped. */
    private static void apply(List<EtherwarpWaypoint> remove, List<EtherwarpWaypoint> add) {
        for (EtherwarpWaypoint w : remove) {
            all().removeIf(x -> x.id.equals(w.id));
        }
        for (EtherwarpWaypoint w : add) {
            all().removeIf(x -> x.id.equals(w.id));
            all().add(w);
        }
        version++;
    }

    /** Reverts the most recent change and moves it to the redo history. Caller saves. @return it, or null if none. */
    public static Change undo() {
        Change c = UNDO.poll();
        if (c == null) {
            return null;
        }
        apply(c.added(), c.removed());
        REDO.push(c);
        return c;
    }

    /** Re-applies the most recently undone change. Caller saves. @return it, or null if none. */
    public static Change redo() {
        Change c = REDO.poll();
        if (c == null) {
            return null;
        }
        apply(c.removed(), c.added());
        UNDO.push(c);
        while (UNDO.size() > HISTORY_MAX) {
            UNDO.removeLast();
        }
        return c;
    }

    /** Undo's fallback with no history left (AP3's rule): {@code waypoint} was just removed by undo itself, so redo
     *  puts it back rather than undo putting it back. Caller removes and saves. */
    static void fallbackRemoved(EtherwarpWaypoint waypoint) {
        all().removeIf(x -> x.id.equals(waypoint.id));
        version++;
        REDO.push(new Change(Kind.ADD, waypoint.roomName, List.of(waypoint), List.of()));
    }

    public static void add(EtherwarpWaypoint waypoint) {
        all().add(waypoint);
        version++;
        record(new Change(Kind.ADD, waypoint.roomName, List.of(waypoint), List.of()));
    }

    /** Adds the waypoints not already saved at their room and block, renumbered after that room's own, as one undoable
     *  change. @return the ones added. Caller saves. */
    static List<EtherwarpWaypoint> addAll(java.util.Map<String, List<EtherwarpWaypoint>> rooms) {
        List<EtherwarpWaypoint> added = new ArrayList<>();
        rooms.forEach((room, list) -> {
            java.util.Set<net.minecraft.core.BlockPos> have = new java.util.HashSet<>();
            int order = 0;
            for (EtherwarpWaypoint w : forRoom(room)) {
                have.add(new net.minecraft.core.BlockPos(w.relX, w.relY, w.relZ));
                order = Math.max(order, w.order);
            }
            for (EtherwarpWaypoint w : list) {
                if (have.add(new net.minecraft.core.BlockPos(w.relX, w.relY, w.relZ))) {
                    added.add(new EtherwarpWaypoint(null, w.name, room, w.relX, w.relY, w.relZ, ++order, w.look));
                }
            }
        });
        if (!added.isEmpty()) {
            all().addAll(added);
            version++;
            record(new Change(Kind.IMPORT, null, List.copyOf(added), List.of()));
        }
        return added;
    }

    public static void remove(String id) {
        EtherwarpWaypoint found = all().stream().filter(w -> w.id.equals(id)).findFirst().orElse(null);
        all().removeIf(w -> w.id.equals(id));
        version++;
        if (found != null) {
            record(new Change(Kind.DELETE, found.roomName, List.of(), List.of(found)));
        }
    }

    /** Clears only the waypoints in the room he is in. @return how many were removed. */
    public static int clearRoom(String roomName) {
        if (roomName == null) {
            return 0;
        }
        List<EtherwarpWaypoint> gone = forRoom(roomName);
        all().removeIf(w -> roomName.equals(w.roomName));
        version++;
        if (!gone.isEmpty()) {
            record(new Change(Kind.CLEAR, roomName, List.of(), List.copyOf(gone)));
        }
        return gone.size();
    }

    public static void load() {
        version++;
        // A reload (profile apply) replaces the list, so the old history no longer describes it.
        UNDO.clear();
        REDO.clear();
        waypoints = new ArrayList<>();
        if (!Files.exists(PATH)) {
            return;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(PATH, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!root.has("waypoints")) {
                return;
            }
            for (JsonElement el : root.getAsJsonArray("waypoints")) {
                JsonObject obj = el.getAsJsonObject();
                waypoints.add(new EtherwarpWaypoint(
                        str(obj, "id", null),
                        str(obj, "name", "Waypoint"),
                        str(obj, "roomName", null),
                        obj.get("relX").getAsInt(),
                        obj.get("relY").getAsInt(),
                        obj.get("relZ").getAsInt(),
                        obj.has("order") ? obj.get("order").getAsInt() : 1,
                        look(obj)));
            }
        } catch (Exception e) {
            // Every later mutation calls save(), which would overwrite an unreadable file with only what parsed: back it up first.
            LOGGER.warn("[Etherwarp] Failed to load waypoints file ({} waypoint(s) recovered), backing it up",
                    waypoints.size(), e);
            try {
                Files.copy(PATH, PATH.resolveSibling("killer560smod-etherwarp-waypoints.broken-"
                        + System.currentTimeMillis() + ".json"));
            } catch (Exception backupError) {
                LOGGER.warn("[Etherwarp] Could not back up the unreadable waypoints file", backupError);
            }
        }
    }

    public static void save() {
        try {
            Files.createDirectories(PATH.getParent());
            JsonArray arr = new JsonArray();
            for (EtherwarpWaypoint w : all()) {
                JsonObject obj = new JsonObject();
                obj.addProperty("id", w.id);
                obj.addProperty("name", w.name);
                obj.addProperty("roomName", w.roomName);
                obj.addProperty("relX", w.relX);
                obj.addProperty("relY", w.relY);
                obj.addProperty("relZ", w.relZ);
                obj.addProperty("order", w.order);
                if (w.look != null) {
                    obj.addProperty("color", w.look.argb());
                    obj.addProperty("filled", w.look.filled());
                    obj.addProperty("depth", w.look.depth());
                    if (w.look.box() != null) {
                        obj.add("box", GSON.toJsonTree(w.look.box()));
                    }
                }
                arr.add(obj);
            }
            JsonObject root = new JsonObject();
            root.add("waypoints", arr);
            Files.writeString(PATH, GSON.toJson(root), StandardCharsets.UTF_8);
        } catch (Exception e) {
            LOGGER.warn("[Etherwarp] Failed to save waypoints file", e);
        }
    }

    private static EtherwarpWaypoint.Look look(JsonObject obj) {
        return !obj.has("color") ? null : new EtherwarpWaypoint.Look(obj.get("color").getAsInt(),
                obj.get("filled").getAsBoolean(), obj.get("depth").getAsBoolean(),
                obj.has("box") ? GSON.fromJson(obj.get("box"), float[].class) : null);
    }

    private static String str(JsonObject obj, String key, String def) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : def;
    }
}
