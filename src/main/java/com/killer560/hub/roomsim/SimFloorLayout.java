package com.killer560.hub.roomsim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Lays a floor out by fitting rooms' real doorways together: start at the entrance, take an unused doorway, and
 * find a room and rotation whose own doorway faces back through it.
 *
 * <p>Connectivity is by construction: a room is only placed by attaching it to a doorway of a placed room, so a
 * one-door room takes a doorway and offers none, and puzzles and traps end branches without being told to.
 *
 * <p>Every legal (room, rotation, position) is scored: a doorway meeting a neighbor's doorway is worth most (loops),
 * one onto a free cell something (growth), one facing a neighbor's blank wall costs (it must be bricked up). Size is
 * traded against doorway count: preferring many doors always picks 2x2s, preferring small rooms stalls the floor.
 */
public final class SimFloorLayout {

    private static final org.slf4j.Logger LOGGER =
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim");

    /** The room grid inside {@link com.killer560.hub.livemap.DungeonLayout}'s 11x11. */
    public static final int GRID = (com.killer560.hub.livemap.DungeonLayout.GRID + 1) / 2;

    /**
     * The part of the {@link #GRID}x{@link #GRID} a floor may use, {@code {across, down}} from the north-west corner:
     * a real floor fills its own rectangle ({@code LiveMapFeature.floorRooms}). Cell indices stay {@code z * GRID + x};
     * only the bounds change, per thread, for the one {@link #generate} call that set them.
     */
    private static final ThreadLocal<int[]> BOUNDS = ThreadLocal.withInitial(() -> new int[]{GRID, GRID});

    private static int gw() { return BOUNDS.get()[0]; }

    private static int gh() { return BOUNDS.get()[1]; }

    private static boolean inside(int x, int z) {
        int[] b = BOUNDS.get();
        return x >= 0 && z >= 0 && x < b[0] && z < b[1];
    }

    /**
     * The most puzzles a floor of {@code across x down} can be relied on to hold with this many rooms to blood;
     * {@link Integer#MAX_VALUE} where nothing smaller binds. A long path to blood and many one-door puzzles compete for
     * a small floor's cells; every combination that ever came out short in {@code tools/layoutsim} sweeps is left out.
     */
    public static int maxPuzzles(int across, int down, int roomsToBlood) {
        int area = across * down;
        if (area <= 16) {
            return switch (roomsToBlood) {
                case 0, 1, 2, 3 -> 4;
                case 4, 5 -> 3;
                case 6 -> 2;
                default -> 0;   // beyond maxRoomsToBlood
            };
        }
        if (area <= 20) return roomsToBlood <= 4 ? 5 : roomsToBlood <= 6 ? 4 : roomsToBlood == 7 ? 3 : 2;
        if (area <= 25) return roomsToBlood >= 8 ? 4 : Integer.MAX_VALUE;
        return Integer.MAX_VALUE;
    }

    /** The longest Rooms to blood a floor of {@code across x down} can be relied on to hold (see {@link #maxPuzzles}). */
    public static int maxRoomsToBlood(int across, int down) { return across * down <= 16 ? 6 : Integer.MAX_VALUE; }

    private static boolean insideCell(int cell) { return inside(cell % GRID, cell / GRID); }

    /** One room, placed. {@code rotation} is degrees clockwise, as {@link RoomPlacer.PasteJob} takes it. */
    public record Placement(String name, int rotation, int originX, int originZ,
                            int cellsX, int cellsZ, int depth, String type, int hole) {
        Placement(String name, int rotation, int originX, int originZ, int cellsX, int cellsZ, int depth, String type) {
            this(name, rotation, originX, originZ, cellsX, cellsZ, depth, type, -1);
        }

        /** Whether the room stands on the cell {@code dx, dz} of its box: an L leaves one ({@code hole}, {@code dz * 2 + dx}) out. */
        public boolean covers(int dx, int dz) { return dz * 2 + dx != hole; }
    }

    /** A doorway between two room cells. */
    public record Link(int aX, int aZ, int bX, int bZ) {
    }

    /**
     * A laid-out floor. {@code openDoors} are doorways with nothing on the other side.
     *
     * @param spine the links of the Entrance-to-Blood path, in order from the entrance - see {@link #doorLinks}.
     *              Empty when the floor was not laid out along a planned path.
     */
    public record Floor(List<Placement> rooms, List<Link> links, List<int[]> openDoors, int bloodDepth,
                        List<Link> spine) {
    }

    /**
     * A floor laid out AROUND rooms he placed by hand, and what could not be honored.
     *
     * <p>A pinned room that cannot be connected at its cell is REMOVED from {@code floor} (never left unreachable),
     * and its name and reason land in {@code unusedPins}, each as {@code "Name - reason"}.
     *
     * @param honouredPins names of the pinned rooms that ARE on the floor, at the cell he put them
     * @param unusedPins   {@code "Name - reason"} per pinned room that could not be used
     * @param missed       what the kept floor misses of what it was asked for ({@link #shortfalls}), empty when it
     *                     is exact. The map designer's room filters read it to know a filtered pool was too small.
     */
    public record PinnedFloor(Floor floor, List<String> honouredPins, List<String> unusedPins, List<String> missed) {
    }

    /** One room he pinned: the cell he put it at, and the room itself. */
    private record Pin(String name, int cellX, int cellZ, Candidate candidate) {
    }

    /**
     * One attempt's outcome: the floor, and the pins that attempt could not use.
     *
     * @param unusedNames the bare room names, so {@link #run} can lay the floor out again without them
     * @param unusedNotes the same, as {@code "Name - reason"} for the caller to show him
     */
    private record Grown(Floor floor, List<String> reached, List<String> unusedNames,
                         List<String> unusedNotes) {
    }

    /** A room the layout may use: its name, type, and its doorways at all four rotations. */
    private record Candidate(String name, String type, RoomDoors.Mask[] byRotation) {

        int doorCount() { return byRotation[0].edges().size(); }

        int area(int rotationIndex) { return byRotation[rotationIndex].tilesX() * byRotation[rotationIndex].tilesZ(); }
    }

    /** A doorway of a placed room that nothing has been attached to yet. */
    private static final class Stub {
        final int cellX;
        final int cellZ;
        final int side;
        /** Doorways from the entrance to the room that owns this stub; not final, a pinned room's is set by {@link #wakePins}. */
        int depth;
        final int owner;

        Stub(int cellX, int cellZ, int side, int depth, int owner) {
            this.cellX = cellX;
            this.cellZ = cellZ;
            this.side = side;
            this.depth = depth;
            this.owner = owner;
        }
    }

    /** Floors laid out before settling for the best; {@link #generate} stops at the first FINISHED one (blood room, room count, cell target). */
    private static final int ATTEMPTS = 30;

    /** Attempts with PINNED rooms: a pin is a fixed obstacle, so an attempt can fail for reasons only a retry fixes. */
    private static final int PINNED_ATTEMPTS = 150;

    private static final List<Pin> NO_PINS = List.of();

    /** Rooms of which a generated floor holds at most ONE between them; a drawn map is not filtered. */
    private static final java.util.List<java.util.Set<String>> EXCLUSIVE_GROUPS = java.util.List.of(
            java.util.Set.of("higher blaze", "lower blaze"),
            // Hypixel does put these two on one floor (SimRealFloor does); kept here so an old seed still lays the same floor.
            java.util.Set.of("quiz", "three weirdos"));

    private SimFloorLayout() {
    }

    /** Whether this room is shut out by one already on the floor - see {@link #EXCLUSIVE_GROUPS}. */
    static boolean excluded(String name, Set<String> used) {
        String lower = name.toLowerCase(Locale.ROOT);
        for (java.util.Set<String> group : EXCLUSIVE_GROUPS) {
            if (!group.contains(lower)) continue;
            for (String taken : used) {
                if (group.contains(taken.toLowerCase(Locale.ROOT))) return true;
            }
        }
        return false;
    }

    /**
     * Lays out the best of {@link #ATTEMPTS} floors. The target is CELLS, not rooms: a 1x2 covers two and a 2x2 four,
     * so a room count alone leaves a floor with rows missing.
     *
     * @param minRooms   the fewest rooms the floor may have, so a floor of big rooms is still a floor
     * @param wantCells  how many of the {@link #GRID}x{@link #GRID} room slots to fill - the real target
     * @param puzzles    how many puzzle rooms the floor gets (the "Puzzles" slider; see {@link #ensurePuzzles})
     * @param roomsToBlood the "Rooms to blood" slider: rooms on the Entrance-to-Blood path NOT counting the
     *                     Entrance, the Fairy or Blood. The path is exactly Entrance, these rooms with the Fairy
     *                     among them, Blood - see {@link #planSpine}
     * @return the floor, or null when there is not even an entrance room captured
     */
    public static Floor generate(Map<String, RoomLibrary.Room> usable, int minRooms, int wantCells,
                                 int puzzles, int roomsToBlood, Random rng) {
        PinnedFloor out = run(usable, minRooms, wantCells, puzzles, roomsToBlood, null, rng);
        return out == null ? null : out.floor();
    }

    /**
     * The same, but built AROUND rooms he placed by hand. Each pinned room is at its cell; the ROTATION is chosen
     * here, since it decides which sides the doorways face and so whether the floor can reach the room.
     *
     * <p>The random generator's guarantees hold. A pin can be UNREACHABLE (a one-door room in a corner facing the
     * edge): the attempt is retried, and failing that the room is left off and named in
     * {@link PinnedFloor#unusedPins()}. A pinned Entrance IS the entrance. The floor stays inside its own
     * {@code across x down} rectangle at the north-west corner; {@code wantCells} is capped to it.
     *
     * @param pinned cell index {@code cellZ * GRID + cellX} to room name, as the map designer keys it
     */
    public static PinnedFloor generate(Map<String, RoomLibrary.Room> usable, int minRooms, int wantCells,
                                       int puzzles, int roomsToBlood, Map<Integer, String> pinned, Random rng,
                                       int across, int down) {
        int[] before = BOUNDS.get();
        BOUNDS.set(new int[]{Math.max(1, Math.min(GRID, across)), Math.max(1, Math.min(GRID, down))});
        try {
            return run(usable, minRooms, Math.min(wantCells, gw() * gh()), puzzles, roomsToBlood, pinned, rng);
        } finally {
            BOUNDS.set(before);
        }
    }

    /**
     * How many whole floors {@link #run} lays out before settling for the one that misses the fewest exact
     * requirements ({@link #shortfalls}). The finishing passes run after the attempt loop picked its floor and can
     * fall short with no way back (a full grid cannot take another room), so another whole floor (~3 ms; 100-250 ms
     * with pins, hence the smaller cap) is the cheap answer.
     */
    private static final int FLOOR_RETRIES = 12;
    private static final int PINNED_FLOOR_RETRIES = 4;

    /**
     * Past this, {@link #run} keeps the best floor it has rather than laying out another: the designer plans on the
     * render thread, and a request a small floor cannot hold missed on all 12 floors (a 2.3 s freeze). An exact
     * floor takes 3-40 ms and is never cut short.
     */
    private static final long RETRY_BUDGET_NANOS = 400_000_000L;

    /** This thread's CPU time, not the wall clock: a busy machine must not cut the retries short. */
    private static long budgetClock() {
        java.lang.management.ThreadMXBean t = java.lang.management.ManagementFactory.getThreadMXBean();
        return t.isCurrentThreadCpuTimeSupported() ? t.getCurrentThreadCpuTime() : System.nanoTime();
    }

    /** The one attempt loop both {@link #generate} overloads use. {@code pinned} may be null or empty. */
    private static PinnedFloor run(Map<String, RoomLibrary.Room> usable, int minRooms, int wantCells,
                                   int puzzles, int roomsToBlood, Map<Integer, String> pinned, Random rng) {
        List<Candidate> pool = candidates(usable);
        if (pool.isEmpty()) return null;
        int tries = pinned == null || pinned.isEmpty() ? FLOOR_RETRIES : PINNED_FLOOR_RETRIES;
        // Pins refused before any layout (not captured, off the grid, twice) are refused every try: only layout drops count.
        int refused = resolvePinsRefused(pinned, usable);
        PinnedFloor best = null;
        int bestMissed = Integer.MAX_VALUE;
        long started = budgetClock();
        for (int t = 0; t < tries; t++) {
            if (best != null && budgetClock() - started > RETRY_BUDGET_NANOS) {
                LOGGER.info("Sim floor: stopped after {} whole floor(s), {} ms", t,
                        (budgetClock() - started) / 1_000_000);
                break;
            }
            PinnedFloor out = runOnce(pool, usable, minRooms, wantCells, puzzles, roomsToBlood, pinned, rng);
            if (out == null) continue;
            List<String> missed = shortfalls(out.floor(), pool, minRooms, wantCells, puzzles, roomsToBlood,
                    out.honouredPins());
            int dropped = Math.max(0, out.unusedPins().size() - refused);
            if (dropped > 0) {
                missed.add(dropped + " pinned room(s) dropped");
            }
            // A dropped pin outweighs any other requirement.
            int rank = dropped * 100 + missed.size();
            if (rank < bestMissed) {
                bestMissed = rank;
                best = out;
            }
            if (missed.isEmpty()) {
                if (t > 0) {
                    LOGGER.info("Sim floor: exact on whole floor {} of {}", t + 1, tries);
                }
                break;
            }
            LOGGER.info("Sim floor: whole floor {} of {} missed {}; laying out another", t + 1, tries, missed);
        }
        if (best == null) return null;
        List<String> finalMissed = shortfalls(best.floor(), pool, minRooms, wantCells, puzzles, roomsToBlood,
                best.honouredPins());
        if (bestMissed > 0) {
            LOGGER.warn("Sim floor: no whole floor in {} met every requirement; keeping one that misses {}{}",
                    tries, finalMissed,
                    best.unusedPins().size() > refused ? " and drops " + best.unusedPins() : "");
        }
        remember(best.floor());
        return new PinnedFloor(best.floor(), best.honouredPins(), best.unusedPins(), List.copyOf(finalMissed));
    }

    /**
     * What a finished floor misses of what it was asked for, empty when it is exact: the room minimum, the cell
     * target, the puzzle count, a trap, blood, and the Entrance-to-Blood path - exactly {@code roomsToBlood} rooms
     * with the Fairy on it, measured through the doors the build writes ({@link #pathToBlood}). A requirement the
     * room pool itself cannot meet (fewer puzzles captured than asked for, no trap or fairy captured) is not
     * counted, since no retry could meet it.
     */
    private static List<String> shortfalls(Floor floor, List<Candidate> pool, int minRooms, int wantCells, int puzzles,
                                           int roomsToBlood, List<String> pinnedNames) {
        List<String> out = new ArrayList<>();
        int puzzlesInPool = 0;
        boolean trapInPool = false;
        boolean fairyInPool = false;
        for (Candidate c : pool) {
            puzzlesInPool += "PUZZLE".equalsIgnoreCase(c.type()) && c.area(0) == 1 ? 1 : 0;
            trapInPool |= isTrap(c.name(), c.type());
            fairyInPool |= "FAIRY".equalsIgnoreCase(c.type());
        }
        int puzzlesOn = 0;
        int pinnedPuzzles = 0;
        Set<String> pinnedLower = new HashSet<>();
        for (String n : pinnedNames) {
            pinnedLower.add(n.toLowerCase(Locale.ROOT));
        }
        for (Placement p : floor.rooms()) {
            boolean puzzle = "PUZZLE".equalsIgnoreCase(p.type());
            puzzlesOn += puzzle ? 1 : 0;
            pinnedPuzzles += puzzle && pinnedLower.contains(p.name().toLowerCase(Locale.ROOT)) ? 1 : 0;
        }
        if (floor.rooms().size() < minRooms) {
            out.add(floor.rooms().size() + " of " + minRooms + " rooms");
        }
        if (cellsOf(floor) < Math.min(wantCells, gw() * gh())) {
            out.add(cellsOf(floor) + " of " + Math.min(wantCells, gw() * gh()) + " cells");
        }
        // More puzzles pinned than the slider asks for is accepted.
        if (puzzlesOn != Math.max(pinnedPuzzles, Math.min(puzzles, puzzlesInPool))) {
            out.add(puzzlesOn + " of " + puzzles + " puzzles");
        }
        if (trapInPool && !hasTrap(floor)) {
            out.add("no trap");
        }
        int[] path = pathToBlood(floor);
        if (path[0] < 0) {
            out.add("no way to blood");
        } else if (path[0] != roomsToBlood || (fairyInPool && path[1] == 0)) {
            out.add(path[0] + " of " + roomsToBlood + " rooms to blood, fairy " + (path[1] == 1 ? "on" : "off"));
        }
        return out;
    }

