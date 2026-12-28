package com.killer560.hub.livemap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.util.ModLog;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which piece of its room a scanned tile is and which way the room is turned, and from that every tile the room covers.
 * A tile's core names the piece ({@code autopilot/door-table.json}); a few blocks round it
 * ({@code livemap/room-piece-points.json}, written by {@code tools/room-piece-points.py}) say the turn, since each stands
 * nowhere near there in another turn. All of them lie in the core's own chunk. No answer is better than a wrong one.
 */
final class RoomPieces {

    private static final int G = DungeonLayout.GRID;
    private static final int[] ROTATIONS = {0, 90, 180, 270};
    /** The share of a tile's points that must stand in its turn, and the most any other turn may show. */
    private static final double MATCH = 0.6;
    private static final double OTHER = 0.25;
    private static final int MIN_POINTS = 8;

    /** A room as recorded, seen from its clay corner: tile centers, door cells, and the tiles each core was read on. */
    record Shape(int[][] tiles, int[][] doors, Map<Integer, Set<Integer>> cores) {
    }

    /** One way a room can lie on the floor: its turn, clay corner and the grid tiles it then covers. */
    record Fit(int rot, int cx, int cz, Set<Integer> tiles) {
    }

    /** The registry name of the block at a world position, in Hypixel's heights. */
    interface BlockAt {
        String name(int x, int y, int z);
    }

    /** Read once, off the client thread when {@link #ready} is asked first. */
    private static final class Data {
        static final Map<String, Shape> TABLE = readTable();
        static String[] blocks = {};
        /** Per room and piece: dx, y, dz, {@link #blocks} index, and so on. */
        static final Map<String, int[][]> POINTS = readPoints();
    }

    private static Thread loader;
    private static volatile boolean ready;

    private RoomPieces() {
    }

    static Map<String, Shape> table() {
        return Data.TABLE;
    }

    /** Whether the tables are in memory; the first call starts reading them. Client thread. */
    static boolean ready() {
        if (!ready && loader == null) {
            loader = new Thread(() -> {
                table();
                ready = true;
            }, "killer560smod-roompieces");
            loader.setDaemon(true);
            loader.start();
        }
        return ready;
    }

    /** {clayX, clayZ, rotation} of the room whose tile centered on {@code wx, wz} has this core, or null when its blocks do not say. */
    static int[] read(String name, int core, int wx, int wz, BlockAt at) {
        Shape shape = table().get(name);
        int[][] points = Data.POINTS.get(name);
        if (shape == null || points == null) {
            return null;
        }
        Set<Integer> may = shape.cores.get(core);
        double best = 0;
        double second = 0;
        int[] clay = null;
        for (int piece = 0; piece < points.length; piece++) {
            int[] p = points[piece];
            if (p.length < 4 * MIN_POINTS || may != null && !may.contains(piece)) {
                continue;
            }
            for (int rot : ROTATIONS) {
                int hit = 0;
                for (int i = 0; i < p.length; i += 4) {
                    int[] d = turn(rot, new int[]{p[i], p[i + 2]});
                    hit += Data.blocks[p[i + 3]].equals(at.name(wx + d[0], p[i + 1], wz + d[1])) ? 1 : 0;
                }
                double share = 4.0 * hit / p.length;
                if (share > best) {
                    second = best;
                    best = share;
                    int[] d = turn(rot, shape.tiles[piece]);
                    clay = new int[]{wx - d[0], wz - d[1], rot};
                } else {
                    second = Math.max(second, share);
                }
            }
        }
        return best >= MATCH && second <= OTHER ? clay : null;
    }

