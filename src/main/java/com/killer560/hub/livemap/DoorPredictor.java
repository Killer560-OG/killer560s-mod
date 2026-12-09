package com.killer560.hub.livemap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.util.ModLog;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Doors the floor must have although their chunk has not come yet (ac-doorpredict-1202). Only what the client already
 * holds is used: the tiles it has read, which piece of its room each one is, clay corners, gaps read as a door or as
 * nothing, and {@code autopilot/door-table.json}: where each room had a door on 289 recorded floors. A door is sure when,
 * without it, a known room would be cut off from another loaded part of the floor. Checked on 179 floors the rules were
 * not written from: 130 right, 0 wrong. Nothing here touches the map or the planner's layout; a caller may only go and
 * look.
 */
public final class DoorPredictor {

    static final int UNSEEN = 0;
    static final int THERE = 1;
    static final int NOTHING = 2;

    private static final int G = DungeonLayout.GRID;
    private static final int[] ROTATIONS = {0, 90, 180, 270};
    /** Rooms with one door only. */
    private static final Set<String> ONE_DOOR = Set.of("CHAMPION", "PUZZLE", "TRAP", "BLOOD", "ENTRANCE");

    /** For the testkit: a gap called sure whatever the floor says (a wrong call), or -1. */
    public static volatile int forcedForTest = -1;

    /** A room as recorded, seen from its clay corner: tile centers, door cells, and the tiles each core was read on. */
    private record Shape(int[][] tiles, int[][] doors, Map<Integer, Set<Integer>> cores) {
    }

    private record Edge(int gap, int a, int b) {
    }

    private static Map<String, Shape> table;

    private DoorPredictor() {
    }

    /** The gaps of the floor being played that must hold a door and that nothing has shown yet. Client thread, on demand. */
    public static List<Integer> sure(DungeonLayout layout) {
        String[] names = new String[G * G];
        String[] types = new String[G * G];
        int[] cores = new int[G * G];
        int[][] clay = new int[G * G][];
        int[] cells = new int[G * G];
        for (int i = 0; i < cells.length; i++) {
            boolean tile = (i % G) % 2 == 0 && (i / G) % 2 == 0;
            cells[i] = LiveMapFeature.isWorldScanned(i) ? THERE : !tile && LiveMapFeature.seenEmpty(i) ? NOTHING : UNSEEN;
            RoomEntry e = tile ? LiveMapFeature.scannedEntry(i) : null;
            if (e != null && e.name != null) {
                names[i] = e.name;
                types[i] = e.type;
                cores[i] = LiveMapFeature.scannedCore(i);
                clay[i] = layout.clayRotation(layout.roomOfCell(i));
            }
        }
        int[] size = LiveMapFeature.currentFloorRooms();
        List<Integer> out = deduce(names, types, cores, clay, cells, size[0], size[1]);
        if (forcedForTest >= 0 && !out.contains(forcedForTest)) {
            out.add(forcedForTest);
        }
        out.removeIf(i -> cells[i] != UNSEEN || layout.isDoor(i) || layout.roomOfCell(i) >= 0);
        return out;
    }

    private static int[] shownGaps = new int[0];
    private static int shownTick = Integer.MIN_VALUE;
    private static int shownGeneration = Integer.MIN_VALUE;

    /** {@link #sure} for the map to draw, worked out at most once a second and again on a floor reset. Display only, never fed to a planner. */
    public static int[] shown(DungeonLayout layout) {
        int tick = LiveMapFeature.tickCount();
        int generation = LiveMapFeature.resetGeneration();
        if (generation != shownGeneration || tick - shownTick >= 20 || tick < shownTick) {
            shownTick = tick;
            shownGeneration = generation;
            shownGaps = sure(layout).stream().mapToInt(Integer::intValue).toArray();
        }
        return shownGaps;
    }