    /** How many of his pins {@link #resolvePins} refuses outright, before any layout - the same every try. */
    private static int resolvePinsRefused(Map<Integer, String> pinned, Map<String, RoomLibrary.Room> usable) {
        List<String> refused = new ArrayList<>();
        resolvePins(pinned, usable, refused);
        return refused.size();
    }

    /** One whole floor: the attempt loop, the pins' second pass, and the finishing passes. */
    private static PinnedFloor runOnce(List<Candidate> pool, Map<String, RoomLibrary.Room> usable, int minRooms,
                                       int wantCells, int puzzles, int roomsToBlood, Map<Integer, String> pinned,
                                       Random rng) {
        List<String> rejected = new ArrayList<>();
        List<Pin> pins = resolvePins(pinned, usable, rejected);
        Grown best = attemptLoop(pool, minRooms, wantCells, puzzles, roomsToBlood, pins, rng);
        if (best == null) return null;
        List<String> unused = new ArrayList<>(rejected);
        // A pin no attempt could use is laid out again without it: an unreached pin sat on its cells during growth, so
        // pruning it at the end would leave a hole and a floor short of its target.
        // A pinned FAIRY or BLOOD is the path's goal: when no attempt laid a path to it (the fallback growth lays no
        // spine) keeping it costs the exact "Rooms to blood", so that pin is laid out again without too.
        List<String> goalNames = new ArrayList<>();
        List<String> goalNotes = new ArrayList<>();
        if (best.floor().spine() == null || best.floor().spine().isEmpty()) {
            for (Pin p : pins) {
                String t = p.candidate().type();
                if (("FAIRY".equalsIgnoreCase(t) || "BLOOD".equalsIgnoreCase(t))
                        && !best.unusedNames().contains(p.name())) {
                    goalNames.add(p.name());
                    goalNotes.add(p.name() + " - no path of " + roomsToBlood + " room(s) to blood reaches it at cell "
                            + p.cellX() + "," + p.cellZ());
                }
            }
        }
        if (!best.unusedNames().isEmpty() || !goalNames.isEmpty()) {
            unused.addAll(best.unusedNotes());
            unused.addAll(goalNotes);
            Set<String> hopeless = new HashSet<>();
            for (String n : best.unusedNames()) {
                hopeless.add(n.toLowerCase(Locale.ROOT));
            }
            for (String n : goalNames) {
                hopeless.add(n.toLowerCase(Locale.ROOT));
            }
            List<Pin> keep = new ArrayList<>();
            for (Pin p : pins) {
                if (!hopeless.contains(p.name().toLowerCase(Locale.ROOT))) {
                    keep.add(p);
                }
            }
            Grown second = attemptLoop(pool, minRooms, wantCells, puzzles, roomsToBlood, keep, rng);
            if (second != null) {
                best = second;
                unused.addAll(second.unusedNotes());
            }
        }
        Floor floor = ensureTrap(best.floor(), pool, best.reached(), rng);
        boolean trapInPool = pool.stream().anyMatch(c -> isTrap(c.name(), c.type()));
        if (trapInPool && !hasTrap(floor)) {
            // No swap could take the trap: put it in an empty cell NOW, before the fill takes them all (with only 1x1
            // rooms to draw on the fill covers every cell and nothing is left for the fallback below).
            Filler f = new Filler(floor, pool, 0, best.reached(), rng);
            f.only = c -> isTrap(c.name(), c.type());
            if (f.strictOnce() || f.carveOnce()) {
                LOGGER.info("Sim floor: the trap went into an empty cell before the fill");
                floor = new Floor(f.rooms, f.links, f.open, floor.bloodDepth(), floor.spine());
            }
        }
        floor = fillGaps(floor, pool, wantCells, minRooms, puzzles, best.reached(), rng);
        floor = ensureBlood(floor, pool, best.reached());
        floor = ensurePuzzles(floor, pool, puzzles, best.reached(), rng);
        if (trapInPool && !hasTrap(floor)) {
            // No ordinary 1x1 to swap: use an empty cell, past the cell target if need be.
            Filler f = new Filler(floor, pool, 0, best.reached(), rng);
            f.only = c -> isTrap(c.name(), c.type());
            if (f.strictOnce() || f.carveOnce()) {
                LOGGER.info("Sim floor: the trap went into an empty cell");
                floor = new Floor(f.rooms, f.links, f.open, floor.bloodDepth(), floor.spine());
            } else {
                LOGGER.warn("Sim floor: no trap room could be fitted anywhere on this floor");
            }
        }
        return new PinnedFloor(floor, best.reached(), unused, List.of());
    }

    /**
     * A room Hypixel only ever gives ONE door: a puzzle, a trap, Blood, the Entrance, a champion (miniboss) room or a
     * rare room. The layout only ever joins them at that doorway; the fill pass's carve must never pick one.
     */
    public static boolean isDeadEnd(String name, String type) {
        if (isTrap(name, type)) return true;
        if (type == null) return false;
        return switch (type.toUpperCase(Locale.ROOT)) {
            case "PUZZLE", "BLOOD", "ENTRANCE", "CHAMPION", "RARE" -> true;
            default -> false;
        };
    }

    /** Whether a room is Old or New Trap: the {@code TRAP} type, with the names as fallback before the database loads (not Arrow Trap). */
    static boolean isTrap(String name, String type) {
        if (type != null && type.equalsIgnoreCase("TRAP")) return true;
        return name != null && (name.equalsIgnoreCase("Old Trap") || name.equalsIgnoreCase("New Trap"));
    }

    static boolean hasTrap(Floor floor) {
        for (Placement p : floor.rooms()) {
            if (isTrap(p.name(), p.type())) return true;
        }
        return false;
    }

    /**
     * The last resort for "every floor has a trap": swaps one in for an unpinned ordinary 1x1 room, using a trap
     * rotation whose doorways cover every link that room has. Extra doorways go to {@code openDoors} to be bricked up.
     */
    private static Floor ensureTrap(Floor floor, List<Candidate> pool, List<String> pinnedNames, Random rng) {
        List<Candidate> traps = new ArrayList<>();
        for (Candidate c : pool) {
            if (isTrap(c.name(), c.type()) && c.area(0) == 1) {
                traps.add(c);
            }
        }
        if (traps.isEmpty() || hasTrap(floor)) return floor;
        java.util.Collections.shuffle(traps, rng);
        Set<String> pinnedLower = new HashSet<>();
        for (String n : pinnedNames) {
            pinnedLower.add(n.toLowerCase(Locale.ROOT));
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < floor.rooms().size(); i++) {
            order.add(i);
        }
        java.util.Collections.shuffle(order, rng);
        Set<Long> onPath = spineCells(floor);
        // A room off the path to blood first; else one on it (the path's length is unchanged).
        for (int pass = 0; pass < 2; pass++) {
            for (int i : order) {
                Placement p = floor.rooms().get(i);
                if (p.cellsX() != 1 || p.cellsZ() != 1 || !"NORMAL".equalsIgnoreCase(p.type())
                        || pinnedLower.contains(p.name().toLowerCase(Locale.ROOT))
                        || (pass == 0) == onPath.contains(cellKey(p.originX(), p.originZ()))) {
                    continue;
                }
                Set<Integer> linked = new HashSet<>();
                for (Link l : floor.links()) {
                    if (l.aX() == p.originX() && l.aZ() == p.originZ()) {
                        linked.add(sideTowards(l.bX() - l.aX(), l.bZ() - l.aZ()));
                    } else if (l.bX() == p.originX() && l.bZ() == p.originZ()) {
                        linked.add(sideTowards(l.aX() - l.bX(), l.aZ() - l.bZ()));
                    }
                }
                for (Candidate trap : traps) {
                    for (int r = 0; r < 4; r++) {
                        RoomDoors.Mask m = trap.byRotation()[r];
                        Set<Integer> sides = new HashSet<>();
                        for (int[] door : RoomDoors.doorCells(m, p.originX(), p.originZ())) {
                            sides.add(door[2]);
                        }
                        if (!sides.containsAll(linked)) continue;
                        List<Placement> rooms = new ArrayList<>(floor.rooms());
                        rooms.set(i, new Placement(trap.name(), r * 90, p.originX(), p.originZ(), 1, 1,
                                p.depth(), trap.type()));
                        List<int[]> open = new ArrayList<>();
                        for (int[] o : floor.openDoors()) {
                            if (o[0] != p.originX() || o[1] != p.originZ()) {
                                open.add(o);
                            }
                        }
                        for (int side : sides) {
                            if (!linked.contains(side)) {
                                open.add(new int[]{p.originX(), p.originZ(), side});
                            }
                        }
                        LOGGER.info("Sim floor: no attempt placed a trap, so {} replaces {} at cell {},{}",
                                trap.name(), p.name(), p.originX(), p.originZ());
                        return new Floor(rooms, floor.links(), open, floor.bloodDepth(), floor.spine());
                    }
                }
            }
        }
        LOGGER.info("Sim floor: no ordinary 1x1 room could be swapped for a trap; trying an empty cell later");
        return floor;
    }

    /**
     * The last pass: puts a room into every cell the growth left empty (it is greedy and can strand a cell), until
     * the floor reaches its cell target. Three steps, repeated until nothing changes:
     *
     * <ol>
     *   <li><b>Strict.</b> An unused room (least recent first, ordinary before puzzle, never a given room or a
     *       second trap) at any rotation and position covering the cell, with a doorway meeting an open doorway
     *       of a room already on the floor - the both-sides rule the growth uses.</li>
     *   <li><b>Rewire a neighbor.</b> A 1x1 ordinary neighbor nobody pinned is turned, or swapped for an unused
     *       1x1, so that its doorways still cover every door it already has AND one faces the empty cell - the
     *       same test {@link #ensureTrap} uses - and step 1 then fills the cell. Every door stays a measured
     *       doorway in both rooms.</li>
     *   <li><b>Carve.</b> Only when neither works: a 1x1 whose own doorway faces a neighbor, with the door cut
     *       through the neighbor's wall (the carve lays its own floor). Never into blood; into the green room
     *       only when nothing else borders the cell.</li>
     * </ol>
     *
     * <p>One WARN per floor that needed it, and a second if a cell is somehow still empty.
     */
    private static Floor fillGaps(Floor floor, List<Candidate> pool, int wantCells, int minRooms, int puzzles,
                                  List<String> pinnedNames,
                                  Random rng) {
        int target = Math.min(wantCells, gw() * gh());
        int before = cellsOf(floor);
        if (before >= target && floor.rooms().size() >= minRooms) return floor;
        Filler f = new Filler(floor, pool, puzzles, pinnedNames, rng);
        f.minRooms = minRooms;
        int strict = 0;
        int rewired = 0;
        int carved = 0;
        // Past the cell target too while short of the room count (big rooms can cover the target with fewer rooms).
        int guard = 0;
        while ((f.filled < target || f.rooms.size() < minRooms) && guard++ < 200) {
            if (f.strictOnce()) {
                strict++;
            } else if (f.rewireOnce()) {
                rewired++;
            } else if (f.carveOnce()) {
                carved++;
            } else if (f.rewireOnce(true)) {
                rewired++;
            } else {
                break;
            }
        }
        LOGGER.warn("Sim floor: the growth left {} cell(s) empty and {} room(s) short; the fill pass put {} room(s)"
                        + " in ({} after turning or swapping a neighbor, {} through a carved wall){}",
                Math.max(0, target - before), Math.max(0, minRooms - floor.rooms().size()),
                strict + carved, rewired, carved, carved > 0 ? ": " + String.join(", ", f.carvedNotes) : "");
        if (f.filled < target) {
            LOGGER.warn("Sim floor: {} of the {} cell(s) this floor should cover are still EMPTY after the fill "
                    + "pass - no unused room fits them", target - f.filled, target);
        }
        return new Floor(f.rooms, f.links, f.open, floor.bloodDepth(), floor.spine());
    }

    /** The mutable floor {@link #fillGaps} works on. */
    private static final class Filler {
        final List<Placement> rooms;
        final List<Link> links;
        final List<int[]> open = new ArrayList<>();
        final int[] occupied = new int[GRID * GRID];
        final Set<String> used = new HashSet<>();
        final Set<String> pinned = new HashSet<>();
        final Map<String, Candidate> byName = new HashMap<>();
        final List<Candidate> order = new ArrayList<>();
        final List<String> carvedNotes = new ArrayList<>();
        boolean trapOnFloor;
        /** When set, only rooms it accepts may go in - the last steps for puzzles and the trap, past the target. */
        java.util.function.Predicate<Candidate> only;
        int puzzlesOwed;
        int filled;
        /** The floor's room minimum, for {@link #maxArea}; 0 (no cap) outside {@link #fillGaps}. */
        int minRooms;

        Filler(Floor floor, List<Candidate> pool, int puzzles, List<String> pinnedNames, Random rng) {
            puzzlesOwed = puzzles;
            rooms = new ArrayList<>(floor.rooms());
            links = new ArrayList<>(floor.links());
            for (int[] o : floor.openDoors()) {
                open.add(o.clone());
            }
            java.util.Arrays.fill(occupied, -1);
            for (int i = 0; i < rooms.size(); i++) {
                Placement p = rooms.get(i);
                used.add(p.name());
                mark(p, i);
            }
            for (String n : pinnedNames) {
                pinned.add(n.toLowerCase(Locale.ROOT));
            }
            trapOnFloor = hasTrap(floor);
            for (Placement p : floor.rooms()) {
                puzzlesOwed -= "PUZZLE".equalsIgnoreCase(p.type()) ? 1 : 0;
            }
            filled = cellsOf(floor);
            // Least recent first, ordinary before puzzles and the trap; jitter is drawn once (a comparator must not call the RNG).
            Map<String, Double> key = new HashMap<>();
            for (Candidate c : pool) {
                byName.put(c.name(), c);
                String t = c.type().toUpperCase(Locale.ROOT);
                if (t.equals("BLOOD") || t.equals("ENTRANCE") || t.equals("FAIRY")) continue;
                order.add(c);
                // A puzzle still owed goes first (a leftover hole is usually a dead end); none owed, none used.
                key.put(c.name(), recency(c.name()) + rng.nextDouble() + (t.equals("PUZZLE") ? -100 : 0)
                        + (isTrap(c.name(), c.type()) ? 50 : 0));
            }
            order.sort(Comparator.comparingDouble(c -> key.get(c.name())));
        }

