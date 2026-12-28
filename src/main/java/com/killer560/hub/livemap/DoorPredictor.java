package com.killer560.hub.livemap;

import com.killer560.hub.roomdatabase.RoomEntry;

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
 * not written from: 130 right, 0 wrong. The map draws these; nothing here touches the planner's layout.
 */
public final class DoorPredictor {

    static final int UNSEEN = 0;
    static final int THERE = 1;
    static final int NOTHING = 2;

    private static final int G = DungeonLayout.GRID;
    /** Rooms with one door only. */
    private static final Set<String> ONE_DOOR = Set.of("CHAMPION", "PUZZLE", "TRAP", "BLOOD", "ENTRANCE");

    private record Edge(int gap, int a, int b) {
    }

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
                if (clay[i] == null) {
                    clay[i] = LiveMapFeature.pieceClay(i);
                }
            }
        }
        int[] size = LiveMapFeature.currentFloorRooms();
        List<Integer> out = deduce(names, types, cores, clay, cells, size[0], size[1]);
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
            List<RoomPieces.Fit> fits = "FAIRY".equals(type) ? List.of() : RoomPieces.fits(name, tiles, names, cores, clay, w, h);
            Set<Integer> foot = RoomPieces.footprint(fits);
            if (foot != null) {
                Set<Integer> doors = new HashSet<>();
                for (RoomPieces.Fit f : fits) {
                    for (int[] p : RoomPieces.table().get(name).doors()) {
                        doors.add(RoomPieces.cell(f.rot(), f.cx(), f.cz(), p));
                    }
                }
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
}