    /**
     * Every way the room {@code name} can lie over {@code tiles}, its tiles read so far.
     *
     * @param names per grid tile the room read there, or null; {@code cores} its core (0 unknown); {@code clay} {clayX, clayZ,
     *              rotation} where known, or null
     */
    static List<Fit> fits(String name, List<Integer> tiles, String[] names, int[] cores, int[][] clay, int w, int h) {
        List<Fit> out = new ArrayList<>();
        Shape shape = table().get(name);
        if (shape == null || tiles.size() > shape.tiles.length) {
            return out;
        }
        for (int rot : ROTATIONS) {
            for (int[] piece : shape.tiles) {
                int[] d = turn(rot, piece);
                int cx = world(tiles.get(0) % G) - d[0];
                int cz = world(tiles.get(0) / G) - d[1];
                Set<Integer> at = place(name, shape, rot, cx, cz, tiles, names, cores, clay, w, h);
                if (at != null) {
                    out.add(new Fit(rot, cx, cz, at));
                }
            }
        }
        return out;
    }

    /** The tiles every one of these fits covers alike, or null when there is none or they differ. */
    static Set<Integer> footprint(List<Fit> fits) {
        Set<Integer> foot = fits.isEmpty() ? null : fits.get(0).tiles;
        return foot != null && fits.stream().allMatch(f -> f.tiles.equals(foot)) ? foot : null;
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
    static int cell(int rot, int cx, int cz, int[] p) {
        int[] d = turn(rot, p);
        int x = cx + d[0] - LiveMapFeature.START_X;
        int z = cz + d[1] - LiveMapFeature.START_Z;
        int s = LiveMapFeature.HALF_ROOM;
        return x < 0 || z < 0 || x % s != 0 || z % s != 0 || x / s >= G || z / s >= G ? -1 : x / s + z / s * G;
    }

    private static JsonObject open(String path) throws java.io.IOException {
        try (InputStream in = RoomPieces.class.getResourceAsStream("/assets/killer560smod/" + path)) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Map<String, Shape> readTable() {
        Map<String, Shape> read = new HashMap<>();
        try {
            for (Map.Entry<String, JsonElement> e : open("autopilot/door-table.json").entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                Map<Integer, Set<Integer>> cores = new HashMap<>();
                for (Map.Entry<String, JsonElement> c : o.getAsJsonObject("cores").entrySet()) {
                    Set<Integer> at = new HashSet<>();
                    c.getValue().getAsJsonArray().forEach(i -> at.add(i.getAsInt()));
                    cores.put(Integer.parseInt(c.getKey()), at);
                }
                read.put(e.getKey(), new Shape(pairs(o.getAsJsonArray("tiles")), pairs(o.getAsJsonArray("doors")), cores));
            }
        } catch (Exception e) {
            read.clear();   // no table: nothing is ever sure
            ModLog.get("killer560smod-livemap").error("[RoomPieces] door table not read", e);
        }
        return read;
    }

    private static Map<String, int[][]> readPoints() {
        Map<String, int[][]> read = new HashMap<>();
        try {
            JsonObject all = open("livemap/room-piece-points.json");
            Data.blocks = all.getAsJsonArray("blocks").asList().stream().map(b -> "minecraft:" + b.getAsString())
                    .toArray(String[]::new);
            for (Map.Entry<String, JsonElement> e : all.getAsJsonObject("rooms").entrySet()) {
                read.put(e.getKey(), e.getValue().getAsJsonArray().asList().stream().map(p -> p.getAsJsonArray().asList()
                        .stream().mapToInt(JsonElement::getAsInt).toArray()).toArray(int[][]::new));
            }
        } catch (Exception e) {
            read.clear();   // no points: no turn is ever read, and only several tiles settle a room
            ModLog.get("killer560smod-livemap").error("[RoomPieces] piece points not read", e);
        }
        return read;
    }

    private static int[][] pairs(JsonArray a) {
        int[][] out = new int[a.size()][];
        for (int i = 0; i < out.length; i++) {
            JsonArray p = a.get(i).getAsJsonArray();
            out[i] = new int[]{p.get(0).getAsInt(), p.get(1).getAsInt()};
        }
        return out;
    }
}