        private void mark(Placement p, int idx) {
            for (int a = 0; a < p.cellsX(); a++) {
                for (int b = 0; b < p.cellsZ(); b++) {
                    occupied[(p.originZ() + b) * GRID + p.originX() + a] = idx;
                }
            }
        }

        private boolean available(Candidate c) {
            return !used.contains(c.name()) && !excluded(c.name(), used)
                    && !(puzzlesOwed <= 0 && "PUZZLE".equalsIgnoreCase(c.type()))
                    && (only == null || only.test(c))
                    && !(trapOnFloor && isTrap(c.name(), c.type()));
        }

        /** The biggest room the fill may put in now: while rooms are owed, one that leaves a free cell for each (see {@link #choose}). */
        private int maxArea() {
            int owed = minRooms - rooms.size();
            if (owed <= 0) return Integer.MAX_VALUE;
            int free = 0;
            for (int cell = 0; cell < occupied.length; cell++) {
                free += occupied[cell] < 0 && insideCell(cell) ? 1 : 0;
            }
            return Math.max(1, free - (owed - 1));
        }

        private Placement at(int x, int z) {
            if (!inside(x, z) || occupied[z * GRID + x] < 0) return null;
            return rooms.get(occupied[z * GRID + x]);
        }

        /** Step 1, for the first empty cell that takes a room. */
        boolean strictOnce() {
            for (int cell = 0; cell < GRID * GRID; cell++) {
                if (occupied[cell] >= 0 || !insideCell(cell)) continue;
                int cx = cell % GRID;
                int cz = cell / GRID;
                for (Candidate c : order) {
                    if (!available(c)) continue;
                    for (int r = 0; r < 4; r++) {
                        RoomDoors.Mask m = c.byRotation()[r];
                        if (c.area(r) > maxArea()) continue;
                        for (int ox = cx - m.tilesX() + 1; ox <= cx; ox++) {
                            for (int oz = cz - m.tilesZ() + 1; oz <= cz; oz++) {
                                if (fits(occupied, ox, oz, m.tilesX(), m.tilesZ())
                                        && meets(m, ox, oz, c.type(), occupied, rooms, open) > 0) {
                                    commitFill(c, r, ox, oz, -1);
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
            return false;
        }

        /** Step 2: give a 1x1 neighbor of an empty cell a doorway facing it, keeping all its doors. */
        boolean rewireOnce() { return rewireOnce(false); }

        /** @param puzzles whether a puzzle neighbor may be swapped out too - the last step, after the carve */
        boolean rewireOnce(boolean puzzles) {
            for (int cell = 0; cell < GRID * GRID; cell++) {
                if (occupied[cell] >= 0 || !insideCell(cell)) continue;
                int cx = cell % GRID;
                int cz = cell / GRID;
                for (int side = 0; side < 4; side++) {
                    int nx = cx + RoomDoors.DX[side];
                    int nz = cz + RoomDoors.DZ[side];
                    Placement nb = at(nx, nz);
                    // A puzzle neighbor cannot take a second door (isOneDoor): it is swapped for an ordinary room and owed again.
                    boolean puzzleNb = puzzles && nb != null && isOneDoor(nb.type());
                    if (nb == null || nb.cellsX() != 1 || nb.cellsZ() != 1
                            || !("NORMAL".equalsIgnoreCase(nb.type()) || puzzleNb)
                            || pinned.contains(nb.name().toLowerCase(Locale.ROOT))) {
                        continue;
                    }
                    int idx = occupied[nz * GRID + nx];
                    Set<Integer> linked = new HashSet<>();
                    for (Link l : links) {
                        if (l.aX() == nx && l.aZ() == nz) {
                            linked.add(sideTowards(l.bX() - l.aX(), l.bZ() - l.aZ()));
                        } else if (l.bX() == nx && l.bZ() == nz) {
                            linked.add(sideTowards(l.aX() - l.bX(), l.aZ() - l.bZ()));
                        }
                    }
                    Set<Integer> need = new HashSet<>(linked);
                    need.add((side + 2) % 4);
                    // Its own room at another turn first, then any unused 1x1 ordinary room.
                    List<Candidate> tries = new ArrayList<>();
                    Candidate self = byName.get(nb.name());
                    if (self != null && !puzzleNb) {
                        tries.add(self);
                    }
                    for (Candidate c : order) {
                        if (c.area(0) == 1 && "NORMAL".equalsIgnoreCase(c.type()) && available(c)) {
                            tries.add(c);
                        }
                    }
                    for (Candidate c : tries) {
                        for (int r = 0; r < 4; r++) {
                            Set<Integer> sides = new HashSet<>();
                            for (int[] door : RoomDoors.doorCells(c.byRotation()[r], nx, nz)) {
                                sides.add(door[2]);
                            }
                            if (!sides.containsAll(need)) continue;
                            open.removeIf(o -> o[0] == nx && o[1] == nz);
                            for (int s : sides) {
                                if (!linked.contains(s)) {
                                    open.add(new int[]{nx, nz, s});
                                }
                            }
                            used.remove(nb.name());
                            used.add(c.name());
                            rooms.set(idx, new Placement(c.name(), r * 90, nx, nz, 1, 1, nb.depth(), c.type()));
                            if (puzzleNb) {
                                puzzlesOwed++;
                            }
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /**
         * Step 3: a 1x1 whose own doorway faces a neighbor, the door carved through that neighbor's wall - only
         * where the cut lands on walkable floor (RoomDoors.carvable), and of those the wall with the least wall behind
         * its plane ({@link RoomDoors#carveCost}): a thick cut is a tunnel through a decorated wall. Never into a room
         * {@link #isDeadEnd} (it would be its second door). A floor that needed a blind carve is laid out again
         * (FLOOR_RETRIES), else kept a room short.
         */
        boolean carveOnce() {
            int bestCost = Integer.MAX_VALUE;
            int bestCell = -1;
            int bestTry = -1;
            Candidate bestRoom = null;
            int bestRotation = -1;
            for (int cell = 0; cell < GRID * GRID; cell++) {
                if (occupied[cell] >= 0 || !insideCell(cell)) continue;
                int cx = cell % GRID;
                int cz = cell / GRID;
                for (int tryNo = 0; tryNo < 4; tryNo++) {
                    int side = tryNo;
                    Placement nb = at(cx + RoomDoors.DX[side], cz + RoomDoors.DZ[side]);
                    if (nb == null || isDeadEnd(nb.name(), nb.type())) {
                        continue;
                    }
                    int cost = carveCostFrom(nb, cx, cz, side);
                    if (cost < 0) {
                        continue;   // would open onto a wall, a platform or a drop
                    }
                    if (cost >= bestCost) continue;
                    for (Candidate c : order) {
                        if (c.area(0) != 1 || !available(c) || forbiddenPair(c.type(), nb.type())) continue;
                        int found = -1;
                        for (int r = 0; r < 4 && found < 0; r++) {
                            if (c.byRotation()[r].edges().contains(RoomDoors.edge(side, 0))) {
                                found = r;
                            }
                        }
                        if (found >= 0) {
                            bestCost = cost;
                            bestCell = cell;
                            bestTry = tryNo;
                            bestRoom = c;
                            bestRotation = found;
                            break;
                        }
                    }
                }
                if (bestCost == 0 && bestRoom != null) {
                    break;   // nothing beats a wall the cut comes straight through
                }
            }
            if (bestRoom == null) return false;
            int cx = bestCell % GRID;
            int cz = bestCell / GRID;
            int side = bestTry % 4;
            Placement nb = at(cx + RoomDoors.DX[side], cz + RoomDoors.DZ[side]);
            commitFill(bestRoom, bestRotation, cx, cz, side);
            carvedNotes.add(bestRoom.name() + " at " + cx + "," + cz + " through " + nb.name()
                    + (bestCost == 0 ? "" : " (" + bestCost + " blocks behind its wall)"));
            return true;
        }

        /**
         * {@link RoomDoors#carveCost} of the cut from the empty cell {@code (cx, cz)} into its neighbor {@code nb} on
         * {@code side}, at nb's placed rotation, on the wall facing the empty cell; -1 when it does not land somewhere
         * he can walk in and back out of, or nb cannot be measured.
         */
        private int carveCostFrom(Placement nb, int cx, int cz, int side) {
            int wall = (side + 2) % 4;
            int nx = cx + RoomDoors.DX[side];
            int nz = cz + RoomDoors.DZ[side];
            int index = wall == RoomDoors.NORTH || wall == RoomDoors.SOUTH ? nx - nb.originX() : nz - nb.originZ();
            return RoomDoors.carveCost(nb.name(), nb.rotation(), nb.cellsX(), nb.cellsZ(), wall, index);
        }

        private void commitFill(Candidate c, int r, int ox, int oz, int forcedSide) {
            place(c, r, ox, oz, occupied, rooms, links, open, forcedSide);
            used.add(c.name());
            trapOnFloor |= isTrap(c.name(), c.type());
            puzzlesOwed -= "PUZZLE".equalsIgnoreCase(c.type()) ? 1 : 0;
            filled += c.area(r);
        }
    }

    /**
     * The last resort for "every floor has a blood room": the deepest ordinary 1x1 dead end (exactly one door) becomes
     * blood at the rotation facing that door, its other doorways bricked up. Not next to the fairy, never a pinned room.
     */
    private static Floor ensureBlood(Floor floor, List<Candidate> pool, List<String> pinnedNames) {
        if (floor.bloodDepth() >= 0) return floor;
        Candidate blood = null;
        for (Candidate c : pool) {
            if ("BLOOD".equalsIgnoreCase(c.type())) {
                blood = c;
            }
        }
        if (blood == null) return floor;
        Set<String> pinnedLower = new HashSet<>();
        for (String n : pinnedNames) {
            pinnedLower.add(n.toLowerCase(Locale.ROOT));
        }
        Set<Long> fairyCells = new HashSet<>();
        for (Placement p : floor.rooms()) {
            if ("FAIRY".equalsIgnoreCase(p.type())) {
                for (int a = 0; a < p.cellsX(); a++) {
                    for (int b = 0; b < p.cellsZ(); b++) {
                        fairyCells.add(cellKey(p.originX() + a, p.originZ() + b));
                    }
                }
            }
        }
        int pick = -1;
        int pickSide = -1;
        for (int i = 0; i < floor.rooms().size(); i++) {
            Placement p = floor.rooms().get(i);
            if (p.cellsX() != 1 || p.cellsZ() != 1 || !"NORMAL".equalsIgnoreCase(p.type()) || p.depth() < 2
                    || pinnedLower.contains(p.name().toLowerCase(Locale.ROOT))
                    || touchesFairy(p.originX(), p.originZ(), fairyCells)
                    || (pick >= 0 && p.depth() <= floor.rooms().get(pick).depth())) {
                continue;
            }
            int[] sc = linkSideCount(floor, p);
            int linkSide = sc[0];
            int count = sc[1];
            if (count == 1) {
                pick = i;
                pickSide = linkSide;
            }
        }
        if (pick < 0) {
            LOGGER.warn("Sim floor: no attempt placed the blood room and no dead end could take it");
            return floor;
        }
        Placement p = floor.rooms().get(pick);
        for (int r = 0; r < 4; r++) {
            if (!blood.byRotation()[r].edges().contains(RoomDoors.edge(pickSide, 0))) continue;
            List<Placement> rooms = new ArrayList<>(floor.rooms());
            rooms.set(pick, new Placement(blood.name(), r * 90, p.originX(), p.originZ(), 1, 1, p.depth(),
                    blood.type()));
            List<int[]> open = new ArrayList<>();
            for (int[] o : floor.openDoors()) {
                if (o[0] != p.originX() || o[1] != p.originZ()) {
                    open.add(o);
                }
            }
            LOGGER.info("Sim floor: no attempt placed the blood room, so it replaces {} at cell {},{} (depth {})",
                    p.name(), p.originX(), p.originZ(), p.depth());
            return new Floor(rooms, floor.links(), open, p.depth(), floor.spine());
        }
        return floor;
    }

    /**
     * Makes the puzzle count what the "Puzzles" slider asked for: each puzzle still owed replaces an ordinary 1x1
     * dead end (one link, not on the path to blood, not pinned) at a rotation whose doorways cover that link;
     * any extra doorway is bricked up. Never adds more than were asked for; logs when it cannot reach it.
     */
    private static Floor ensurePuzzles(Floor floor, List<Candidate> pool, int wanted, List<String> pinnedNames,
                                       Random rng) {
        int have = 0;
        Set<String> onFloor = new HashSet<>();
        for (Placement p : floor.rooms()) {
            have += "PUZZLE".equalsIgnoreCase(p.type()) ? 1 : 0;
            onFloor.add(p.name());
        }
        if (have >= wanted) return floor;
        List<Candidate> puzzles = new ArrayList<>();
        Map<String, Double> key = new HashMap<>();
        for (Candidate c : pool) {
            if ("PUZZLE".equalsIgnoreCase(c.type()) && c.area(0) == 1 && !onFloor.contains(c.name())) {
                puzzles.add(c);
                key.put(c.name(), recency(c.name()) * RECENCY_ORDER_WEIGHT + rng.nextDouble() * 2.0);
            }
        }
        puzzles.sort(Comparator.comparingDouble(c -> key.get(c.name())));
        Set<String> pinnedLower = new HashSet<>();
        for (String n : pinnedNames) {
            pinnedLower.add(n.toLowerCase(Locale.ROOT));
        }
        Set<Long> onPath = spineCells(floor);
        List<Placement> rooms = new ArrayList<>(floor.rooms());
        List<int[]> open = new ArrayList<>(floor.openDoors());
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < rooms.size(); i++) {
            order.add(i);
        }
        java.util.Collections.shuffle(order, rng);
        int swapped = 0;
        for (int i : order) {
            if (have >= wanted) break;
            Placement p = rooms.get(i);
            if (p.cellsX() != 1 || p.cellsZ() != 1 || !"NORMAL".equalsIgnoreCase(p.type())
                    || pinnedLower.contains(p.name().toLowerCase(Locale.ROOT))
                    || onPath.contains(cellKey(p.originX(), p.originZ()))) {
                continue;
            }
            int[] sc = linkSideCount(floor, p);
            int linkSide = sc[0];
            int count = sc[1];
            if (count != 1) continue;
            Set<String> used = new HashSet<>();
            for (Placement q : rooms) {
                used.add(q.name());
            }
            boolean done = false;
            for (Candidate puzzle : puzzles) {
                if (used.contains(puzzle.name()) || excluded(puzzle.name(), used)) continue;
                for (int r = 0; r < 4 && !done; r++) {
                    Set<Integer> sides = new HashSet<>();
                    for (int[] door : RoomDoors.doorCells(puzzle.byRotation()[r], p.originX(), p.originZ())) {
                        sides.add(door[2]);
                    }
                    if (!sides.contains(linkSide)) continue;
                    rooms.set(i, new Placement(puzzle.name(), r * 90, p.originX(), p.originZ(), 1, 1, p.depth(),
                            puzzle.type()));
                    open.removeIf(o -> o[0] == p.originX() && o[1] == p.originZ());
                    for (int side : sides) {
                        if (side != linkSide) {
                            open.add(new int[]{p.originX(), p.originZ(), side});
                        }
                    }
                    done = true;
                }
                if (done) break;
            }
            if (done) {
                have++;
                swapped++;
            }
        }
        if (swapped > 0) {
            LOGGER.info("Sim floor: {} puzzle(s) swapped in for ordinary dead ends to reach the {} asked for",
                    swapped, wanted);
        }
        Floor out = new Floor(rooms, floor.links(), open, floor.bloodDepth(), floor.spine());
        if (have < wanted) {
            // Last: a puzzle in an empty cell, past the cell target if need be; through a meeting doorway first, else carved.
            Filler f = new Filler(out, pool, wanted, pinnedNames, rng);
            f.only = c -> "PUZZLE".equalsIgnoreCase(c.type());
            int added = 0;
            while (f.puzzlesOwed > 0 && (f.strictOnce() || f.carveOnce())) {
                added++;
            }
            have += added;
            out = new Floor(f.rooms, f.links, f.open, floor.bloodDepth(), floor.spine());
            if (added > 0) {
                LOGGER.info("Sim floor: {} puzzle(s) added in empty cells to reach the {} asked for", added, wanted);
            }
        }
        if (have < wanted) {
            LOGGER.warn("Sim floor: {} puzzle(s) of the {} asked for - no dead end or empty cell could take more",
                    have, wanted);
        }
        return out;
    }

    /** How many of this placement's doorways meet an open doorway facing back from a room on the floor. */
    private static int meets(RoomDoors.Mask m, int ox, int oz, String type, int[] occupied,
                             List<Placement> rooms, List<int[]> open) {
        int n = 0;
        for (int[] door : RoomDoors.doorCells(m, ox, oz)) {
            int nx = door[0] + RoomDoors.DX[door[2]];
            int nz = door[1] + RoomDoors.DZ[door[2]];
            if (!inside(nx, nz) || occupied[nz * GRID + nx] < 0) continue;
            Placement nb = rooms.get(occupied[nz * GRID + nx]);
            if ("BLOOD".equalsIgnoreCase(nb.type()) || forbiddenPair(type, nb.type()) || isOneDoor(nb.type())) continue;
            if (openIndex(open, nx, nz, (door[2] + 2) % 4) >= 0) {
                n++;
            }
        }
        return n;
    }

    private static int openIndex(List<int[]> open, int x, int z, int side) {
        for (int i = 0; i < open.size(); i++) {
            int[] o = open.get(i);
            if (o[0] == x && o[1] == z && o[2] == side) return i;
        }
        return -1;
    }

    /**
     * Commits one fill-pass room: every doorway that meets an open doorway facing back becomes a link (and both
     * stop being open), the rest join the open list to be bricked up or met later. {@code forcedSide} >= 0 also
     * links that side of a 1x1 to its neighbor though the neighbor has no doorway there.
     */
    private static void place(Candidate c, int r, int ox, int oz, int[] occupied, List<Placement> rooms,
                              List<Link> links, List<int[]> open, int forcedSide) {
        RoomDoors.Mask m = c.byRotation()[r];
        int idx = rooms.size();
        int depth = Integer.MAX_VALUE;
        List<int[]> mine = new ArrayList<>();
        for (int[] door : RoomDoors.doorCells(m, ox, oz)) {
            int nx = door[0] + RoomDoors.DX[door[2]];
            int nz = door[1] + RoomDoors.DZ[door[2]];
            boolean inGrid = inside(nx, nz);
            Placement nb = inGrid && occupied[nz * GRID + nx] >= 0 ? rooms.get(occupied[nz * GRID + nx]) : null;
            // A puzzle being placed takes the first door it meets and no other; nothing links into a puzzle.
            boolean puzzleHasDoor = isOneDoor(c.type()) && depth != Integer.MAX_VALUE;
            int back = nb == null || "BLOOD".equalsIgnoreCase(nb.type()) || forbiddenPair(c.type(), nb.type())
                    || isOneDoor(nb.type()) || puzzleHasDoor
                    ? -1 : openIndex(open, nx, nz, (door[2] + 2) % 4);
            if (back >= 0 || (door[2] == forcedSide && nb != null && !isOneDoor(nb.type()) && !puzzleHasDoor)) {
                if (back >= 0) {
                    open.remove(back);
                }
                links.add(new Link(nx, nz, door[0], door[1]));
                depth = Math.min(depth, nb.depth() + 1);
            } else {
                mine.add(new int[]{door[0], door[1], door[2]});
            }
        }
        open.addAll(mine);
        for (int a = 0; a < m.tilesX(); a++) {
            for (int b = 0; b < m.tilesZ(); b++) {
                occupied[(oz + b) * GRID + ox + a] = idx;
            }
        }
        rooms.add(new Placement(c.name(), r * 90, ox, oz, m.tilesX(), m.tilesZ(),
                depth == Integer.MAX_VALUE ? 1 : depth, c.type()));
    }

    /** The side of {@code p}'s cell its link leaves by (last one seen) and how many links touch it: {side, count}. */
    private static int[] linkSideCount(Floor floor, Placement p) {
        int linkSide = -1;
        int count = 0;
        for (Link l : floor.links()) {
            if (l.aX() == p.originX() && l.aZ() == p.originZ()) {
                linkSide = sideTowards(l.bX() - l.aX(), l.bZ() - l.aZ());
                count++;
            } else if (l.bX() == p.originX() && l.bZ() == p.originZ()) {
                linkSide = sideTowards(l.aX() - l.bX(), l.aZ() - l.bZ());
                count++;
            }
        }
        return new int[]{linkSide, count};
    }

    /** Room index owning each grid cell (-1 none); {@code eb} receives the first ENTRANCE and BLOOD room index (-1 none). */
    private static int[] cellOwners(Floor floor, int[] eb) {
        int[] owner = new int[GRID * GRID];
        java.util.Arrays.fill(owner, -1);
        eb[0] = -1;
        eb[1] = -1;
        for (int i = 0; i < floor.rooms().size(); i++) {
            Placement p = floor.rooms().get(i);
            if (eb[0] < 0 && "ENTRANCE".equalsIgnoreCase(p.type())) {
                eb[0] = i;
            }
            if (eb[1] < 0 && "BLOOD".equalsIgnoreCase(p.type())) {
                eb[1] = i;
            }
            for (int a = 0; a < p.cellsX(); a++) {
                for (int b = 0; b < p.cellsZ(); b++) {
                    if (p.covers(a, b)) {
                        owner[(p.originZ() + b) * GRID + p.originX() + a] = i;
                    }
                }
            }
        }
        return owner;
    }

    /** The {@link RoomDoors} side index pointing one cell along (dx, dz). */
    private static int sideTowards(int dx, int dz) {
        for (int s = 0; s < 4; s++) {
            if (RoomDoors.DX[s] == Integer.signum(dx) && RoomDoors.DZ[s] == Integer.signum(dz)) return s;
        }
        return -1;
    }

    /**
     * How recently each room has been on a generated floor: +1 for every floor it was on, decayed each floor, so
     * the same big many-doored rooms do not lead {@link #choose}'s list every time.
     */
    private static final Map<String, Double> RECENT = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * How much of a room's recency survives each new floor. {@link #RECENT} is persisted by {@code SimRecencyStore}
     * (an in-memory one made every session's first floors use the same favorites); a room on every floor settles at 2.5.
     */
    private static final double RECENCY_DECAY = 0.6;

    /**
     * How much a room's recency pushes it down {@link #choose}'s shortlist. ORDER ONLY, never in the placement score
     * (a score penalty let a fresh room that walled a cell in beat a recent one that fitted). Trades holes
     * {@link #fillGaps} must fill against variety (tools/layoutsim: 3.0 -> 42% holes, 1.5 -> 29%, none -> 19%).
     */
    private static final double RECENCY_ORDER_WEIGHT = 1.5;

    /** The recency map, for saving across restarts. A copy. */
    public static Map<String, Double> recencySnapshot() { return new HashMap<>(RECENT); }

    /** Puts back a saved recency map. Called once, before the first floor of a session. */
    public static void restoreRecency(Map<String, Double> saved) {
        if (saved == null) return;
        for (Map.Entry<String, Double> e : saved.entrySet()) {
            if (e.getKey() != null && e.getValue() != null && e.getValue() > 0 && e.getValue() < 100) {
                RECENT.put(e.getKey(), e.getValue());
            }
        }
    }

    static void remember(Floor floor) {
        RECENT.replaceAll((k, v) -> v * RECENCY_DECAY);
        RECENT.values().removeIf(v -> v < 0.05);
        for (Placement p : floor.rooms()) {
            RECENT.merge(p.name(), 1.0, Double::sum);
        }
    }

    static double recency(String name) { return RECENT.getOrDefault(name, 0.0); }

    /** The best of {@link #ATTEMPTS} (or {@link #PINNED_ATTEMPTS}) layouts. */
    private static Grown attemptLoop(List<Candidate> pool, int minRooms, int wantCells, int puzzles,
                                     int roomsToBlood, List<Pin> pins, Random rng) {
        Grown best = null;
        int bestScore = Integer.MIN_VALUE;
        int attempts = pins.isEmpty() ? ATTEMPTS : PINNED_ATTEMPTS;
        boolean trapAvailable = false;
        for (Candidate c : pool) {
            trapAvailable |= isTrap(c.name(), c.type());
        }
        for (int attempt = 0; attempt < attempts * 2; attempt++) {
            // Every attempt lays the Entrance-to-Blood path first; only if none could does it fall back to growing and
            // putting blood at the first deep enough stub (approximate length, may miss the fairy).
            boolean spine = attempt < attempts;
            if (!spine && best != null) break;
            if (attempt == attempts) {
                LOGGER.warn("Sim floor: no attempt could lay a path of {} room(s) to blood with the fairy on it;"
                        + " falling back to an approximate one", roomsToBlood);
            }
            Grown grown = growOnce(pool, minRooms, wantCells, puzzles, roomsToBlood, spine, pins, rng);
            if (grown == null) continue;
            Floor floor = grown.floor();
            // Ranking: a blood room, then a trap (else ensureTrap swaps one in later), then the room minimum, then
            // cells filled, rooms, and fewest doorways to brick up. A dropped pin ranks under the room minimum and
            // ABOVE the cell count: lower, a full floor without his room beat one that kept it and run() laid the
            // floor out again without the pin; the cells an attempt is short are the fill pass's job.
            boolean trapOk = !trapAvailable || hasTrap(floor);
            int score = (floor.bloodDepth() >= 0 ? 4_000_000 : 0)
                    + (trapOk ? 2_000_000 : 0)
                    + (floor.rooms().size() >= minRooms ? 500_000 : 0)
                    + cellsOf(floor) * 1000
                    - grown.unusedNames().size() * 100_000
                    + floor.rooms().size() * 5
                    - floor.openDoors().size();
            if (score > bestScore) {
                bestScore = score;
                best = grown;
            }
            if (floor.bloodDepth() >= 0 && grown.unusedNames().isEmpty() && trapOk
                    && floor.rooms().size() >= minRooms && cellsOf(floor) >= wantCells) {
                break;   // finished - nothing another attempt could improve
            }
        }
        return best;
    }

    /**
     * Turns his cell-to-name map into pins, dropping user errors: a room not captured, a cell off the grid, a
     * footprint that fits at no rotation, the same room twice. Overlap is decided per attempt, since the covered
     * cells depend on the rotation ({@link #assignPinRotations}).
     */
    private static List<Pin> resolvePins(Map<Integer, String> pinned, Map<String, RoomLibrary.Room> usable,
                                         List<String> rejected) {
        if (pinned == null || pinned.isEmpty()) return NO_PINS;
        List<Pin> pins = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<Integer> slots = new ArrayList<>(pinned.keySet());
        java.util.Collections.sort(slots);   // the same drawing must give the same floor
        for (int slot : slots) {
            String name = pinned.get(slot);
            if (name == null) continue;
            int cellX = slot % GRID;
            int cellZ = slot / GRID;
            if (slot < 0 || !inside(cellX, cellZ)) {
                rejected.add(name + " - cell " + slot + " is not on the " + gw() + "x" + gh() + " grid");
                continue;
            }
            if (!seen.add(name.toLowerCase(Locale.ROOT))) {
                rejected.add(name + " - pinned more than once");
                continue;
            }
            // Not filtered for L shape: this layout adds none itself, but he placed this one.
            Candidate c = candidateOf(name, usable.get(name));
            if (c == null) {
                rejected.add(name + " - not captured, or not at the current capture format");
                continue;
            }
            boolean fitsSomewhere = false;
            for (int r = 0; r < 4 && !fitsSomewhere; r++) {
                RoomDoors.Mask m = c.byRotation()[r];
                fitsSomewhere = cellX + m.tilesX() <= gw() && cellZ + m.tilesZ() <= gh();
            }
            if (!fitsSomewhere) {
                rejected.add(name + " - its " + c.byRotation()[0].tilesX() + "x" + c.byRotation()[0].tilesZ()
                        + " footprint runs off the grid at cell " + cellX + "," + cellZ);
                continue;
            }
            pins.add(new Pin(name, cellX, cellZ, c));
        }
        // Biggest first, so the greedy rotation choice below settles the hard ones before the 1x1s.
        pins.sort(Comparator.comparingInt((Pin p) -> -p.candidate().area(0)));
        return pins;
    }

    /**
     * A rotation per pin, or -1 for a pin that cannot go there without covering another one. Greedy and re-rolled
     * every attempt: of the rotations that fit and do not overlap, the one with the most doorways onto growable cells
     * (a pin facing the grid edge is unreachable). Jitter is drawn once per rotation, as a rolling comparator breaks TimSort.
     */
    private static int[] assignPinRotations(List<Pin> pins, Random rng) {
        int[] rot = new int[pins.size()];
        boolean[] taken = new boolean[GRID * GRID];
        for (int i = 0; i < pins.size(); i++) {
            Pin p = pins.get(i);
            Integer[] order = {0, 1, 2, 3};
            double[] key = new double[4];
            for (int r = 0; r < 4; r++) {
                key[r] = -(openness(p, r) + rng.nextDouble() * 1.5);
            }
            java.util.Arrays.sort(order, Comparator.comparingDouble(r -> key[r]));
            rot[i] = -1;
            for (int r : order) {
                RoomDoors.Mask m = p.candidate().byRotation()[r];
                if (p.cellX() + m.tilesX() > gw() || p.cellZ() + m.tilesZ() > gh()
                        || !free(taken, p.cellX(), p.cellZ(), m.tilesX(), m.tilesZ())) {
                    continue;
                }
                rot[i] = r;
                for (int a = 0; a < m.tilesX(); a++) {
                    for (int b = 0; b < m.tilesZ(); b++) {
                        taken[(p.cellZ() + b) * GRID + p.cellX() + a] = true;
                    }
                }
                break;
            }
        }
        return rot;
    }

    /** How many of a pin's doorways point at a cell on the grid that is not part of the pin itself. */
    private static int openness(Pin p, int rotationIndex) {
        RoomDoors.Mask m = p.candidate().byRotation()[rotationIndex];
        int open = 0;
        for (int[] door : RoomDoors.doorCells(m, p.cellX(), p.cellZ())) {
            int nx = door[0] + RoomDoors.DX[door[2]];
            int nz = door[1] + RoomDoors.DZ[door[2]];
            if (!inside(nx, nz)) continue;
            if (nx >= p.cellX() && nx < p.cellX() + m.tilesX()
                    && nz >= p.cellZ() && nz < p.cellZ() + m.tilesZ()) {
                continue;   // its own other half
            }
            open++;
        }
        return open;
    }

    private static boolean free(boolean[] taken, int originX, int originZ, int w, int h) {
        for (int a = 0; a < w; a++) {
            for (int b = 0; b < h; b++) {
                if (taken[(originZ + b) * GRID + originX + a]) return false;
            }
        }
        return true;
    }

    /** Room slots the floor actually occupies - the number {@link #generate} is aiming at. */
    public static int cellsOf(Floor floor) {
        int cells = 0;
        for (Placement p : floor.rooms()) {
            cells += p.cellsX() * p.cellsZ() - (p.hole() < 0 ? 0 : 1);
        }
        return cells;
    }

    /**
     * The links that become DOORS, in the order they are decided: a spanning tree of the rooms, so the floor has
     * no loops and the Entrance-to-Blood path through its doors is unique. A link joining two already joined rooms is
     * refused (both doorways stay walled), so which links survive depends on the order offered. Passes:
     * <ol>
     *   <li>the {@link Floor#spine}, the planned Entrance-to-Blood path; going first makes it THE path;</li>
     *   <li>links touching the blood room or the entrance, so neither end of the run moves;</li>
     *   <li>everything else, in layout order.</li>
     * </ol>
     * A link between two cells of one multi-tile room is not an edge between rooms; it is kept and never counts
     * against the tree. SimFloorGen writes a door for each link returned here and nothing else, and
     * {@link SimWitherDoors} walks those doors - so this is the door graph the build uses.
     */
    public static List<Link> doorLinks(Floor floor) {
        int[] eb = new int[2];
        int[] owner = cellOwners(floor, eb);
        int entrance = eb[0];
        int blood = eb[1];
        int[] parent = new int[floor.rooms().size()];
        for (int i = 0; i < parent.length; i++) {
            parent[i] = i;
        }
        Set<Long> doorAt = new HashSet<>();
        List<Link> out = new ArrayList<>();
        List<Link> spine = floor.spine() == null ? List.of() : floor.spine();
        // A puzzle has one door (isOneDoor): its links go in a last pass and the first that reaches the tree is its
        // door, so a puzzle is always a leaf and never the only way to anything.
        boolean[] oneDoor = new boolean[floor.rooms().size()];
        for (int i = 0; i < oneDoor.length; i++) {
            oneDoor[i] = isOneDoor(floor.rooms().get(i).type());
        }
        boolean[] hasDoor = new boolean[floor.rooms().size()];
        for (int pass = 0; pass < 4; pass++) {
            for (Link link : pass == 0 ? spine : floor.links()) {
                int a = owner[link.aZ() * GRID + link.aX()];
                int b = owner[link.bZ() * GRID + link.bX()];
                boolean puzzleLink = (a >= 0 && oneDoor[a]) || (b >= 0 && oneDoor[b]);
                if (pass > 0 && puzzleLink != (pass == 3)) continue;
                if (pass == 3 && ((a >= 0 && oneDoor[a] && (hasDoor[a] || (b >= 0 && oneDoor[b])))
                        || (b >= 0 && oneDoor[b] && hasDoor[b]) || a == blood || b == blood)) {
                    continue;   // this puzzle has its door, the link is puzzle to puzzle, or it is into blood
                }
                if (pass == 1 || pass == 2) {
                    boolean special = a == blood || b == blood || a == entrance || b == entrance;
                    if (special != (pass == 1)) continue;
                    if (!spine.isEmpty() && (a == blood || b == blood)) {
                        continue;   // blood has one way in, and the path already has it
                    }
                }
                int ca = link.aZ() * GRID + link.aX();
                int cb = link.bZ() * GRID + link.bX();
                if (!doorAt.add((long) Math.min(ca, cb) * 1000 + Math.max(ca, cb))) {
                    continue;   // this doorway pair already has its door
                }
                if (a < 0 || b < 0 || a != b) {
                    int ra = a < 0 ? -1 : root(parent, a);
                    int rb = b < 0 ? -1 : root(parent, b);
                    if (ra >= 0 && ra == rb) {
                        doorAt.remove((long) Math.min(ca, cb) * 1000 + Math.max(ca, cb));
                        continue;   // already reachable: a door here would be a second way in
                    }
                    if (ra >= 0 && rb >= 0) {
                        parent[ra] = rb;
                    }
                }
                out.add(link);
                if (a >= 0) {
                    hasDoor[a] = true;
                }
                if (b >= 0) {
                    hasDoor[b] = true;
                }
            }
        }
        return out;
    }

    /**
     * The Entrance-to-Blood path through the doors {@link #doorLinks} keeps: {@code {rooms, fairy}} where rooms is
     * how many rooms are on it NOT counting the Entrance, the Fairy or Blood (the "Rooms to blood" slider's
     * count) and fairy is 1 when the Fairy is on it. {@code {-1, 0}} when there is no blood or no way to it.
     */
    public static int[] pathToBlood(Floor floor) {
        int[] eb = new int[2];
        int[] owner = cellOwners(floor, eb);
        int entrance = eb[0];
        int blood = eb[1];
        int n = floor.rooms().size();
        if (entrance < 0 || blood < 0) return new int[]{-1, 0};
        List<List<Integer>> adj = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            adj.add(new ArrayList<>());
        }
        for (Link l : doorLinks(floor)) {
            int a = owner[l.aZ() * GRID + l.aX()];
            int b = owner[l.bZ() * GRID + l.bX()];
            if (a >= 0 && b >= 0 && a != b) {
                adj.get(a).add(b);
                adj.get(b).add(a);
            }
        }
        int[] from = new int[n];
        java.util.Arrays.fill(from, -2);
        from[entrance] = -1;
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        queue.add(entrance);
        while (!queue.isEmpty()) {
            int r = queue.poll();
            for (int next : adj.get(r)) {
                if (from[next] == -2) {
                    from[next] = r;
                    queue.add(next);
                }
            }
        }
        if (from[blood] == -2) return new int[]{-1, 0};
        int rooms = 0;
        int fairy = 0;
        for (int r = from[blood]; r >= 0 && r != entrance; r = from[r]) {
            if ("FAIRY".equalsIgnoreCase(floor.rooms().get(r).type())) {
                fairy = 1;
            } else {
                rooms++;
            }
        }
        return new int[]{rooms, fairy};
    }

    /** Every cell at either end of a link of the planned path. */
    private static Set<Long> spineCells(Floor floor) {
        Set<Long> out = new HashSet<>();
        if (floor.spine() != null) {
            for (Link l : floor.spine()) {
                out.add(cellKey(l.aX(), l.aZ()));
                out.add(cellKey(l.bX(), l.bZ()));
            }
        }
        return out;
    }

    private static int root(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    /** Every usable room, with its doorways pre-rotated so the inner loop never measures anything. */
    private static List<Candidate> candidates(Map<String, RoomLibrary.Room> usable) {
        List<Candidate> out = new ArrayList<>();
        for (Map.Entry<String, RoomLibrary.Room> e : usable.entrySet()) {
            // This layout reserves whole boxes, so an L would leave its empty quarter a hole: SimRealFloor lays those.
            if ("L".equalsIgnoreCase(SimFloorGen.shapeOf(e.getKey()))) continue;
            Candidate c = candidateOf(e.getKey(), e.getValue());
            if (c != null) {
                out.add(c);
            }
        }
        return out;
    }

    /**
     * One room as the layout sees it, or null when its doorways cannot be measured. Shared by {@link #candidates} and
     * {@link #resolvePins}; the L-shape filter is the caller's.
     */
    private static Candidate candidateOf(String name, RoomLibrary.Room room) {
        if (name == null || room == null) return null;
        RoomDoors.Mask mask = RoomDoors.of(name);
        if (mask == null) return null;
        if (mask.edges().stream().anyMatch(e -> RoomDoors.indexOf(e) >= RoomDoors.INNER)) {
            // A pinned L's whole box is reserved, so nothing can stand behind the walls round its empty quarter.
            Set<Integer> outer = new java.util.LinkedHashSet<>(mask.edges());
            outer.removeIf(e -> RoomDoors.indexOf(e) >= RoomDoors.INNER);
            mask = new RoomDoors.Mask(mask.tilesX(), mask.tilesZ(), outer);
        }
        RoomDoors.Mask[] byRotation = new RoomDoors.Mask[4];
        for (int r = 0; r < 4; r++) {
            byRotation[r] = RoomDoors.rotate(mask, r * 90);
        }
        return new Candidate(name, SimFloorGen.typeOf(name), byRotation);
    }

    private static Grown growOnce(List<Candidate> pool, int minRooms, int wantCells, int puzzles,
                                  int roomsToBlood, boolean spineWanted, List<Pin> pins, Random rng) {
        Map<String, Candidate> byName = new HashMap<>();
        List<Candidate> normal = new ArrayList<>();
        List<Candidate> puzzleRooms = new ArrayList<>();
        // Trap rooms stay out of the normal pool so a floor gets exactly one, on purpose (see wantTrap below).
        List<Candidate> trapRooms = new ArrayList<>();
        for (Candidate c : pool) {
            byName.put(c.name().toLowerCase(Locale.ROOT), c);
            if (isTrap(c.name(), c.type())) {
                trapRooms.add(c);
                continue;
            }
            switch (c.type().toUpperCase(Locale.ROOT)) {
                case "PUZZLE" -> puzzleRooms.add(c);
                case "BLOOD", "ENTRANCE", "FAIRY" -> {
                    // Given rooms are placed deliberately, never picked at random.
                }
                default -> normal.add(c);
            }
        }
        Candidate entrance = byName.get("entrance");
        if (entrance == null || normal.isEmpty()) return null;
        // Doorways from the entrance to blood: his rooms, plus the fairy when there is one, plus one. Only the
        // fallback growth below reads it; the planned path is exact by construction.
        int bloodDepth = roomsToBlood + (byName.containsKey("fairy") ? 2 : 1);

        int[] occupied = new int[GRID * GRID];
        java.util.Arrays.fill(occupied, -1);
        List<Placement> placed = new ArrayList<>();
        // The Candidate behind each placement, parallel to `placed`: a pinned room's doorways are re-read when reached.
        List<Candidate> placedFrom = new ArrayList<>();
        List<Link> links = new ArrayList<>();
        List<Stub> stubs = new ArrayList<>();
        Set<String> used = new HashSet<>();
        int filled = 0;
        int puzzlesLeft = puzzles;
        int bloodPlacedDepth = -1;
        boolean[] fairyPlaced = {false};
        // Cells the fairy and blood rooms cover, so neither is put next door to the other (a room must sit between
        // green and fairy, and fairy and blood). Checked both ways.
        java.util.Set<Long> fairyCells = new HashSet<>();
        java.util.Set<Long> bloodCells = new HashSet<>();
        List<Stub> failed = new ArrayList<>();
        /**
         * Which room each placed room grew out of, by index, or -1 for a root (the entrance, an unreached pin). Aligned
         * with {@code placed}: every commit site adds an entry. The fairy rule needs ancestry, the floor records only depth.
         */
        List<Integer> parentOf = new ArrayList<>();
        /** The fairy room's index once it is down, or -1. */
        int[] fairyIndex = {-1};

        // Rooms on the grid that nothing has reached yet: every pin except a pinned entrance. Their doorways are stubs
        // from the start, so a neighbor scores a MATCH and growth is drawn toward them, but the floor may not grow FROM
        // one (an unreachable wing) until {@link #wakePins} finds a real doorway pair joining it.
        Set<Integer> dormant = new HashSet<>();
        int entrancePin = -1;
        int entranceIdx = -1;
        int[] pinRotation = pins.isEmpty() ? new int[0] : assignPinRotations(pins, rng);
        List<String> pinsUnused = new ArrayList<>();
        List<String> pinsUnusedNames = new ArrayList<>();
        List<String> pinsReached = new ArrayList<>();
        for (int i = 0; i < pins.size(); i++) {
            Pin p = pins.get(i);
            if (pinRotation[i] < 0) {
                pinsUnusedNames.add(p.name());
                pinsUnused.add(p.name() + " - overlaps another room you placed");
                continue;
            }
            int idx = commit(p.candidate(), pinRotation[i] * 90, p.cellX(), p.cellZ(), 0,
                    occupied, placed, placedFrom, stubs, used);
            parentOf.add(-1);   // a pin is a root until something reaches it
            RoomDoors.Mask pm = p.candidate().byRotation()[pinRotation[i]];
            filled += pm.tilesX() * pm.tilesZ();
            // A pinned puzzle IS one of the slider's puzzles, so the growth owes one fewer.
            if ("PUZZLE".equalsIgnoreCase(p.candidate().type())) {
                puzzlesLeft--;
            }
            if ("ENTRANCE".equalsIgnoreCase(p.candidate().type()) && entrancePin < 0) {
                entrancePin = idx;   // his own entrance cell is the seed, not a random edge
                entranceIdx = idx;
                pinsReached.add(p.name());
            } else {
                dormant.add(idx);
            }
            // A pinned given room is on the grid before the loop, so the cell rules about the others know it now.
            if ("FAIRY".equalsIgnoreCase(p.candidate().type())) {
                fairyCellsInto(fairyCells, pm, p.cellX(), p.cellZ());
                fairyPlaced[0] = true;
                fairyIndex[0] = idx;
            }
            if ("BLOOD".equalsIgnoreCase(p.candidate().type())) {
                fairyCellsInto(bloodCells, pm, p.cellX(), p.cellZ());
            }
        }

        if (entrancePin < 0) {
            // The entrance starts on an edge of the grid, the way a real floor's does.
            int entranceRotation;
            RoomDoors.Mask em;
            int ex;
            int ez;
            int seat = 0;
            while (true) {
                entranceRotation = rng.nextInt(4);
                em = entrance.byRotation()[entranceRotation];
                ex = rng.nextBoolean() ? 0 : gw() - em.tilesX();
                ez = rng.nextInt(Math.max(1, gh() - em.tilesZ() + 1));
                if (rng.nextBoolean()) {
                    int swap = ex;
                    ex = rng.nextInt(Math.max(1, gw() - em.tilesX() + 1));
                    ez = swap == 0 ? 0 : gh() - em.tilesZ();
                }
                // With pins the draw can land on one and is redrawn. A pinned Fairy or Blood is a goal at a set path
                // length, so the seat must be within reach of it (each room spans at most four cells).
                if (pins.isEmpty() || (fits(occupied, ex, ez, em.tilesX(), em.tilesZ())
                        && seatReaches(placed, placedFrom, em, ex, ez, roomsToBlood, seat))) {
                    break;
                }
                if (++seat >= 60) {
                    return null;   // his pins leave no edge cell for an entrance; another attempt may differ
                }
            }
            // Degrees, not the index.
            entranceIdx = commit(entrance, entranceRotation * 90, ex, ez, 0, occupied, placed, placedFrom, stubs,
                    used);
            parentOf.add(-1);   // the seed
            filled += em.tilesX() * em.tilesZ();
        }
        if (!dormant.isEmpty()) {
            // A pin can be next door to the seed, so give it the chance to be reached before anything grows.
            bloodPlacedDepth = wakePins(occupied, placed, placedFrom, stubs, links, dormant, pinsReached,
                    bloodCells, bloodPlacedDepth);
        }

        // The path to blood is laid FIRST, at exactly the slider's length with the fairy on it (growing and dropping
        // blood at the first deep enough stub made the depth a lower bound): Entrance, the slider's rooms with the
        // fairy among them (never next to the entrance or blood), Blood, by a bounded search; the rest grows around
        // it. doorLinks makes it THE path through the doors by deciding its links first.
        List<Link> spineLinks = new ArrayList<>();
        Candidate fairyRoom = byName.get("fairy");
        Candidate bloodRoom = byName.get("blood");
        // A pinned Fairy or Blood is the path's goal at its own cell: the path must arrive through one of its doorways
        // at the right length. Only while dormant (one next to the entrance was reached at depth 1).
        int fairyPin = fairyRoom == null ? -1 : pinnedIndex(placed, fairyRoom.name());
        int bloodPin = bloodRoom == null ? -1 : pinnedIndex(placed, bloodRoom.name());
        boolean fairyFree = fairyRoom != null && (fairyPin >= 0 ? dormant.contains(fairyPin)
                : !used.contains(fairyRoom.name()));
        boolean bloodFree = bloodRoom != null && (bloodPin >= 0 ? dormant.contains(bloodPin)
                : !used.contains(bloodRoom.name()));
        if (spineWanted && entranceIdx >= 0 && fairyFree && bloodFree && bloodPlacedDepth < 0) {
            int intermediates = roomsToBlood + 1;   // his rooms plus the fairy
            // An unpinned fairy goes at a drawn position, 2..intermediates-1 (never next to the entrance or blood);
            // a pinned one at whichever of those positions the path reaches it.
            int fairyAt = fairyPin >= 0 ? -1 : 2 + rng.nextInt(Math.max(1, intermediates - 2));
            List<SpineStep> spine = planSpine(placed, placedFrom, entranceIdx, occupied, normal, fairyRoom,
                    bloodRoom, fairyPin, bloodPin, fairyCells, intermediates, fairyAt, used, rng,
                    wantCells - minRooms);
            if (spine == null) {
                return null;   // this seat could not take the path; attemptLoop draws another
            }
            // The goals leave `dormant` while the path is committed, so a path room cannot wake one early at the wrong depth.
            dormant.remove(fairyPin);
            dormant.remove(bloodPin);
            int prev = entranceIdx;
            int depth = 0;
            for (SpineStep st : spine) {
                depth++;
                int tx = st.fromX() + RoomDoors.DX[st.side()];
                int tz = st.fromZ() + RoomDoors.DZ[st.side()];
                int idx;
                if (st.pin() >= 0) {
                    idx = st.pin();
                    parentOf.set(idx, prev);
                    bloodPlacedDepth = adopt(idx, depth, placed, placedFrom, stubs, pinsReached, bloodCells,
                            bloodPlacedDepth);
                } else {
                    idx = commit(st.candidate(), st.rotation() * 90, st.originX(), st.originZ(), depth,
                            occupied, placed, placedFrom, stubs, used);
                    parentOf.add(prev);
                    filled += placed.get(idx).cellsX() * placed.get(idx).cellsZ();
                }
                Link link = new Link(st.fromX(), st.fromZ(), tx, tz);
                links.add(link);
                spineLinks.add(link);
                consume(stubs, st.fromX(), st.fromZ(), st.side(), prev);
                consume(stubs, tx, tz, (st.side() + 2) % 4, idx);
                RoomDoors.Mask mask = st.candidate().byRotation()[st.rotation()];
                if (st.candidate().name().equals(bloodRoom.name())) {
                    bloodPlacedDepth = depth;
                    fairyCellsInto(bloodCells, mask, st.originX(), st.originZ());
                    final int bloodIdx = idx;
                    stubs.removeIf(s -> s.owner == bloodIdx);   // blood is the end of the run, one way in
                } else {
                    if (st.candidate().name().equals(fairyRoom.name())) {
                        fairyPlaced[0] = true;
                        fairyIndex[0] = idx;
                        fairyCellsInto(fairyCells, mask, st.originX(), st.originZ());
                    }
                    bloodPlacedDepth = meetNeighbours(st.candidate(), mask, st.originX(), st.originZ(), idx, depth,
                            occupied, placed, placedFrom, stubs, links, dormant, pinsReached, bloodCells,
                            bloodPlacedDepth);
                }
                prev = idx;
            }
            if (!dormant.isEmpty()) {
                bloodPlacedDepth = wakePins(occupied, placed, placedFrom, stubs, links, dormant, pinsReached,
                        bloodCells, bloodPlacedDepth);
            }
        }

        for (int pass = 0; pass < 2; pass++) {
            boolean relaxed = pass == 1;
            if (relaxed) {
                stubs.addAll(failed);
                failed.clear();
            }
            int guard = 0;
            List<Integer> live = new ArrayList<>();
            // Finished needs the cell target, the room count and a blood room.
            while ((filled < wantCells || placed.size() < minRooms || bloodPlacedDepth < 0)
                    && !stubs.isEmpty() && guard++ < 4000) {
                int cellsLeft = wantCells - filled;
                boolean needMore = filled < wantCells || placed.size() < minRooms;
                // Below a real floor's cells-per-room the next room should be big, above it small rooms fill gaps.
                // maxArea: every room still owed needs a cell left, or big rooms finish the floor under its room count.
                int roomsShort = Math.max(0, minRooms - placed.size());
                int maxArea = cellsLeft <= 0
                        ? Integer.MAX_VALUE
                        : Math.max(1, cellsLeft - Math.max(0, roomsShort - 1));
                boolean preferBig = needMore && maxArea > 1
                        && (double) filled / Math.max(1, placed.size()) < (double) wantCells / Math.max(1, minRooms)
                        && cellsLeft >= 2;
                // A dormant pin's stubs are listed so meeting one scores as a match, but the floor may not grow from one.
                live.clear();
                for (int i = 0; i < stubs.size(); i++) {
                    if (!dormant.contains(stubs.get(i).owner)) {
                        live.add(i);
                    }
                }
                if (live.isEmpty()) {
                    break;   // everything still open belongs to a room nothing can reach
                }
                // While blood is owed, bias the draw toward the fairy's own subtree so a stub exists under it to put blood
                // in. A bias, not a restriction: with nothing open there it falls back to the whole list.
                List<Integer> drawFrom = live;
                if (fairyIndex[0] >= 0 && bloodPlacedDepth < 0) {
                    List<Integer> under = new ArrayList<>();
                    for (int i : live) {
                        if (isDescendant(parentOf, stubs.get(i).owner, fairyIndex[0])) {
                            under.add(i);
                        }
                    }
                    if (!under.isEmpty()) {
                        drawFrom = under;
                    }
                }
                int si = drawFrom.get(rng.nextInt(drawFrom.size()));
                Stub stub = stubs.get(si);
                int tx = stub.cellX + RoomDoors.DX[stub.side];
                int tz = stub.cellZ + RoomDoors.DZ[stub.side];
                if (!inside(tx, tz) || occupied[tz * GRID + tx] >= 0) {
                    stubs.remove(si);
                    continue;
                }

                List<Candidate> wanted;
                // Blood at the depth asked for (a request, not a promise: a shallow floor may have no branch that deep), or
                // at the last chance. The fairy is on the way to blood by ancestry: blood grows only out of a room the fairy
                // is an ancestor of. The escape hatch (last chance) stays, as a floor with no blood room is not a floor;
                // attemptLoop scores and retries.
                boolean lastChanceBlood = cellsLeft <= 2 && stub.depth >= 2;
                boolean fairyOnWay = fairyIndex[0] >= 0 && isDescendant(parentOf, stub.owner, fairyIndex[0]);
                boolean wantBlood = bloodPlacedDepth < 0 && byName.containsKey("blood")
                        && (fairyOnWay || lastChanceBlood || !byName.containsKey("fairy"))
                        && (stub.depth + 1 >= bloodDepth || (!needMore && stub.depth >= 2)
                            || lastChanceBlood)
                        && !touchesFairy(tx, tz, fairyCells);
                // No coin flip: the fairy goes in at the first spot that can take it, since blood waits on it and a late
                // fairy has no subtree under it.
                boolean wantFairy = !fairyPlaced[0] && !wantBlood && needMore && stub.depth >= 1
                        && byName.containsKey("fairy") && !touchesFairy(tx, tz, bloodCells);
                if (wantBlood) {
                    wanted = List.of(byName.get("blood"));
                } else if (wantFairy) {
                    wanted = List.of(byName.get("fairy"));
                } else if (!needMore) {
                    // Only blood is left: drop the stub rather than overshoot the size hunting for a place for it.
                    failed.add(stubs.remove(si));
                    continue;
                } else if (wantTrap(trapRooms, used, stub.depth, cellsLeft, placed.size(), minRooms, rng)) {
                    // A coin flip while the floor is young, every stub once it is nearly full.
                    wanted = trapRooms;
                } else if (puzzlesLeft > 0 && !puzzleRooms.isEmpty()
                        && (rng.nextDouble() < 0.35 || cellsLeft <= puzzlesLeft * 2 + 2)) {
                    // A coin flip, every stub once few cells are left (ensurePuzzles is the last resort).
                    wanted = puzzleRooms;
                } else {
                    wanted = normal;
                }
                // The dead-end guard counts cells: a one-door room gives no doorway back, so it waits until little is left.
                int remaining = Math.max(cellsLeft, minRooms - placed.size());
                // A given room is never held back by the size cap.
                Best best = choose(wanted, used, stub, tx, tz, occupied, stubs, remaining,
                        wantBlood || wantFairy || wanted == puzzleRooms || wanted == trapRooms, preferBig, cellsLeft,
                        wantBlood || wantFairy || wanted == trapRooms ? Integer.MAX_VALUE : maxArea, dormant, rng);
                if (best == null && wanted != normal && needMore) {
                    best = choose(normal, used, stub, tx, tz, occupied, stubs, remaining, false,
                            preferBig, cellsLeft, maxArea, dormant, rng);
                }
                if (best == null) {
                    failed.add(stubs.remove(si));
                    continue;
                }

                int idx = commit(best.candidate, best.rotation, best.originX, best.originZ, stub.depth + 1,
                        occupied, placed, placedFrom, stubs, used);
                parentOf.add(stub.owner);
                filled += placed.get(idx).cellsX() * placed.get(idx).cellsZ();
                links.add(new Link(stub.cellX, stub.cellZ, tx, tz));
                stubs.remove(si);
                consume(stubs, tx, tz, (stub.side + 2) % 4, idx);
                // Other doorways meeting one facing back are doors too: the loops (doorLinks keeps one way in).
                // Best.rotation is degrees, divided down to an index.
                bloodPlacedDepth = meetNeighbours(best.candidate, best.candidate.byRotation()[best.rotation / 90],
                        best.originX, best.originZ, idx, stub.depth + 1, occupied, placed, placedFrom, stubs, links,
                        dormant, pinsReached, bloodCells, bloodPlacedDepth);
                if ("PUZZLE".equalsIgnoreCase(best.candidate.type())) {
                    puzzlesLeft--;
                    // Nothing grows out of a puzzle: its other doorways go to the bricked-up list (see isOneDoor).
                    for (int k = stubs.size() - 1; k >= 0; k--) {
                        if (stubs.get(k).owner == idx) {
                            failed.add(stubs.remove(k));
                        }
                    }
                }
                // What went in, not what was asked for: a blood request that could not fit falls back to an ordinary room.
                boolean gotFairy = wantFairy && "FAIRY".equalsIgnoreCase(best.candidate.type());
                boolean gotBlood = wantBlood && "BLOOD".equalsIgnoreCase(best.candidate.type());
                if (gotFairy) {
                    fairyPlaced[0] = true;
                    fairyIndex[0] = idx;
                    fairyCellsInto(fairyCells, best.candidate.byRotation()[best.rotation / 90],
                            best.originX, best.originZ);
                }
                if (gotBlood) {
                    if (!fairyOnWay && fairyIndex[0] >= 0) {
                        // The escape hatch should be rare; this line in every log means the bias above is not working.
                        LOGGER.warn("Sim floor: blood went in at depth {} WITHOUT the fairy on the way to it"
                                + " - the fairy's side of the floor had nothing left to grow into",
                                stub.depth + 1);
                    }
                    bloodPlacedDepth = stub.depth + 1;
                    fairyCellsInto(bloodCells, best.candidate.byRotation()[best.rotation / 90],
                            best.originX, best.originZ);
                    // Blood is the end of the run: nothing is attached beyond it.
                    stubs.removeIf(s -> s.owner == idx);
                }
                if (!dormant.isEmpty()) {
                    bloodPlacedDepth = wakePins(occupied, placed, placedFrom, stubs, links, dormant,
                            pinsReached, bloodCells, bloodPlacedDepth);
                }
            }
            if (filled >= wantCells && placed.size() >= minRooms && bloodPlacedDepth >= 0) break;
        }

        // A pin nothing ever reached comes off the floor (with its open doorways) and is named for the caller: leaving
        // it would hand the builder a room with no way in. It has no links, as a dormant room's stubs are consumed on waking.
        List<Placement> kept = placed;
        if (!dormant.isEmpty()) {
            kept = new ArrayList<>();
            for (int i = 0; i < placed.size(); i++) {
                if (dormant.contains(i)) {
                    pinsUnusedNames.add(placed.get(i).name());
                    pinsUnused.add(placed.get(i).name() + " - nothing could open a doorway into it at cell "
                            + placed.get(i).originX() + "," + placed.get(i).originZ());
                } else {
                    kept.add(placed.get(i));
                }
            }
            stubs.removeIf(s -> dormant.contains(s.owner));
            failed.removeIf(s -> dormant.contains(s.owner));
        }

        // Doorways with nothing on the other side: the builder bricks them up.
        List<int[]> open = new ArrayList<>();
        for (Stub s : stubs) {
            open.add(new int[]{s.cellX, s.cellZ, s.side});
        }
        for (Stub s : failed) {
            open.add(new int[]{s.cellX, s.cellZ, s.side});
        }
        return new Grown(new Floor(kept, links, open, bloodPlacedDepth, spineLinks), pinsReached, pinsUnusedNames,
                pinsUnused);
    }

    /**
     * Whether this stub should be spent on a trap room: none on the floor yet (a used trap's name is in
     * {@code used}, pinned or grown), at least one doorway in from the entrance, and either a 30% roll or the
     * floor close enough to full that waiting any longer risks never placing one.
     */
    private static boolean wantTrap(List<Candidate> trapRooms, Set<String> used, int stubDepth, int cellsLeft,
                                    int placedCount, int minRooms, Random rng) {
        if (trapRooms.isEmpty() || stubDepth < 1) return false;
        for (Candidate t : trapRooms) {
            if (used.contains(t.name())) return false;
        }
        return cellsLeft <= 8 || placedCount + 5 >= minRooms || rng.nextDouble() < 0.3;
    }

    /** Every cell a placed room covers, into {@code into}. */
    private static void fairyCellsInto(Set<Long> into, RoomDoors.Mask mask, int originX, int originZ) {
        for (int a = 0; a < mask.tilesX(); a++) {
            for (int c = 0; c < mask.tilesZ(); c++) {
                into.add(cellKey(originX + a, originZ + c));
            }
        }
    }

    /**
     * Joins any pinned room that has just become reachable to the rest of the floor, repeating until nothing more
     * wakes (one waking can make a second reachable). A pin is reachable when one of its doorways faces a floor room
     * that has an unused doorway facing back, the growth's own test, so no door goes through a wall.
     *
     * @return the blood depth, updated if the room that woke was the blood room he pinned
     */
    private static int wakePins(int[] occupied, List<Placement> placed, List<Candidate> placedFrom,
                                List<Stub> stubs, List<Link> links, Set<Integer> dormant,
                                List<String> reached, Set<Long> bloodCells, int bloodDepth) {
        boolean changed = true;
        while (changed && !dormant.isEmpty()) {
            changed = false;
            for (int d : new ArrayList<>(dormant)) {
                Placement p = placed.get(d);
                RoomDoors.Mask m = placedFrom.get(d).byRotation()[p.rotation() / 90];
                for (int[] door : RoomDoors.doorCells(m, p.originX(), p.originZ())) {
                    int nx = door[0] + RoomDoors.DX[door[2]];
                    int nz = door[1] + RoomDoors.DZ[door[2]];
                    if (!inside(nx, nz)) continue;
                    int neighbour = occupied[nz * GRID + nx];
                    if (neighbour < 0 || neighbour == d || dormant.contains(neighbour)) {
                        continue;   // empty, itself, or another room nothing has reached either
                    }
                    if (forbiddenPair(p.type(), placed.get(neighbour).type())) continue;
                    if (!hasStub(stubs, door[0], door[1], door[2], d)
                            || !consume(stubs, nx, nz, (door[2] + 2) % 4, neighbour)) {
                        continue;
                    }
                    consume(stubs, door[0], door[1], door[2], d);
                    links.add(new Link(door[0], door[1], nx, nz));
                    dormant.remove(d);
                    changed = true;
                    bloodDepth = adopt(d, placed.get(neighbour).depth() + 1, placed, placedFrom, stubs,
                            reached, bloodCells, bloodDepth);
                    break;
                }
            }
        }
        return bloodDepth;
    }

    /** Whether {@code room} is {@code ancestor} or grew out of it (the fairy rule in {@link #growOnce}); the walk is bounded, never trusted to terminate. */
    private static boolean isDescendant(List<Integer> parentOf, int room, int ancestor) {
        int at = room;
        for (int steps = 0; at >= 0 && steps <= parentOf.size(); steps++) {
            if (at == ancestor) return true;
            at = at < parentOf.size() ? parentOf.get(at) : -1;
        }
        return false;
    }

    /**
     * Books a pinned room in as part of the floor, now that a doorway has been opened into it: it and its open
     * doorways take their depth from the room that reached it (a pin left at zero would look like a second entrance).
     *
     * @return the blood depth, set if the room adopted is the blood room he pinned
     */
    private static int adopt(int idx, int depth, List<Placement> placed, List<Candidate> placedFrom,
                             List<Stub> stubs, List<String> reached, Set<Long> bloodCells, int bloodDepth) {
        Placement p = placed.get(idx);
        placed.set(idx, new Placement(p.name(), p.rotation(), p.originX(), p.originZ(),
                p.cellsX(), p.cellsZ(), depth, p.type()));
        for (Stub s : stubs) {
            if (s.owner == idx) {
                s.depth = depth;
            }
        }
        reached.add(p.name());
        if ("BLOOD".equalsIgnoreCase(p.type())) {
            bloodDepth = depth;
            fairyCellsInto(bloodCells, placedFrom.get(idx).byRotation()[p.rotation() / 90],
                    p.originX(), p.originZ());
            stubs.removeIf(s -> s.owner == idx);   // blood is the end of the run
        }
        if (isOneDoor(p.type())) {
            stubs.removeIf(s -> s.owner == idx);   // and so is a puzzle - see isOneDoor
        }
        return bloodDepth;
    }

    /**
     * Every doorway of a room just committed that meets a doorway facing back becomes a link - this is what puts
     * loops in the floor ({@link #doorLinks} then keeps one way into each room). Opening one into a dormant pin
     * wakes it. Moved out of {@link #growOnce}'s loop unchanged so the planned path's rooms get the same pass.
     *
     * @param depth the new room's own depth
     * @return the blood depth, updated if a pinned blood room woke
     */
    private static int meetNeighbours(Candidate c, RoomDoors.Mask mask, int originX, int originZ, int idx,
                                      int depth, int[] occupied, List<Placement> placed,
                                      List<Candidate> placedFrom, List<Stub> stubs, List<Link> links,
                                      Set<Integer> dormant, List<String> pinsReached, Set<Long> bloodCells,
                                      int bloodPlacedDepth) {
        for (int[] door : RoomDoors.doorCells(mask, originX, originZ)) {
            int nx = door[0] + RoomDoors.DX[door[2]];
            int nz = door[1] + RoomDoors.DZ[door[2]];
            if (!inside(nx, nz)) continue;
            int neighbour = occupied[nz * GRID + nx];
            if (neighbour < 0 || neighbour == idx) continue;
            if (forbiddenPair(c.type(), placed.get(neighbour).type())
                    || isOneDoor(c.type()) || isOneDoor(placed.get(neighbour).type())) {
                continue;   // a puzzle keeps the one door it came in by - see isOneDoor
            }
            if (consume(stubs, nx, nz, (door[2] + 2) % 4, neighbour)) {
                links.add(new Link(door[0], door[1], nx, nz));
                consume(stubs, door[0], door[1], door[2], idx);
                // Usually the doorway that reaches a pin: it must be adopted here, or it is pruned later with the link still pointing at it.
                if (dormant.remove(neighbour)) {
                    bloodPlacedDepth = adopt(neighbour, depth + 1, placed, placedFrom, stubs,
                            pinsReached, bloodCells, bloodPlacedDepth);
                }
            }
        }
        return bloodPlacedDepth;
    }

    /** The index of a room he pinned by this name, or -1. Pins are committed before anything else is. */
    private static int pinnedIndex(List<Placement> placed, String name) {
        for (int i = 0; i < placed.size(); i++) {
            if (placed.get(i).name().equalsIgnoreCase(name)) return i;
        }
        return -1;
    }

    /**
     * One room of the planned Entrance-to-Blood path, and the doorway (cell and side) of the room before it that
     * leads into it. {@code pin} is the placement index when the room is one he pinned (already on the grid),
     * else -1.
     */
    private record SpineStep(Candidate candidate, int rotation, int originX, int originZ,
                             int fromX, int fromZ, int side, int pin) {
    }

    /** One way to place the next room of the path, with its sort key drawn once (no RNG in a comparator). */
    private record SpineOption(SpineStep step, double key) {
    }

    /** How many placements the path search may try before giving the attempt up (attemptLoop draws again). */
    private static final int SPINE_BUDGET = 4000;

    /** How many different rooms per position of the path the search tries before backing up a room. */
    private static final int SPINE_BRANCH = 4;

    /**
     * Plans the Entrance-to-Blood path: {@code intermediates} rooms - the Fairy at position {@code fairyAt}
     * (2..intermediates-1, so never next to the Entrance or Blood), ordinary rooms with at least two doorways
     * everywhere else - then Blood, each joined to the one before through a measured doorway in both rooms.
     * Depth-first with backtracking, bounded by {@link #SPINE_BUDGET}. A pinned Fairy or Blood
     * ({@code fairyPin}/{@code bloodPin} >= 0) is arrived at instead of placed, the fairy at any allowed position.
     *
     * @return the rooms in order, Blood last, or null when this attempt cannot take a path that long
     */
    private static List<SpineStep> planSpine(List<Placement> placed, List<Candidate> placedFrom, int entranceIdx,
                                             int[] occupied, List<Candidate> normal, Candidate fairy,
                                             Candidate blood, int fairyPin, int bloodPin, Set<Long> fairyCells,
                                             int intermediates, int fairyAt, Set<String> used, Random rng,
                                             int slack) {
        Map<String, Double> key = new HashMap<>();
        List<Candidate> ordinary = new ArrayList<>();
        for (Candidate c : normal) {
            if (c.doorCount() >= 2) {
                ordinary.add(c);
                // choose()'s own ordering with small rooms preferred: area, doorways, a die, recency.
                key.put(c.name(), c.area(0) * 0.45 - c.doorCount() * 0.9 + rng.nextDouble() * 4.0
                        + recency(c.name()) * RECENCY_ORDER_WEIGHT);
            }
        }
        key.put(fairy.name(), 0.0);
        key.put(blood.name(), 0.0);
        Spine search = new Spine(placed, placedFrom, occupied.clone(), ordinary, fairy, blood, fairyPin, bloodPin,
                intermediates, fairyAt, new HashSet<>(used), key, rng);
        search.fairyCells.addAll(fairyCells);
        search.slack = slack;
        Placement start = placed.get(entranceIdx);
        return search.extend(1, placedFrom.get(entranceIdx).byRotation()[start.rotation() / 90],
                start.originX(), start.originZ(), entranceIdx, false) ? search.out : null;
    }

    /** The search state of {@link #planSpine}. */
    private static final class Spine {
        final List<Placement> placed;
        final List<Candidate> placedFrom;
        final int[] occ;
        final List<Candidate> ordinary;
        final Candidate fairy;
        final Candidate blood;
        final int fairyPin;
        final int bloodPin;
        final int intermediates;
        final int fairyAt;
        final Set<String> used;
        final Map<String, Double> key;
        final Random rng;
        final Set<Long> fairyCells = new HashSet<>();
        final List<SpineStep> out = new ArrayList<>();
        int budget = SPINE_BUDGET;
        /**
         * Cells beyond one a room the path's rooms may take together: the floor's cells less its room minimum (big
         * path rooms on a small floor leave too few cells for the room count).
         */
        int slack = Integer.MAX_VALUE;
        int extraUsed;

        Spine(List<Placement> placed, List<Candidate> placedFrom, int[] occ, List<Candidate> ordinary,
              Candidate fairy, Candidate blood, int fairyPin, int bloodPin, int intermediates, int fairyAt,
              Set<String> used, Map<String, Double> key, Random rng) {
            this.placed = placed;
            this.placedFrom = placedFrom;
            this.occ = occ;
            this.ordinary = ordinary;
            this.fairy = fairy;
            this.blood = blood;
            this.fairyPin = fairyPin;
            this.bloodPin = bloodPin;
            this.intermediates = intermediates;
            this.fairyAt = fairyAt;
            this.used = used;
            this.key = key;
            this.rng = rng;
        }

        /**
         * Extends the path by the room at position {@code step}, entered from {@code from} (placement index
         * {@code fromIdx}, or -1 for a room only planned). {@code fairyDone} says whether the fairy is behind.
         */
        boolean extend(int step, RoomDoors.Mask from, int fromOx, int fromOz, int fromIdx, boolean fairyDone) {
            boolean last = step == intermediates + 1;
            if (last && !fairyDone) return false;
            boolean fairyHere = !last && !fairyDone && (fairyPin >= 0
                    ? step >= 2 && step <= intermediates - 1
                    : step == fairyAt);
            // A drawn fairy position is the only room allowed there; a pinned fairy may be arrived at on any
            // allowed step, and must be by the last one.
            boolean fairyOnly = fairyHere && (fairyPin < 0 || step == intermediates - 1);
            List<SpineOption> options = new ArrayList<>();
            for (int[] door : RoomDoors.doorCells(from, fromOx, fromOz)) {
                int tx = door[0] + RoomDoors.DX[door[2]];
                int tz = door[1] + RoomDoors.DZ[door[2]];
                if (!inside(tx, tz)) continue;
                int need = (door[2] + 2) % 4;
                int there = occ[tz * GRID + tx];
                if (there >= 0) {
                    // Only a pinned goal may be stepped onto, through a doorway of its own facing back.
                    int goal = last ? bloodPin : fairyHere ? fairyPin : -1;
                    if (goal < 0 || there != goal || there == fromIdx) continue;
                    Placement g = placed.get(goal);
                    Candidate gc = placedFrom.get(goal);
                    RoomDoors.Mask gm = gc.byRotation()[g.rotation() / 90];
                    if (!hasDoor(gm, g.originX(), g.originZ(), tx, tz, need)
                            || (last && touchesAny(gm, g.originX(), g.originZ(), fairyCells))) {
                        continue;
                    }
                    options.add(new SpineOption(new SpineStep(gc, g.rotation() / 90, g.originX(), g.originZ(),
                            door[0], door[1], door[2], goal), -100.0));
                    continue;
                }
                List<Candidate> pool;
                if (last) {
                    pool = bloodPin >= 0 ? List.of() : List.of(blood);
                } else if (fairyHere && fairyPin < 0) {
                    pool = List.of(fairy);
                } else if (fairyOnly) {
                    pool = List.of();
                } else {
                    pool = ordinary;
                }
                for (Candidate c : pool) {
                    if (used.contains(c.name()) || excluded(c.name(), used)) continue;
                    for (int r = 0; r < 4; r++) {
                        RoomDoors.Mask m = c.byRotation()[r];
                        for (int packed : m.edges()) {
                            if (RoomDoors.sideOf(packed) != need) continue;
                            int[] o = originFor(m, packed, need, tx, tz);
                            if (!fits(occ, o[0], o[1], m.tilesX(), m.tilesZ())
                                    || extraUsed + m.tilesX() * m.tilesZ() - 1 > slack) {
                                continue;
                            }
                            // Blood never next to the fairy (a room always between); everything before blood
                            // needs a doorway onward.
                            if (last ? touchesAny(m, o[0], o[1], fairyCells)
                                    : !hasOnward(m, o[0], o[1], tx, tz, need)) {
                                continue;
                            }
                            double k = key.get(c.name()) + rng.nextDouble();
                            boolean toFairy = !fairyDone && fairyPin >= 0;
                            int goal = toFairy ? fairyPin : bloodPin;
                            if (goal >= 0) {
                                // A pinned goal must stay reachable in the rooms left (each spans at most four cells): cut dead branches, nearer first.
                                int goalStep = toFairy ? intermediates - 1 : intermediates + 1;
                                int gap = gap(m, o[0], o[1], placed.get(goal), placedFrom.get(goal));
                                if (gap - 1 > 4 * (goalStep - step - 1)) continue;
                                k += 0.6 * gap;
                            }
                            options.add(new SpineOption(
                                    new SpineStep(c, r, o[0], o[1], door[0], door[1], door[2], -1), k));
                        }
                    }
                }
            }
            options.sort(Comparator.comparingDouble(SpineOption::key));
            // At most SPINE_BRANCH different rooms per position (every placement of a chosen room is still tried).
            Set<String> tried = new HashSet<>();
            for (SpineOption opt : options) {
                if (budget-- <= 0) return false;
                SpineStep st = opt.step();
                if (tried.add(st.candidate().name()) && tried.size() > SPINE_BRANCH) return false;
                RoomDoors.Mask m = st.candidate().byRotation()[st.rotation()];
                boolean isPin = st.pin() >= 0;
                if (!isPin) {
                    mark(m, st.originX(), st.originZ(), Integer.MAX_VALUE);
                    extraUsed += m.tilesX() * m.tilesZ() - 1;
                }
                out.add(st);
                if (last) return true;
                used.add(st.candidate().name());
                boolean isFairy = st.candidate().name().equals(fairy.name());   // a pin is its own Candidate object
                Set<Long> fairyBefore = isFairy ? new HashSet<>(fairyCells) : null;
                if (isFairy) {
                    fairyCellsInto(fairyCells, m, st.originX(), st.originZ());
                }
                if (extend(step + 1, m, st.originX(), st.originZ(), isPin ? st.pin() : Integer.MAX_VALUE,
                        fairyDone || isFairy)) {
                    return true;
                }
                if (isFairy) {
                    fairyCells.clear();
                    fairyCells.addAll(fairyBefore);
                }
                if (!isPin) {
                    used.remove(st.candidate().name());
                    mark(m, st.originX(), st.originZ(), -1);
                    extraUsed -= m.tilesX() * m.tilesZ() - 1;
                }
                out.remove(out.size() - 1);
            }
            return false;
        }

        private void mark(RoomDoors.Mask m, int ox, int oz, int value) {
            for (int a = 0; a < m.tilesX(); a++) {
                for (int b = 0; b < m.tilesZ(); b++) {
                    occ[(oz + b) * GRID + ox + a] = value;
                }
            }
        }

        /** Whether this placement has a doorway, other than the one it is entered by, the path can go on through. */
        private boolean hasOnward(RoomDoors.Mask m, int ox, int oz, int tx, int tz, int need) {
            for (int[] door : RoomDoors.doorCells(m, ox, oz)) {
                if (door[0] == tx && door[1] == tz && door[2] == need) continue;
                int nx = door[0] + RoomDoors.DX[door[2]];
                int nz = door[1] + RoomDoors.DZ[door[2]];
                if (!inside(nx, nz)) continue;
                if (nx >= ox && nx < ox + m.tilesX() && nz >= oz && nz < oz + m.tilesZ()) {
                    continue;   // its own other half
                }
                int there = occ[nz * GRID + nx];
                if (there < 0 || (there != Integer.MAX_VALUE && (there == fairyPin || there == bloodPin))) {
                    return true;   // a free cell, or a pinned goal the path may step onto
                }
            }
            return false;
        }
    }

    /**
     * Whether an entrance seat is near enough to a pinned Fairy and Blood for the path to reach each at the
     * length asked for. Gives up being picky after 40 draws, so a seat is always found.
     */
    private static boolean seatReaches(List<Placement> placed, List<Candidate> placedFrom, RoomDoors.Mask em,
                                       int ex, int ez, int roomsToBlood, int draw) {
        if (draw >= 40) return true;
        int intermediates = roomsToBlood + 1;
        for (int i = 0; i < placed.size(); i++) {
            String t = placed.get(i).type();
            int roomsBefore = "FAIRY".equalsIgnoreCase(t) ? intermediates - 2
                    : "BLOOD".equalsIgnoreCase(t) ? intermediates : -1;
            if (roomsBefore >= 0 && gap(em, ex, ez, placed.get(i), placedFrom.get(i)) - 1 > 4 * roomsBefore) return false;
        }
        return true;
    }

    /** Manhattan distance between the nearest cells of a placement and a placed room (1 = next door). */
    private static int gap(RoomDoors.Mask m, int ox, int oz, Placement g, Candidate gc) {
        RoomDoors.Mask gm = gc.byRotation()[g.rotation() / 90];
        int dx = Math.max(0, Math.max(g.originX() - (ox + m.tilesX() - 1), ox - (g.originX() + gm.tilesX() - 1)));
        int dz = Math.max(0, Math.max(g.originZ() - (oz + m.tilesZ() - 1), oz - (g.originZ() + gm.tilesZ() - 1)));
        return dx + dz;
    }

    /** Whether a placement has a doorway at cell (x, z) on {@code side}. */
    private static boolean hasDoor(RoomDoors.Mask m, int ox, int oz, int x, int z, int side) {
        for (int[] door : RoomDoors.doorCells(m, ox, oz)) {
            if (door[0] == x && door[1] == z && door[2] == side) return true;
        }
        return false;
    }

    /** Whether any cell of this placement is, or is next door to, one of {@code cells}. */
    private static boolean touchesAny(RoomDoors.Mask m, int ox, int oz, Set<Long> cells) {
        for (int a = 0; a < m.tilesX(); a++) {
            for (int b = 0; b < m.tilesZ(); b++) {
                if (touchesFairy(ox + a, oz + b, cells)) return true;
            }
        }
        return false;
    }

    /** The origin that puts doorway {@code packed} (on side {@code need}) of {@code mask} on cell (tx, tz). */
    private static int[] originFor(RoomDoors.Mask mask, int packed, int need, int tx, int tz) {
        int index = RoomDoors.indexOf(packed);
        return switch (need) {
            case RoomDoors.NORTH -> new int[]{tx - index, tz};
            case RoomDoors.SOUTH -> new int[]{tx - index, tz - mask.tilesZ() + 1};
            case RoomDoors.WEST -> new int[]{tx, tz - index};
            default -> new int[]{tx - mask.tilesX() + 1, tz - index};
        };
    }

    private record Best(Candidate candidate, int rotation, int originX, int originZ) {
    }

    private static long cellKey(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }

    /**
     * Two room types no door may ever join directly: the fairy and the entrance or blood (a room must sit between).
     * The extra-door pass chooses nothing, so it is checked here; both doorways are left open and bricked up.
     */
    private static boolean forbiddenPair(String a, String b) {
        return ("FAIRY".equalsIgnoreCase(a) && ("ENTRANCE".equalsIgnoreCase(b) || "BLOOD".equalsIgnoreCase(b)))
                || ("FAIRY".equalsIgnoreCase(b)
                    && ("ENTRANCE".equalsIgnoreCase(a) || "BLOOD".equalsIgnoreCase(a)));
    }

    /**
     * Whether a room of this type has exactly ONE door - a puzzle (a dead end on Hypixel). Every route that links
     * rooms (growth, loop pass, fill, carve) asks this, and {@link #doorLinks} gives a puzzle one door at most.
     */
    static boolean isOneDoor(String type) { return "PUZZLE".equalsIgnoreCase(type); }

    /** Whether a cell is next door to the fairy room - blood may not be, so a room always sits between. */
    private static boolean touchesFairy(int x, int z, java.util.Set<Long> fairyCells) {
        if (fairyCells.isEmpty()) return false;
        for (int i = 0; i < 4; i++) {
            if (fairyCells.contains(cellKey(x + RoomDoors.DX[i], z + RoomDoors.DZ[i]))) return true;
        }
        return fairyCells.contains(cellKey(x, z));
    }

    /**
     * The best room, rotation and position for one doorway, or null when nothing fits.
     *
     * <p>{@code allowDeadEnd} lets the caller ask for a one-door room deliberately (a puzzle, or blood). The
     * rest of the time a one-door room is refused while the floor still needs several more, because taking one
     * spends a doorway and offers none back - a floor built out of them stops after four rooms.
     */
    private static Best choose(List<Candidate> pool, Set<String> used, Stub stub, int tx, int tz,
                               int[] occupied, List<Stub> stubs, int remaining, boolean allowDeadEnd,
                               boolean preferBig, int cellsLeft, int maxArea, Set<Integer> dormant,
                               Random rng) {
        int need = (stub.side + 2) % 4;
        List<Candidate> shortlist = new ArrayList<>();
        for (Candidate c : pool) {
            if (used.contains(c.name()) || excluded(c.name(), used)) {
                continue;   // a floor does not repeat a room, or a room's other half
            }
            if (!allowDeadEnd && remaining > 2 && c.doorCount() <= 1) continue;
            if (c.area(0) > maxArea) {
                continue;   // no cell left over for the rooms the floor still owes
            }
            shortlist.add(c);
        }
        if (shortlist.isEmpty()) {
            // Everything is used: null sends the caller to the normal pool or drops the stub (refilling put a second copy on the floor).
            return null;
        }
        java.util.Collections.shuffle(shortlist, rng);
        // Small rooms, but each doorway is worth a little under one cell of size, so the floor does not stop early.
        // Jitter is drawn once per room, never in the comparator (TimSort throws). preferBig flips the size term: behind
        // the cells-per-room of a real floor a bigger room catches up, ahead small rooms fit the last gaps.
        double areaWeight = preferBig ? -0.55 : 0.45;
        Map<String, Double> key = new HashMap<>();
        for (Candidate c : shortlist) {
            // A wide die plus the recency cost (see RECENT).
            key.put(c.name(), c.area(0) * areaWeight - c.doorCount() * 0.9 + rng.nextDouble() * 4.0
                    + recency(c.name()) * RECENCY_ORDER_WEIGHT);
        }
        shortlist.sort(Comparator.comparingDouble(c -> key.get(c.name())));

        Best best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        int examined = 0;
        for (Candidate c : shortlist) {
            // The cap only ends a search that has found something: rooms that fit a tight spot can sit past the first sixty.
            if (examined++ > 60 && best != null) break;
            for (int rotation = 0; rotation < 4; rotation++) {
                RoomDoors.Mask mask = c.byRotation()[rotation];
                for (int packed : mask.edges()) {
                    if (RoomDoors.sideOf(packed) != need) continue;
                    int index = RoomDoors.indexOf(packed);
                    int originX;
                    int originZ;
                    switch (need) {
                        case RoomDoors.NORTH -> {
                            originX = tx - index;
                            originZ = tz;
                        }
                        case RoomDoors.SOUTH -> {
                            originX = tx - index;
                            originZ = tz - mask.tilesZ() + 1;
                        }
                        case RoomDoors.WEST -> {
                            originX = tx;
                            originZ = tz - index;
                        }
                        default -> {
                            originX = tx - mask.tilesX() + 1;
                            originZ = tz - index;
                        }
                    }
                    if (!fits(occupied, originX, originZ, mask.tilesX(), mask.tilesZ())) continue;
                    // No recency here: it orders the shortlist only (see RECENCY_ORDER_WEIGHT).
                    double score = score(mask, originX, originZ, tx, tz, need, occupied, stubs,
                            cellsLeft, preferBig, dormant, rng);
                    if (score > bestScore) {
                        bestScore = score;
                        best = new Best(c, rotation * 90, originX, originZ);
                    }
                }
            }
            // Good enough: the threshold moves with the credit a multi-tile room gets while behind, or the first 1x1 ends the search.
            if (best != null && bestScore >= (preferBig ? 5.0 : 2.0)) break;
        }
        return best;
    }

    private static double score(RoomDoors.Mask mask, int originX, int originZ, int tx, int tz, int need,
                                int[] occupied, List<Stub> stubs, int cellsLeft, boolean preferBig,
                                Set<Integer> dormant, Random rng) {
        int matched = 0;
        int growable = 0;
        int seal = 0;
        // Doorways into a pinned room nothing has reached yet connect his rooms to the floor: worth more than a loop.
        int reaches = 0;
        for (int[] door : RoomDoors.doorCells(mask, originX, originZ)) {
            if (door[0] == tx && door[1] == tz && door[2] == need) {
                continue;   // the doorway being attached through
            }
            int nx = door[0] + RoomDoors.DX[door[2]];
            int nz = door[1] + RoomDoors.DZ[door[2]];
            if (!inside(nx, nz)) {
                seal++;
            } else if (occupied[nz * GRID + nx] >= 0) {
                if (hasStub(stubs, nx, nz, (door[2] + 2) % 4)) {
                    matched++;
                    if (dormant.contains(occupied[nz * GRID + nx])) {
                        reaches++;
                    }
                } else {
                    seal++;
                }
            } else {
                growable++;
            }
        }
        int stranded = cellsLeft <= 0 ? 0 : stranded(mask, originX, originZ, occupied, stubs);
        // Credit for a multi-tile room's cells while behind the cells-per-room of a real floor: its extra doorways
        // cost seal, enough alone to refuse every big room.
        double bulk = preferBig
                ? Math.min(mask.tilesX() * mask.tilesZ(), Math.max(1, cellsLeft)) - 1
                : 0;
        return matched * 2.0 + growable - seal * 3.0 - stranded * 2.5 + bulk * 1.8 + reaches * 6.0
                - rng.nextDouble() * 0.5;
    }

    /**
     * Free cells this placement would leave with no way in, ever: a cell whose every neighbor is a blank wall stays
     * a hole. A cost in {@link #score}, not a rejection in {@link #choose}, as it is sometimes still the best placement.
     */
    private static int stranded(RoomDoors.Mask mask, int originX, int originZ, int[] occupied,
                                List<Stub> stubs) {
        Set<Long> mine = new HashSet<>();
        for (int a = 0; a < mask.tilesX(); a++) {
            for (int b = 0; b < mask.tilesZ(); b++) {
                mine.add(cellKey(originX + a, originZ + b));
            }
        }
        Set<Long> doorways = new HashSet<>();
        for (int[] door : RoomDoors.doorCells(mask, originX, originZ)) {
            doorways.add(cellKey(door[0] + RoomDoors.DX[door[2]], door[1] + RoomDoors.DZ[door[2]]));
        }
        Set<Long> checked = new HashSet<>();
        int count = 0;
        for (long k : mine) {
            int cx = (int) (k >> 32);
            int cz = (int) (k & 0xffffffffL);
            for (int s = 0; s < 4; s++) {
                int nx = cx + RoomDoors.DX[s];
                int nz = cz + RoomDoors.DZ[s];
                if (!inside(nx, nz)) continue;
                long nk = cellKey(nx, nz);
                if (mine.contains(nk) || occupied[nz * GRID + nx] >= 0 || !checked.add(nk)) continue;
                if (doorways.contains(nk)) {
                    continue;   // this room opens onto it
                }
                boolean reachable = false;
                for (int t = 0; t < 4 && !reachable; t++) {
                    int ox = nx + RoomDoors.DX[t];
                    int oz = nz + RoomDoors.DZ[t];
                    if (!inside(ox, oz)) continue;
                    long ok = cellKey(ox, oz);
                    if (mine.contains(ok)) {
                        continue;   // this room's own wall, already known to be blank here
                    }
                    if (occupied[oz * GRID + ox] < 0) {
                        reachable = true;   // another free cell, so the floor can still grow into it
                    } else if (hasStub(stubs, ox, oz, (t + 2) % 4)) {
                        reachable = true;   // a placed room has a doorway pointing at it
                    }
                }
                if (!reachable) {
                    count++;
                }
            }
        }
        return count;
    }

    private static boolean fits(int[] occupied, int originX, int originZ, int w, int h) {
        if (originX < 0 || originZ < 0 || originX + w > gw() || originZ + h > gh()) return false;
        for (int a = 0; a < w; a++) {
            for (int b = 0; b < h; b++) {
                if (occupied[(originZ + b) * GRID + originX + a] >= 0) return false;
            }
        }
        return true;
    }

    private static boolean hasStub(List<Stub> stubs, int cellX, int cellZ, int side) {
        for (Stub s : stubs) {
            if (s.cellX == cellX && s.cellZ == cellZ && s.side == side) return true;
        }
        return false;
    }

    /** The same, but only counting a doorway that belongs to {@code owner}. */
    private static boolean hasStub(List<Stub> stubs, int cellX, int cellZ, int side, int owner) {
        for (Stub s : stubs) {
            if (s.cellX == cellX && s.cellZ == cellZ && s.side == side && s.owner == owner) return true;
        }
        return false;
    }

    private static boolean consume(List<Stub> stubs, int cellX, int cellZ, int side, int owner) {
        for (int i = 0; i < stubs.size(); i++) {
            Stub s = stubs.get(i);
            if (s.cellX == cellX && s.cellZ == cellZ && s.side == side && (owner < 0 || s.owner == owner)) {
                stubs.remove(i);
                return true;
            }
        }
        return false;
    }

    private static int commit(Candidate c, int rotationDegrees, int originX, int originZ, int depth,
                              int[] occupied, List<Placement> placed, List<Candidate> placedFrom,
                              List<Stub> stubs, Set<String> used) {
        int rotationIndex = ((rotationDegrees / 90) % 4 + 4) % 4;
        RoomDoors.Mask mask = c.byRotation()[rotationIndex];
        int idx = placed.size();
        for (int a = 0; a < mask.tilesX(); a++) {
            for (int b = 0; b < mask.tilesZ(); b++) {
                occupied[(originZ + b) * GRID + originX + a] = idx;
            }
        }
        placed.add(new Placement(c.name(), rotationIndex * 90, originX, originZ,
                mask.tilesX(), mask.tilesZ(), depth, c.type()));
        placedFrom.add(c);
        used.add(c.name());
        for (int[] door : RoomDoors.doorCells(mask, originX, originZ)) {
            stubs.add(new Stub(door[0], door[1], door[2], depth, idx));
        }
        return idx;
    }
}
