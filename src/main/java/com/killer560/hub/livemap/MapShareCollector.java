package com.killer560.hub.livemap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.killer560.hub.livemap.predict.RoomPredictor;
import com.killer560.hub.shareextra.ShareCollector;
import com.killer560.hub.shareextra.ShareExtra;

import java.util.Base64;
import java.util.List;

/**
 * Share Extra Data's "dungeon-map" collector: when the map grid resets (leaving or ending a run) it copies the dungeon map
 * as the player saw it: the map item's 128x128 colors, the floor, the scanner's room/door grid, the rooms the map knows by
 * name and the mod's own predictions. Copies only what the map already holds, and only while a wish asks for it.
 */
public final class MapShareCollector implements ShareCollector {

    static final MapShareCollector INSTANCE = new MapShareCollector();
    private static final int CELLS = DungeonLayout.GRID * DungeonLayout.GRID;

    static void register() {
        ShareExtra.register(INSTANCE);
        LiveMapFeature.beforeReset = () -> ShareExtra.offer(INSTANCE);
    }

    @Override
    public String id() {
        return "dungeon-map";
    }

    @Override
    public void collect(Sink sink) {
        byte[] px = DungeonMapScanner.pixels();
        if (px == null) {
            return;
        }
        int[] kinds = new int[CELLS];
        int[] states = new int[CELLS];
        int[] colors = new int[CELLS];
        for (int i = 0; i < CELLS; i++) {
            kinds[i] = DungeonMapScanner.kindAt(i);
            states[i] = DungeonMapScanner.stateAt(i);
            colors[i] = kinds[i] == DungeonMapScanner.KIND_DOOR ? DungeonMapScanner.doorColorAt(i) : DungeonMapScanner.roomColorAt(i);
        }
        JsonArray rooms = new JsonArray();
        for (RoomStatus.Room r : RoomStatus.rooms()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", r.name());
            o.addProperty("type", r.type());
            o.addProperty("secrets", r.secrets());
            o.addProperty("cleared", r.cleared());
            o.add("tiles", ints(r.tiles()));
            rooms.add(o);
        }
        JsonArray predicted = new JsonArray();
        for (RoomPredictor.Prediction p : RoomPredictor.predictionsView()) {
            JsonObject o = new JsonObject();
            o.addProperty("tile", p.tile());
            o.addProperty("name", p.name());
            o.addProperty("type", p.type());
            o.addProperty("candidates", p.candidates());
            predicted.add(o);
        }
        sink.add(item(px, DungeonMapScanner.calibratedFloor(), DungeonMapScanner.calibratedAtMs(), DungeonMapScanner.mapRoomSize(),
                DungeonMapScanner.startCorner(true), DungeonMapScanner.startCorner(false), kinds, states, colors, rooms, predicted));
    }

    /** The item for one map; {@code dedupeKey} is the floor and pixels only, so the same map from a teammate is one item. */
    static JsonObject item(byte[] px, String floor, long startMs, int roomSize, int cornerX, int cornerZ, int[] kinds,
            int[] states, int[] colors, JsonArray rooms, JsonArray predicted) {
        JsonObject o = new JsonObject();
        o.addProperty("v", 1);
        o.addProperty("floor", floor == null ? "" : floor);
        o.addProperty("mapStartMs", startMs);
        o.addProperty("endMs", System.currentTimeMillis());
        o.addProperty("roomSize", roomSize);
        o.addProperty("cornerX", cornerX);
        o.addProperty("cornerZ", cornerZ);
        o.addProperty("pixels", Base64.getEncoder().encodeToString(px));
        o.add("kinds", ints(kinds));
        o.add("states", ints(states));
        o.add("colors", ints(colors));
        o.add("rooms", rooms);
        o.add("predicted", predicted);
        o.addProperty("dedupeKey", (floor == null ? "" : floor) + ":" + Base64.getEncoder().encodeToString(px));
        return o;
    }

    private static JsonArray ints(int[] a) {
        JsonArray out = new JsonArray();
        for (int v : a) {
            out.add(v);
        }
        return out;
    }

    /** Testkit: the item for a synthetic map (all pixels {@code fill}), as a JSON string. */
    public static String itemForTest(int fill, String floor) {
        byte[] px = new byte[128 * 128];
        java.util.Arrays.fill(px, (byte) fill);
        return item(px, floor, 1L, 16, 5, 5, new int[CELLS], new int[CELLS], new int[CELLS], new JsonArray(), new JsonArray()).toString();
    }

    /** Testkit: whether the map collector is registered and hooked into the grid reset. */
    public static boolean hookedForTest() {
        return ShareExtra.collectorsForTest().contains("dungeon-map");
    }

    public static List<String> fieldsForTest() {
        return List.copyOf(com.google.gson.JsonParser.parseString(itemForTest(0, "F7")).getAsJsonObject().keySet());
    }
}