    /**
     * @param names per tile its room's name, or null; {@code types} its database type; {@code cores} its core (0 unknown);
     *              {@code clay} {clayX, clayZ, rotation} or null
     * @param cells per cell {@link #UNSEEN}, {@link #THERE} (a tile, a door, a connector) or {@link #NOTHING} (a wall)
     */
    static List<Integer> deduce(String[] names, String[] types, int[] cores, int[][] clay, int[] cells, int w, int h) {
        Map<String, List<Integer>> tilesOf = new LinkedHashMap<>();
        for (int i = 0; i < names.length; i++) {
            if (names[i] != null) {
                tilesOf.computeIfAbsent(names[i], k -> new ArrayList<>()).add(i);
            }
        }
        // A room is settled when every placement left lies on the same tiles; its doors are then those of any of them.
        String[] own = new String[G * G];
        Map<String, Set<Integer>> doorsOf = new HashMap<>();
        Map<String, String> typeOf = new HashMap<>();
        for (Map.Entry<String, List<Integer>> e : tilesOf.entrySet()) {
            String name = e.getKey();
            List<Integer> tiles = e.getValue();
            String type = types[tiles.get(0)];
            Shape shape = table().get(name);
            if (shape == null || "FAIRY".equals(type) || tiles.size() > shape.tiles.length) {
                continue;
            }
            Set<Integer> foot = null;
            Set<Integer> doors = new HashSet<>();
            boolean one = true;
            for (int rot : ROTATIONS) {
                for (int[] piece : shape.tiles) {
                    int[] d = turn(rot, piece);
                    int cx = world(tiles.get(0) % G) - d[0];
                    int cz = world(tiles.get(0) / G) - d[1];
                    Set<Integer> at = place(name, shape, rot, cx, cz, tiles, names, cores, clay, w, h);
                    if (at == null) {
                        continue;
                    }
                    one &= foot == null || foot.equals(at);
                    foot = at;
                    for (int[] p : shape.doors) {
                        doors.add(cell(rot, cx, cz, p));
                    }
                }
            }
            if (foot != null && one) {
                doorsOf.put(name, doors);
                typeOf.put(name, type);
                for (int t : foot) {
                    if (own[t] != null) {
                        return new ArrayList<>();   // two rooms on one tile: something read is wrong, so nothing is sure
                    }
                    own[t] = name;
                }
            }
        }
        // A settled room is one node (its first tile), any other tile its own.
        int[] node = new int[G * G];
        Map<String, Integer> first = new HashMap<>();
        for (int i = 0; i < node.length; i++) {
            Integer f = own[i] == null ? null : first.putIfAbsent(own[i], i);
            node[i] = f == null ? i : f;
        }
        List<Edge> edges = new ArrayList<>();
        Set<Integer> sure = new HashSet<>();
        for (int t = 0; t < G * G; t++) {
            if ((t % G) % 2 != 0 || (t / G) % 2 != 0) {
                continue;
            }
            for (int step : new int[]{1, G}) {
                if (step == 1 ? t % G / 2 + 1 >= w || t / G / 2 >= h : t / G / 2 + 1 >= h || t % G / 2 >= w) {
                    continue;
                }
                int gap = t + step;
                int u = gap + step;
                if (node[t] == node[u] || cells[gap] == NOTHING || cells[gap] == UNSEEN
                        && (own[t] != null && !doorsOf.get(own[t]).contains(gap)
                        || own[u] != null && !doorsOf.get(own[u]).contains(gap))) {
                    continue;
                }
                if (cells[gap] == THERE) {
                    sure.add(gap);
                }
                edges.add(new Edge(gap, node[t], node[u]));
            }
        }
        List<Integer> out = new ArrayList<>();
        boolean again = true;
        while (again) {
            again = edges.removeIf(e -> !sure.contains(e.gap)
                    && (full(e.a, own, typeOf, edges, sure) || full(e.b, own, typeOf, edges, sure)));
            // A floor never has a loop of doors.
            List<Edge> loops = new ArrayList<>();
            for (Edge e : edges) {
                if (!sure.contains(e.gap) && own[e.a] != null && own[e.b] != null
                        && reach(e.a, -1, edges, sure).contains(e.b)) {
                    loops.add(e);
                }
            }
            again |= edges.removeAll(loops);
            for (Edge e : edges) {
                if (sure.contains(e.gap) || own[e.a] == null && own[e.b] == null) {
                    continue;
                }
                Set<Integer> side = reach(e.a, e.gap, edges, null);
                if (!side.contains(e.b) && solid(side, own, cells) && solid(reach(e.b, e.gap, edges, null), own, cells)) {
                    sure.add(e.gap);
                    out.add(e.gap);
                    again = true;
                }
            }
        }
        return out;
    }

