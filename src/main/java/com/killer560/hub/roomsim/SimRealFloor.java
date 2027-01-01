package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.predict.LayoutGuesser;
import com.killer560.hub.livemap.predict.RoomDoorways;
import com.killer560.hub.livemap.predict.RoomOdds;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Lays out a floor the way Hypixel's floors are: the map guess draws a whole floor from what it counted on logged floors
 * ({@link LayoutGuesser#floor}), and this names its rooms by their real odds ({@link RoomOdds}) and turns each so its own
 * doorways meet the doors. {@link SimFloorLayout} stays for what no real floor looks like (a pin in an odd place, a filter
 * that leaves too few rooms).
 */
public final class SimRealFloor {

    private static final int W = LayoutGuesser.W;
    private static final int T = LayoutGuesser.T;
    /** How much a room on the last floors is held back: between equals only, see {@link #weight}. */
    private static final double RECENCY = 0.5;
    /** Floors drawn before giving up (as many again with any length of walk, for a set number of rooms), and draws for each. */
    private static final int FLOORS = 6;
    private static final int DRAWS = 1500;
    /** What a door with nothing to stand on behind the wall costs: no floor keeps one. */
    private static final int BLIND = 1000;
    /** The price of a doorway cut through a solid wall. */
    private static final int SOLID = 19;

    /** A room that can be placed: {@code turn} is its capture's own quarter turns against the database's, {@code notch} the tile an L leaves out. */
    private record Room(String name, String type, int shape, RoomDoors.Mask doors, int turn, Set<Integer> sides, int[] notch) {

        /** {@link #notch} once turned, as {@link SimFloorLayout.Placement#hole} numbers it, or -1. */
        int hole(int rotation) {
            if (notch == null) {
                return -1;
            }
            int[] at = RoomLShape.turned(notch, rotation);
            return at[1] * 2 + at[0];
        }
    }

    private final Map<String, Room> pool = new HashMap<>();
    private final int floor;
    private final int across;
    private final int down;
    private final Random rng;
    private final Map<Integer, Room> pins = new HashMap<>();

    private SimRealFloor(int floor, int across, int down, Random rng) {
        this.floor = floor;
        this.across = across;
        this.down = down;
        this.rng = rng;
    }

    /**
     * @param floor        0 (entrance) to 7
     * @param puzzles      how many, {@link SimSlider#RANDOM} as often as on real floors
     * @param roomsToBlood the same
     * @return null when nothing like a real floor holds what was asked
     */
    public static SimFloorLayout.PinnedFloor generate(Map<String, RoomLibrary.Room> usable, int floor, int across, int down,
                                               int puzzles, int roomsToBlood, Map<Integer, String> pinned, Random rng) {
        SimRealFloor f = new SimRealFloor(floor, across, down, rng);
        int[] most = new int[LayoutGuesser.SHAPE_TILES.length];
        Map<String, Integer> types = new HashMap<>();
        for (Map.Entry<String, RoomLibrary.Room> e : usable.entrySet()) {
            Room r = f.room(e.getKey(), e.getValue());
            if (r == null) {
                continue;
            }
            f.pool.put(r.name, r);
            most[r.shape]++;
            types.merge(r.type, 1, Integer::sum);
        }
        if (!types.keySet().containsAll(Set.of("ENTRANCE", "BLOOD", "FAIRY", "NORMAL"))) {
            return null;
        }
        if (pinned != null) {
            for (Map.Entry<Integer, String> pin : pinned.entrySet()) {
                Room r = f.pool.get(pin.getValue());
                if (r == null || f.pins.containsValue(r)) {
                    return null;
                }
                f.pins.put(pin.getKey(), r);
            }
        }
        int puzzleRooms = types.getOrDefault("PUZZLE", 0) - (f.pool.containsKey("Higher Blaze") && f.pool.containsKey("Lower Blaze") ? 1 : 0);
        boolean rare = types.containsKey("RARE") && f.pins.values().stream().noneMatch(r -> r.type.equals("RARE"));
        boolean ownWalk = roomsToBlood != SimSlider.RANDOM;
        // Drawn once for all tries: a new count each time would favor those that are easy to lay.
        int drawn = -1;
        for (int i = 0; i < (ownWalk ? 2 * FLOORS : FLOORS); i++) {
            LayoutGuesser.View view = f.view();
            if (view == null) {
                return null;
            }
            if (puzzles != SimSlider.RANDOM) {
                view.puzzles = Math.min(puzzles, puzzleRooms);
                int there = 0;
                for (Room r : f.pins.values()) {
                    there += r.type.equals("PUZZLE") ? 1 : 0;
                }
                view.puzzles = Math.max(there, view.puzzles);
            } else if (i < FLOORS / 2) {
                view.puzzles = drawn;
            }
            LayoutGuesser.Plan plan = LayoutGuesser.floor(view, new LayoutGuesser.Ask(most, puzzleRooms,
                    ownWalk ? roomsToBlood : -1, types.containsKey("CHAMPION") ? 1 : 0,
                    floor >= 3 && types.containsKey("TRAP") ? 1 : 0, rare, i >= FLOORS), rng.nextLong(), DRAWS);
            drawn = view.puzzles;
            SimFloorLayout.Floor laid = plan == null ? null : f.name(plan);
            if (laid != null) {
                SimFloorLayout.remember(laid);
                List<String> kept = new ArrayList<>();
                f.pins.values().forEach(r -> kept.add(r.name));
                return new SimFloorLayout.PinnedFloor(laid, kept, List.of(), List.of());
            }
        }
        return null;
    }

    private Room room(String name, RoomLibrary.Room capture) {
        RoomDoors.Mask doors = RoomDoors.of(name);
        if (doors == null) {
            return null;
        }
        int tiles = doors.tilesX() * doors.tilesZ();
        boolean line = doors.tilesX() == 1 || doors.tilesZ() == 1;
        int shape = "L".equalsIgnoreCase(SimFloorGen.shapeOf(name)) ? LayoutGuesser.SL : tiles == 1 ? LayoutGuesser.S11
                : tiles == 2 ? LayoutGuesser.S12 : tiles == 3 ? LayoutGuesser.S13
                : tiles == 4 ? line ? LayoutGuesser.S14 : LayoutGuesser.S22 : -1;
        int[] notch = shape == LayoutGuesser.SL ? RoomLShape.missingTile(capture) : null;
        if (shape < 0 || shape == LayoutGuesser.SL && notch == null) {
            return null;
        }
        String type = SimFloorLayout.isTrap(name, SimFloorGen.typeOf(name)) ? "TRAP" : SimFloorGen.typeOf(name).toUpperCase(Locale.ROOT);
        int turn = RoomCaptureRotation.of(capture) / 90;
        return new Room(name, type, shape, doors, turn, shape == LayoutGuesser.S11 ? sides(name, type, doors, turn) : Set.of(), notch);
    }

    /** The sides a one-tile room has its doorways on, in its capture's frame. The capture shows only those open on the run it is from. */
    private static Set<Integer> sides(String name, String type, RoomDoors.Mask doors, int turn) {
        int doorways = RoomDoorways.of(name);
        if (type.equals("FAIRY") || doorways == RoomDoorways.FOUR) {
            return Set.of(0, 1, 2, 3);
        }
        if (type.equals("NORMAL") && doorways == RoomDoorways.THREE) {
            return Set.of(turn % 4, (RoomDoors.SOUTH + turn) % 4, (RoomDoors.WEST + turn) % 4);
        }
        Set<Integer> out = new HashSet<>();
        for (int edge : doors.edges()) {
            out.add(RoomDoors.sideOf(edge));
        }
        return out;
    }

    /** An empty floor with his pinned rooms on it, or null when one cannot lie there. */
    private LayoutGuesser.View view() {
        LayoutGuesser.View v = new LayoutGuesser.View(floor, across, down);
        int main = LayoutGuesser.mainColumns(floor, v.cols);
        for (Map.Entry<Integer, Room> pin : pins.entrySet()) {
            Room r = pin.getValue();
            int c = pin.getKey() % W;
            int z = pin.getKey() / W;
            boolean turned = rng.nextBoolean();
            int[] tiles = null;
            int first = r.notch == null ? 0 : rng.nextInt(4);
            for (int way = 0; way < (r.notch == null ? 2 : 4) && tiles == null; way++, turned = !turned) {
                tiles = tiles(v, c, z, turned ? r.doors.tilesZ() : r.doors.tilesX(), turned ? r.doors.tilesX() : r.doors.tilesZ(),
                        r.hole((first + way) % 4 * 90));
            }
            if (tiles == null || Arrays.stream(tiles).anyMatch(t -> t % W >= main) && !r.type.equals("PUZZLE")) {
                return null;
            }
            int id = v.addRoom(Arrays.asList(LayoutGuesser.TYPE_NAMES).indexOf(r.type), r.shape, true, tiles);
            v.roomDoors[id] = r.type.equals("NORMAL") && r.shape == LayoutGuesser.S11 ? RoomDoorways.of(r.name) : 0;
        }
        return v;
    }

    private static int[] tiles(LayoutGuesser.View v, int c, int z, int w, int h, int hole) {
        int[] out = new int[hole < 0 ? w * h : w * h - 1];
        int n = 0;
        for (int dz = 0; dz < h; dz++) {
            for (int dx = 0; dx < w; dx++) {
                if (dz * 2 + dx == hole) {
                    continue;
                }
                if (c + dx >= v.cols || z + dz >= v.rows || v.room[(z + dz) * W + c + dx] != LayoutGuesser.UNKNOWN) {
                    return null;
                }
                out[n++] = (z + dz) * W + c + dx;
            }
        }
        return out;
    }

    /** One room of the drawn floor and the doors it has there, as {@link RoomDoors} packs them. */
    private static final class Slot {
        int tile;
        int w;
        int h;
        int shape;
        /** The cell of its box an L leaves out, as {@link SimFloorLayout.Placement#hole}; else -1. */
        int hole = -1;
        String type;
        final Set<Integer> doors = new HashSet<>();
        Room room;
        int rotation;
    }

    private SimFloorLayout.Floor name(LayoutGuesser.Plan plan) {
        List<Slot> slots = new ArrayList<>();
        for (int t = 0; t < T; t++) {
            if (plan.mask[t] == 0 || Long.numberOfTrailingZeros(plan.mask[t]) != t) {
                continue;
            }
            Slot s = new Slot();
            s.shape = LayoutGuesser.shapeOf(plan.mask[t]);
            s.type = LayoutGuesser.TYPE_NAMES[plan.type[t]];
            int left = W;
            int right = 0;
            for (long m = plan.mask[t]; m != 0; m &= m - 1) {
                int at = Long.numberOfTrailingZeros(m);
                left = Math.min(left, at % W);
                right = Math.max(right, at % W);
                s.h = at / W - t / W + 1;
            }
            s.tile = t / W * W + left;
            s.w = right - left + 1;
            for (int i = 0; i < s.w * s.h; i++) {
                if ((plan.mask[t] >> s.tile + i / s.w * W + i % s.w & 1) == 0) {
                    s.hole = i;
                }
            }
            for (int i = 0; i < s.w * s.h; i++) {
                if (i == s.hole) {
                    continue;
                }
                int x = i % s.w;
                int z = i / s.w;
                int at = s.tile + z * W + x;
                door(plan, s, at >= W ? LayoutGuesser.south(at - W) : -1, RoomDoors.edge(RoomDoors.NORTH, x), z > 0);
                door(plan, s, LayoutGuesser.south(at), RoomDoors.edge(RoomDoors.SOUTH, x), z < s.h - 1);
                door(plan, s, at % W > 0 ? LayoutGuesser.east(at - 1) : -1, RoomDoors.edge(RoomDoors.WEST, z), x > 0);
                door(plan, s, LayoutGuesser.east(at), RoomDoors.edge(RoomDoors.EAST, z), x < s.w - 1);
            }
            slots.add(s);
        }
        Set<String> used = new HashSet<>();
        for (Slot s : slots) {
            s.room = pins.get(s.tile);
            if (s.room != null) {
                used.add(s.room.name);
            }
        }
        for (Slot s : slots) {
            if (s.room == null && (s.room = pick(s, used)) == null) {
                return null;
            }
            used.add(s.room.name);
            s.rotation = rotation(s, s.room);
        }
        // Two rooms of one kind trade places where that leaves fewer walls to cut.
        for (Slot a : slots) {
            for (Slot b : slots) {
                if (a == b || a.tile > b.tile || a.shape != b.shape || !a.type.equals(b.type) || pins.containsKey(a.tile)
                        || pins.containsKey(b.tile)) {
                    continue;
                }
                int there = rotation(a, b.room);
                int here = rotation(b, a.room);
                if (cut(a, b.room, there) + cut(b, a.room, here) < cut(a, a.room, a.rotation) + cut(b, b.room, b.rotation)) {
                    Room r = a.room;
                    a.room = b.room;
                    b.room = r;
                    a.rotation = there;
                    b.rotation = here;
                }
            }
        }
        List<SimFloorLayout.Placement> rooms = new ArrayList<>();
        List<int[]> shut = new ArrayList<>();
        for (Slot s : slots) {
            if (cut(s, s.room, s.rotation) >= BLIND) {
                return null;
            }
            rooms.add(new SimFloorLayout.Placement(s.room.name, s.rotation, s.tile % W, s.tile / W, s.w, s.h, 0, s.room.type, s.hole));
            for (int edge : RoomDoors.rotate(s.room.doors, s.rotation).edges()) {
                if (!s.doors.contains(edge)) {
                    int[] cell = RoomDoors.doorCell(s.tile % W, s.tile / W, s.w, s.h, RoomDoors.sideOf(edge), RoomDoors.indexOf(edge));
                    shut.add(new int[]{cell[0], cell[1], RoomDoors.sideOf(edge)});
                }
            }
        }
        List<SimFloorLayout.Link> links = new ArrayList<>();
        List<SimFloorLayout.Link> walk = new ArrayList<>();
        for (int e = 0; e < 2 * T; e++) {
            if (plan.door[e]) {
                int a = e / 2;
                int b = (e & 1) == 0 ? a + 1 : a + W;
                SimFloorLayout.Link link = new SimFloorLayout.Link(a % W, a / W, b % W, b / W);
                links.add(link);
                if (plan.wither[e]) {
                    walk.add(link);
                }
            }
        }
        return new SimFloorLayout.Floor(rooms, links, shut, walk.size(), walk);
    }

    /** @param inner the edge is not on the slot's box: a door only an L has, into the quarter it leaves out */
    private static void door(LayoutGuesser.Plan plan, Slot s, int edge, int packed, boolean inner) {
        if (edge >= 0 && plan.door[edge]) {
            s.doors.add(inner ? packed + RoomDoors.INNER : packed);
        }
    }

    /** One puzzle on Hypixel: a floor holds at most one of the two. */
    private static final Set<String> BLAZES = Set.of("Higher Blaze", "Lower Blaze");

    private Room pick(Slot s, Set<String> used) {
        List<Room> fit = new ArrayList<>();
        double sum = 0;
        for (Room r : pool.values()) {
            if (r.shape == s.shape && r.type.equals(s.type) && !used.contains(r.name)
                    && !(BLAZES.contains(r.name) && !Collections.disjoint(BLAZES, used))
                    && (r.shape != LayoutGuesser.S11 || rotation(s, r) >= 0)) {
                fit.add(r);
                sum += weight(r);
            }
        }
        double at = rng.nextDouble() * sum;
        for (Room r : fit) {
            at -= weight(r);
            if (at < 0) {
                return r;
            }
        }
        return fit.isEmpty() ? null : fit.get(fit.size() - 1);
    }

    /** A room twice as likely is also twice as recent in the long run, so its recency counts half: the odds hold over many floors. */
    private double weight(Room r) {
        double odds = RoomOdds.of(r.name, floor);
        return odds * Math.exp(-RECENCY * SimFloorLayout.recency(r.name) / odds);
    }

    /**
     * The paste rotation that puts the room's doorways on the slot's doors, -1 when none does. Hypixel turns a 2x2 and the
     * Fairy Room not at all and a long or straight-through room only by 0 or 90 (in the database's frame).
     */
    private int rotation(Slot s, Room r) {
        int first = rng.nextInt(4);
        int spare = -1;
        for (int i = 0; i < 4; i++) {
            int q = (first + i) % 4;
            int turned = (q + r.turn) % 4;
            if (s.shape == LayoutGuesser.SL) {
                if (r.hole(q * 90) == s.hole) {
                    return q * 90;
                }
                continue;
            }
            if (s.shape != LayoutGuesser.S11) {
                if ((q % 2 == 0 ? r.doors.tilesX() : r.doors.tilesZ()) == s.w && turned < (s.shape == LayoutGuesser.S22 ? 1 : 2)) {
                    return q * 90;
                }
                continue;
            }
            if (r.type.equals("FAIRY")) {
                if (turned == 0) {
                    return q * 90;
                }
                continue;
            }
            Set<Integer> sides = new HashSet<>();
            for (int side : r.sides) {
                sides.add(RoomDoors.edge((side + q) % 4, 0));
            }
            if (sides.equals(s.doors)) {
                if (RoomDoorways.of(r.name) != RoomDoorways.STRAIGHT || turned < 2) {
                    return q * 90;
                }
                spare = q * 90;
            }
        }
        return spare;
    }

    /** What the doors cost that are not open in the capture: a cut each, and the blocks behind the wall. */
    private static int cut(Slot s, Room r, int rotation) {
        if (rotation < 0) {
            return BLIND;
        }
        Set<Integer> open = RoomDoors.rotate(r.doors, rotation).edges();
        int cost = 0;
        for (int edge : s.doors) {
            if (!open.contains(edge)) {
                int behind = RoomDoors.carveCost(r.name, rotation, s.w, s.h, RoomDoors.sideOf(edge), RoomDoors.indexOf(edge));
                // A one-tile room only gets doors where it has doorways, so one the check cannot see is there (Duncan's has stairs to the sides).
                cost += behind >= 0 ? 1 + behind : s.shape == LayoutGuesser.S11 ? SOLID : BLIND;
            }
        }
        return cost;
    }
}
