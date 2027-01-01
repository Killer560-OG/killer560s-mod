package com.killer560.hub.roomsim;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where a captured room's doorways actually are, so a floor is laid out by fitting real doorways together (a one-door
 * room is the end of a branch) instead of punching holes through walls with {@link SimDoors#carveDoorway}.
 *
 * <p><b>The doorways are measured, not declared:</b> the database does not say where doors are, so this reads the
 * 3x4 window at the middle of every perimeter tile edge off the captured blocks. "Doorway" is not "air": a wither door
 * (coal blocks) and a blood door (red terracotta) are shut doorways.
 *
 * <p>The height is not searched: a doorway is the window at {@link #DOOR_FLOOR_Y}, framed by wall, which is where
 * every Hypixel doorway is. A search over y64 to y86 found openings that are not doors.
 */
public final class RoomDoors {

    /** Sides, in clockwise order starting at -Z, so {@code (side + 1) % 4} is one quarter turn clockwise. */
    public static final int NORTH = 0;
    public static final int EAST = 1;
    public static final int SOUTH = 2;
    public static final int WEST = 3;

    /** Cell steps per side, indexed by the constants above. */
    public static final int[] DX = {0, 1, 0, -1};
    public static final int[] DZ = {-1, 0, 1, 0};

    /** Blocks that can stand in a doorway: air, coal block (shut wither door), red terracotta (shut blood door), infested chiseled stone brick (the entrance gate). */
    private static final Set<String> DOORWAY_BLOCKS = Set.of(
            "minecraft:air", "minecraft:cave_air", "minecraft:void_air",
            "minecraft:coal_block", "minecraft:red_terracotta",
            "minecraft:infested_chiseled_stone_bricks");

    /** A doorway is three wide and four high; 11 of those 12 blocks must be doorway material. */
    private static final int DOOR_WIDTH = 3;
    private static final int DOOR_HEIGHT = 4;
    private static final int DOOR_MIN_MATCH = 11;

    /**
     * The floor of every Catacombs doorway, in capture (Hypixel) coordinates: the opening is y 69..72. All shipped
     * doorways measure here, with wall on both sides and a lintel. A wider height search also matched non-doors (a
     * stairwell, a tile of another room, a red terracotta panel read as a blood door).
     * {@link SimDoors#carveDoorway} cuts here; {@link #carvable} asks for floor here.
     */
    public static final int DOOR_FLOOR_Y = 69;

    /** Of the eleven blocks framing an opening (two columns of four, three over it), how many must be wall. Real doorways have all eleven; an L room's open missing quarter has none. */
    private static final int DOOR_MIN_FRAME = 8;

    /** Highest tile index a side can hold; bounds the packed edge key. */
    private static final int MAX_TILES = 8;

    /** Added to an edge's index when it lies one tile in from the room's box: an L's two walls round its missing quarter. */
    public static final int INNER = 4;

    private static final Map<String, Mask> CACHE = new ConcurrentHashMap<>();

    private RoomDoors() {
    }

    /**
     * One room's doorways, at one rotation.
     *
     * @param tilesX tiles across on X at this rotation
     * @param tilesZ tiles across on Z at this rotation
     * @param edges  packed {@code side * MAX_TILES + index} keys - see {@link #edge}
     */
    public record Mask(int tilesX, int tilesZ, Set<Integer> edges) {

        /** Whether this room has a doorway on {@code side} at tile {@code index} along it. */
        public boolean has(int side, int index) { return edges.contains(edge(side, index)); }
    }

    /** Packs a side and an index along it into one key. */
    public static int edge(int side, int index) { return side * MAX_TILES + index; }

    public static int sideOf(int packed) { return packed / MAX_TILES; }

    public static int indexOf(int packed) { return packed % MAX_TILES; }

    /**
     * The doorways of a captured room, measured once.
     *
     * @return the mask, or null when the room is unknown or not in the current capture format
     */
    public static Mask of(String name) {
        if (name == null) return null;
        Mask cached = CACHE.get(name);
        if (cached != null) return cached;
        RoomLibrary.Room room = RoomLibrary.get(name);
        if (room == null || !room.usable()) return null;
        Mask fresh = detect(room);
        if (fresh.edges().isEmpty()) {
            // Fallback for a capture whose perimeter has no measurable doorway: one door, which the layout may
            // rotate anywhere (four would make Blood a junction to route through, but it is the end of the clear).
            // The builder carves the opening.
            fresh = new Mask(fresh.tilesX(), fresh.tilesZ(), Set.of(edge(NORTH, 0)));
        }
        CACHE.put(name, fresh);
        return fresh;
    }

    /**
     * The tile edges of a room's perimeter a doorway can be CARVED through and walked both ways: a 3x4 opening cut at
     * {@link #DOOR_FLOOR_Y} reaches three blocks in from the seam; this asks whether, past the cut, the room has
     * somewhere to stand within one block of that floor (solid underfoot, feet and head free) that is open to one of the
     * room's own doorways ({@link #joined}). In the capture's own frame; rotate it with {@link #rotate} like the
     * doorway mask.
     *
     * <p>For {@code SimFloorLayout}'s last-resort fill, which carves through a neighbor's wall where it has no doorway;
     * a cut into a room with nowhere to stand fails the etherwarp planner. Every such cut is a tunnel Hypixel does not
     * have, and {@link #carveCost} says how long, so the fill can take the shortest.
     */
    public static Mask carvable(String name) {
        Map<Integer, Integer> cost = carveCost(name);
        if (cost == null) return null;
        RoomLibrary.Room room = RoomLibrary.get(name);
        return new Mask(Math.max(1, (room.sizeX - 1) / (RoomLibrary.TILE + 1)),
                Math.max(1, (room.sizeZ - 1) / (RoomLibrary.TILE + 1)), cost.keySet());
    }

    /**
     * {@link #carvable}'s edges (capture frame, packed by {@link #edge}), each with how many solid capture blocks the
     * cut removes BEHIND the wall plane: {@code SimDoors.carveDoorway} cuts three deep from the seam, and this counts
     * the two columns past the wall plane, across the opening's three columns and lower three rows (a top-row block
     * over air is kept as trim). 0 is a one-thick wall, 18 a solid wall three thick. Null when the room is unknown.
     */
    public static Map<Integer, Integer> carveCost(String name) {
        if (name == null) return null;
        Map<Integer, Integer> cached = CARVABLE.get(name);
        if (cached != null) return cached;
        RoomLibrary.Room room = RoomLibrary.get(name);
        if (room == null || !room.usable()) return null;
        int tilesX = Math.max(1, (room.sizeX - 1) / (RoomLibrary.TILE + 1));
        int tilesZ = Math.max(1, (room.sizeZ - 1) / (RoomLibrary.TILE + 1));
        java.util.BitSet joined = joined(room);
        Map<Integer, Integer> cost = new java.util.LinkedHashMap<>();
        for (int packed : outline(room, tilesX, tilesZ)) {
            int side = sideOf(packed);
            int[] w = wall(room, packed, 0);
            costAt(cost, packed, room, joined, w[0], w[1], Math.abs(DZ[side]), Math.abs(DX[side]), -DX[side], -DZ[side]);
        }
        Map<Integer, Integer> fresh = java.util.Collections.unmodifiableMap(cost);
        CARVABLE.put(name, fresh);
        return fresh;
    }

    /**
     * {@link #carveCost} of the edge on {@code side} at {@code index} of the room as PLACED at {@code degrees} (a
     * {@code tilesX x tilesZ} footprint at that rotation), or -1 when no walkable cut is there.
     */
    public static int carveCost(String name, int degrees, int tilesX, int tilesZ, int side, int index) {
        Map<Integer, Integer> cost = carveCost(name);
        if (cost == null) return -1;
        Mask back = rotate(new Mask(tilesX, tilesZ, Set.of(edge(side, index))), 360 - ((degrees % 360) + 360) % 360);
        Integer c = cost.get(back.edges().iterator().next());
        return c == null ? -1 : c;
    }

    private static void costAt(Map<Integer, Integer> cost, int packed, RoomLibrary.Room room,
                               java.util.BitSet joined, int wallX, int wallZ, int alongX, int alongZ, int inX, int inZ) {
        if (standBehind(room, joined, wallX, wallZ, alongX, alongZ, inX, inZ)) {
            cost.put(packed, solidBehind(room, wallX, wallZ, alongX, alongZ, inX, inZ));
        }
    }

    private static int solidBehind(RoomLibrary.Room room, int wallX, int wallZ, int alongX, int alongZ, int inX, int inZ) {
        int solid = 0;
        for (int in = 1; in <= 2; in++) {
            for (int w = -1; w <= 1; w++) {
                for (int y = DOOR_FLOOR_Y; y < DOOR_FLOOR_Y + DOOR_HEIGHT - 1; y++) {
                    if (!isOpen(room, wallX + inX * in + alongX * w, y, wallZ + inZ * in + alongZ * w)) {
                        solid++;
                    }
                }
            }
        }
        return solid;
    }

    private static final Map<String, Map<Integer, Integer>> CARVABLE = new ConcurrentHashMap<>();

    /**
     * From the wall at {@code (wallX, wallZ)}, stepping inward by {@code (inX, inZ)}: along any of the opening's three
     * columns ({@code (alongX, alongZ)}), a walkable floor from three blocks in (the first the carve does not reach) to
     * six, starting within one block of the carve's floor and never stepping more than one up or down. A one-block
     * ledge in front of a pit does not count, nor does a closed nook ({@link #joined}).
     */
    private static boolean standBehind(RoomLibrary.Room room, java.util.BitSet joined, int wallX, int wallZ,
                                       int alongX, int alongZ, int inX, int inZ) {
        for (int w = -1; w <= 1; w++) {
            int feet = DOOR_FLOOR_Y;
            boolean ok = true;
            for (int in = 3; in <= 6 && ok; in++) {
                int x = wallX + inX * in + alongX * w;
                int z = wallZ + inZ * in + alongZ * w;
                ok = false;
                for (int k : new int[]{0, 1, -1}) {
                    int f = feet + k;
                    if (!isOpen(room, x, f - 1, z) && isOpen(room, x, f, z) && isOpen(room, x, f + 1, z)) {
                        feet = f;
                        ok = true;
                        break;
                    }
                }
            }
            if (ok && (joined == null || joined.get(room.index(wallX + inX * 6 + alongX * w, feet,
                    wallZ + inZ * 6 + alongZ * w)))) {
                return true;
            }
        }
        return false;
    }

    /** How far under and over the doorway floor {@link #joined} looks: stairwells and pits, not over the roof. */
    private static final int JOIN_BELOW = 20;
    private static final int JOIN_ABOVE = 24;

    /**
     * The room's air ({@link RoomLibrary.Room#index}) that open air joins to one of its measured doorways, or null for a
     * room with none, where there is nothing to ask. A cut that ends anywhere else is in a closed nook (Painting has one
     * behind a wall, joined only by a gap full of signs) and seals off every room built past it.
     */
    private static java.util.BitSet joined(RoomLibrary.Room room) {
        Mask doors = detect(room);
        if (doors.edges().isEmpty()) return null;
        java.util.BitSet seen = new java.util.BitSet();
        int[] notch = RoomLShape.missingTile(room);
        if (notch != null) {
            // The quarter an L does not cover holds another room's air: no way through there.
            int x0 = room.margin + notch[0] * (RoomLibrary.TILE + 1);
            int z0 = room.margin + notch[1] * (RoomLibrary.TILE + 1);
            for (int y = Math.max(room.minY, DOOR_FLOOR_Y - JOIN_BELOW); y <= Math.min(room.maxY, DOOR_FLOOR_Y + JOIN_ABOVE); y++) {
                for (int i = 0; i < RoomLibrary.TILE * RoomLibrary.TILE; i++) {
                    seen.set(room.index(x0 + i % RoomLibrary.TILE, y, z0 + i / RoomLibrary.TILE));
                }
            }
        }
        java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
        for (int packed : doors.edges()) {
            // Just inside the wall; the wall plane itself can hold the captured door's blocks.
            int[] w = wall(room, packed, 1);
            for (int up = 0; up < DOOR_HEIGHT; up++) {
                join(room, seen, queue, w[0], DOOR_FLOOR_Y + up, w[1]);
            }
        }
        while (!queue.isEmpty()) {
            int[] c = queue.poll();
            for (int side = 0; side < 4; side++) {
                join(room, seen, queue, c[0] + DX[side], c[1], c[2] + DZ[side]);
            }
            join(room, seen, queue, c[0], c[1] - 1, c[2]);
            join(room, seen, queue, c[0], c[1] + 1, c[2]);
        }
        return seen;
    }

    private static void join(RoomLibrary.Room room, java.util.BitSet seen, java.util.ArrayDeque<int[]> queue,
                             int x, int y, int z) {
        int m = room.margin;
        // Inside the walls only: the margin is the neighbor's side of them.
        if (x <= m || z <= m || x >= room.sizeX - 1 - m || z >= room.sizeZ - 1 - m
                || y < DOOR_FLOOR_Y - JOIN_BELOW || y > DOOR_FLOOR_Y + JOIN_ABOVE || !isOpen(room, x, y, z)) {
            return;
        }
        int at = room.index(x, y, z);
        // A sign can be walked through but stops an etherwarp.
        if (seen.get(at) || room.palette.get(room.blockAt(at)).contains("_sign")) return;
        seen.set(at);
        queue.add(new int[]{x, y, z});
    }

    /** Air, or something a player walks through. A never-read block is NOT open here (unlike isDoorway). */
    private static boolean isOpen(RoomLibrary.Room room, int x, int y, int z) {
        if (x < 0 || z < 0 || x >= room.sizeX || z >= room.sizeZ || y < room.minY || y > room.maxY) return false;
        short idx = room.blockAt(room.index(x, y, z));
        if (idx < 0 || idx >= room.palette.size()) return false;
        String state = room.palette.get(idx);
        int bracket = state.indexOf('[');
        String id = bracket < 0 ? state : state.substring(0, bracket);
        return id.endsWith(":air") || id.endsWith("_air") || id.endsWith("carpet") || id.endsWith("torch")
                || id.endsWith("_button") || id.endsWith(":lever") || id.endsWith("_sign") || id.endsWith("rail")
                || id.endsWith(":vine") || id.endsWith(":ladder") || id.endsWith(":short_grass")
                || id.endsWith(":tall_grass") || id.endsWith(":cobweb") || id.endsWith("_pressure_plate");
    }

    /** Called when the library is reloaded, or the masks would outlive their rooms. */
    public static void clearCache() {
        CARVABLE.clear();
        CACHE.clear();
    }

    /**
     * The same room turned clockwise: a quarter turn takes {@code tilesX x tilesZ} to {@code tilesZ x tilesX} and
     * carries every doorway round (north becomes east, ...). The index along the side turns too and reverses in two
     * of the four cases; a mistake gives a floor with its doors a tile out. Derived from {@link RoomPlacer#rotateLocal}
     * (at 90 a local {@code (x, z)} becomes {@code (sizeZ - 1 - z, x)}) so the doors cannot disagree with the blocks.
     */
    public static Mask rotate(Mask mask, int degrees) {
        int turns = ((degrees / 90) % 4 + 4) % 4;
        Mask current = mask;
        for (int t = 0; t < turns; t++) {
            Set<Integer> next = new LinkedHashSet<>();
            for (int packed : current.edges()) {
                int side = sideOf(packed);
                int index = indexOf(packed) % INNER;
                next.add(indexOf(packed) - index + switch (side) {
                    case NORTH -> edge(EAST, index);
                    case EAST -> edge(SOUTH, current.tilesZ() - 1 - index);
                    case SOUTH -> edge(WEST, index);
                    default -> edge(NORTH, current.tilesZ() - 1 - index);
                });
            }
            current = new Mask(current.tilesZ(), current.tilesX(), next);
        }
        return current;
    }

    /**
     * The cell a doorway opens FROM, given where the room's top-left cell sits.
     *
     * @return {@code {cellX, cellZ}} of the room's own cell that the doorway is in
     */
    public static int[] doorCell(int originX, int originZ, int tilesX, int tilesZ, int side, int index) {
        if (index >= INNER) {
            int[] outer = doorCell(originX, originZ, tilesX, tilesZ, side, index - INNER);
            return new int[]{outer[0] - DX[side], outer[1] - DZ[side]};
        }
        return switch (side) {
            case NORTH -> new int[]{originX + index, originZ};
            case SOUTH -> new int[]{originX + index, originZ + tilesZ - 1};
            case WEST -> new int[]{originX, originZ + index};
            default -> new int[]{originX + tilesX - 1, originZ + index};
        };
    }

    /** Every doorway of a placed room, as {@code {cellX, cellZ, side}}. */
    public static List<int[]> doorCells(Mask mask, int originX, int originZ) {
        List<int[]> out = new ArrayList<>();
        for (int packed : mask.edges()) {
            int side = sideOf(packed);
            int[] c = doorCell(originX, originZ, mask.tilesX(), mask.tilesZ(), side, indexOf(packed));
            out.add(new int[]{c[0], c[1], side});
        }
        return out;
    }

    /** {@link #of}'s measurement for a room that is not (yet) in the library. No cache. */
    static Mask measure(RoomLibrary.Room room) { return detect(room); }

    /**
     * Reads a room's perimeter and returns the doorways in it. The wall line is {@code margin} in from the capture's
     * edge (the capture takes in one shared wall column, see {@link RoomLibrary#WALL_MARGIN}); tile centers sit
     * {@code margin + TILE/2} in and every {@code TILE + 1} after, the arithmetic {@link RoomPlacer} pastes with.
     */
    private static Mask detect(RoomLibrary.Room room) {
        int tilesX = Math.max(1, (room.sizeX - 1) / (RoomLibrary.TILE + 1));
        int tilesZ = Math.max(1, (room.sizeZ - 1) / (RoomLibrary.TILE + 1));
        Set<Integer> edges = new LinkedHashSet<>();
        for (int packed : outline(room, tilesX, tilesZ)) {
            int[] w = wall(room, packed, 0);
            int side = sideOf(packed);
            // Chambers has a shut blood door in an inner wall with a solid layer right behind it: a wall, not a way in.
            boolean plugged = indexOf(packed) >= INNER
                    && solidBehind(room, w[0], w[1], Math.abs(DZ[side]), Math.abs(DX[side]), -DX[side], -DZ[side]) > 2;
            if (!plugged && (DZ[side] != 0 ? openAlongX(room, w[0], w[1]) : openAlongZ(room, w[0], w[1]))) {
                edges.add(packed);
            }
        }
        return new Mask(tilesX, tilesZ, edges);
    }

    /** Every tile edge on the room's outside, in the capture's frame: its box's, and for an L those round its missing quarter instead. */
    private static List<Integer> outline(RoomLibrary.Room room, int tilesX, int tilesZ) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < tilesX; i++) {
            out.add(edge(NORTH, i));
            out.add(edge(SOUTH, i));
        }
        for (int j = 0; j < tilesZ; j++) {
            out.add(edge(WEST, j));
            out.add(edge(EAST, j));
        }
        int[] notch = RoomLShape.missingTile(room);
        if (notch != null) {
            for (int side = 0; side < 4; side++) {
                int index = DX[side] == 0 ? notch[0] : notch[1];
                int[] cell = doorCell(0, 0, tilesX, tilesZ, side, index);
                if (cell[0] == notch[0] && cell[1] == notch[1]) {
                    out.remove((Integer) edge(side, index));
                    out.add(edge(side, index + INNER));
                }
            }
        }
        return out;
    }

    /** The middle column of an edge's wall in the capture, {@code in} blocks inward. */
    static int[] wall(RoomLibrary.Room room, int packed, int in) {
        int side = sideOf(packed);
        int at = room.margin + RoomLibrary.TILE / 2 + indexOf(packed) % INNER * (RoomLibrary.TILE + 1);
        int deep = room.margin + in + (indexOf(packed) >= INNER ? RoomLibrary.TILE + 1 : 0);
        return switch (side) {
            case NORTH -> new int[]{at, deep};
            case SOUTH -> new int[]{at, room.sizeZ - 1 - deep};
            case WEST -> new int[]{deep, at};
            default -> new int[]{room.sizeX - 1 - deep, at};
        };
    }

    /** A doorway in a wall that runs along X (the three blocks vary in X, the wall's Z is fixed). */
    private static boolean openAlongX(RoomLibrary.Room room, int centreX, int wallZ) {
        return framedOpening((u, y) -> isDoorway(room, centreX + u, y, wallZ));
    }

    /** A doorway in a wall that runs along Z. */
    private static boolean openAlongZ(RoomLibrary.Room room, int wallX, int centreZ) {
        return framedOpening((u, y) -> isDoorway(room, wallX, y, centreZ + u));
    }

    /**
     * A doorway: the 3x4 window at {@link #DOOR_FLOOR_Y} is at least {@value #DOOR_MIN_MATCH} of 12 doorway material,
     * and at least {@value #DOOR_MIN_FRAME} of the 11 blocks round it are wall. {@code open.test(u, y)} reads the wall
     * plane at {@code u} blocks along it from the edge's center. Only that one height.
     */
    private static boolean framedOpening(java.util.function.BiPredicate<Integer, Integer> open) {
        int hits = 0;
        for (int u = -(DOOR_WIDTH / 2); u <= DOOR_WIDTH / 2; u++) {
            for (int y = DOOR_FLOOR_Y; y < DOOR_FLOOR_Y + DOOR_HEIGHT; y++) {
                if (open.test(u, y)) {
                    hits++;
                }
            }
        }
        if (hits < DOOR_MIN_MATCH) return false;
        int frame = 0;
        for (int y = DOOR_FLOOR_Y; y < DOOR_FLOOR_Y + DOOR_HEIGHT; y++) {
            if (!open.test(-(DOOR_WIDTH / 2) - 1, y)) {
                frame++;
            }
            if (!open.test(DOOR_WIDTH / 2 + 1, y)) {
                frame++;
            }
        }
        for (int u = -(DOOR_WIDTH / 2); u <= DOOR_WIDTH / 2; u++) {
            if (!open.test(u, DOOR_FLOOR_Y + DOOR_HEIGHT)) {
                frame++;
            }
        }
        return frame >= DOOR_MIN_FRAME;
    }

    /** Whether one captured block could be part of a doorway; a never-read block counts, since a sealed opening is better than a hole into the void. */
    private static boolean isDoorway(RoomLibrary.Room room, int x, int y, int z) {
        if (x < 0 || z < 0 || x >= room.sizeX || z >= room.sizeZ
                || y < room.minY || y > room.maxY) {
            return true;
        }
        short idx = room.blockAt(room.index(x, y, z));
        if (idx < 0 || idx >= room.palette.size()) return true;
        String state = room.palette.get(idx);
        int bracket = state.indexOf('[');
        return DOORWAY_BLOCKS.contains(bracket < 0 ? state : state.substring(0, bracket));
    }
}