    /** The tiles the room covers placed this way, or null when it cannot lie so. */
    private static Set<Integer> place(String name, Shape shape, int rot, int cx, int cz, List<Integer> tiles, String[] names,
                                      int[] cores, int[][] clay, int w, int h) {
        Map<Integer, Integer> piece = new HashMap<>();
        for (int i = 0; i < shape.tiles.length; i++) {
            int c = cell(rot, cx, cz, shape.tiles[i]);
            if (c < 0 || (c % G) % 2 != 0 || (c / G) % 2 != 0 || c % G >= 2 * w || c / G >= 2 * h
                    || names[c] != null && !names[c].equals(name)) {
                return null;
            }
            piece.put(c, i);
        }
        for (int t : tiles) {
            Integer i = piece.get(t);
            Set<Integer> may = shape.cores.get(cores[t]);
            if (i == null || may != null && !may.contains(i)
                    || clay[t] != null && (clay[t][0] != cx || clay[t][1] != cz || clay[t][2] != rot)) {
                return null;
            }
        }
        return piece.keySet();
    }

    /** A settled room of a one-door type that already has its door. */
    private static boolean full(int node, String[] own, Map<String, String> typeOf, List<Edge> edges, Set<Integer> sure) {
        String type = own[node] == null ? null : typeOf.get(own[node]);
        return type != null && ONE_DOOR.contains(type)
                && edges.stream().anyMatch(e -> (e.a == node || e.b == node) && sure.contains(e.gap));
    }

    /** Nodes joined to {@code from} without the gap {@code skip}, over the gaps {@code only} (null: every one left). */
    private static Set<Integer> reach(int from, int skip, List<Edge> edges, Set<Integer> only) {
        Set<Integer> seen = new HashSet<>(Set.of(from));
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Edge e : edges) {
                if (e.gap != skip && (only == null || only.contains(e.gap)) && seen.contains(e.a) != seen.contains(e.b)) {
                    seen.add(e.a);
                    seen.add(e.b);
                    grew = true;
                }
            }
        }
        return seen;
    }

    /** Whether a part of the floor holds something really there (an unread slot may be no room at all). */
    private static boolean solid(Set<Integer> part, String[] own, int[] cells) {
        return part.stream().anyMatch(n -> own[n] != null || cells[n] == THERE);
    }

    private static int world(int g) {
        return LiveMapFeature.START_X + g * LiveMapFeature.HALF_ROOM;
    }

    private static int[] turn(int rot, int[] p) {
        return switch (rot) {
            case 90 -> new int[]{-p[1], p[0]};
            case 180 -> new int[]{-p[0], -p[1]};
            case 270 -> new int[]{p[1], -p[0]};
            default -> p;
        };
    }

    /** The grid cell whose center is the room's point {@code p}, or -1. */
    private static int cell(int rot, int cx, int cz, int[] p) {
        int[] d = turn(rot, p);
        int x = cx + d[0] - LiveMapFeature.START_X;
        int z = cz + d[1] - LiveMapFeature.START_Z;
        int s = LiveMapFeature.HALF_ROOM;
        return x < 0 || z < 0 || x % s != 0 || z % s != 0 || x / s >= G || z / s >= G ? -1 : x / s + z / s * G;
    }

    private static Map<String, Shape> table() {
        if (table == null) {
            Map<String, Shape> read = new HashMap<>();
            try (InputStream in = DoorPredictor.class.getResourceAsStream("/assets/killer560smod/autopilot/door-table.json")) {
                JsonObject all = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                for (Map.Entry<String, JsonElement> e : all.entrySet()) {
                    JsonObject o = e.getValue().getAsJsonObject();
                    Map<Integer, Set<Integer>> cores = new HashMap<>();
                    for (Map.Entry<String, JsonElement> c : o.getAsJsonObject("cores").entrySet()) {
                        Set<Integer> at = new HashSet<>();
                        c.getValue().getAsJsonArray().forEach(i -> at.add(i.getAsInt()));
                        cores.put(Integer.parseInt(c.getKey()), at);
                    }
                    read.put(e.getKey(), new Shape(points(o.getAsJsonArray("tiles")), points(o.getAsJsonArray("doors")), cores));
                }
            } catch (Exception e) {
                read.clear();   // no table: nothing is ever sure
                ModLog.get("killer560smod-livemap").error("[DoorPredictor] door table not read", e);
            }
            table = read;
        }
        return table;
    }

    private static int[][] points(JsonArray a) {
        int[][] out = new int[a.size()][];
        for (int i = 0; i < out.length; i++) {
            JsonArray p = a.get(i).getAsJsonArray();
            out[i] = new int[]{p.get(0).getAsInt(), p.get(1).getAsInt()};
        }
        return out;
    }
}
