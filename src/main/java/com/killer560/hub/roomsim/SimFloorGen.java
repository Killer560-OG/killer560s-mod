package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.util.ModChat;

import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Generates a whole floor. The layout lives in {@link SimFloorLayout} (rooms fitted by their real doorways, rotated);
 * this file turns it into a map code: a name-table entry per placement, the rotation on every cell the room covers,
 * and a door in the cell between each pair of linked rooms. Rooms-to-blood counts rooms on the Entrance-to-Blood path
 * without blood, entrance and fairy.
 */
public final class SimFloorGen {

    private static final Random RNG = new Random();

    /** Testkit: lay floors out by {@link SimFloorLayout} alone, so a seed recorded on it still gives its floor. */
    public static volatile boolean oldLayoutForTest;

    /** The room grid inside {@link DungeonLayout}'s 11x11: rooms sit on even coordinates, doors between. */
    private static final int ROOM_GRID = (DungeonLayout.GRID + 1) / 2;

    /**
     * Floor sizes. {@code rooms} is the measured room count and only a floor under the
     * target: a room is not a cell (a 1x2 covers two of the 36 slots), so stopping at N rooms leaves rows empty. F7's 36
     * cells is measured; the smaller floors' {@code cells} are inferred. Every floor fills its own rectangle,
     * {@link #across} x {@link #down} at the grid's north-west corner, the live map's table ({@code LiveMapFeature.floorRooms}).
     */
    public enum Floor {
        ENTRANCE("Entrance", "E", 11, 19),
        F1("Floor 1", "F1", 13, 22),
        F2("Floor 2", "F2", 15, 26),
        F3("Floor 3", "F3", 16, 27),
        F4("Floor 4", "F4", 19, 33),
        F5("Floor 5", "F5", 21, 36),
        F6("Floor 6", "F6", 19, 33),
        F7("Floor 7", "F7", 21, 36);

        public final String label;
        /** The short form the rest of the mod writes a floor as ("F7", "E"), as {@link com.killer560.hub.roomsim.SimState#setFloorLabel} expects. */
        public final String code;
        /** Fewest rooms the floor may have. */
        public final int rooms;
        /** Room slots to fill: the whole {@link #across} x {@link #down} rectangle (the constructor's last argument is the old unused inference). */
        public final int cells;
        /** The floor's width and depth in room slots, from the grid's north-west corner. */
        public final int across;
        public final int down;

        /** The longest Rooms to blood this floor can hold (the designer slider's top). */
        public int maxRoomsToBlood() {
            return Math.max(MIN_ROOMS_TO_BLOOD, Math.min(MAX_ROOMS_TO_BLOOD, SimFloorLayout.maxRoomsToBlood(across, down)));
        }

        /** The most puzzles this floor holds with {@code roomsToBlood} rooms to blood (the Puzzles slider's top). */
        public int maxPuzzles(int roomsToBlood) {
            return Math.max(MIN_PUZZLES, Math.min(MAX_PUZZLES, SimFloorLayout.maxPuzzles(across, down, roomsToBlood)));
        }

        Floor(String label, String code, int rooms, int oldCells) {
            this.label = label;
            this.code = code;
            this.rooms = rooms;
            int[] size = com.killer560.hub.livemap.LiveMapFeature.floorRooms(code);
            this.across = size[0];
            this.down = size[1];
            this.cells = across * down;
        }
    }

    /** The sliders' limits, in one place so the menu and the generator agree. */
    public static final int MIN_ROOMS_TO_BLOOD = 2;
    /** Eight, not counting blood, the green room or the fairy room. */
    public static final int MAX_ROOMS_TO_BLOOD = 8;
    public static final int MIN_PUZZLES = 2;
    public static final int MAX_PUZZLES = 5;

    private SimFloorGen() {
    }

    private static final org.slf4j.Logger LOGGER =
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim");

    /**
     * A planned floor: the map code and what the planner decided, with nothing built yet.
     *
     * @param bloodDistance rooms on the Entrance-to-Blood path as built (slider counting); -1 if blood cannot be reached
     * @param bigPlaced     rooms larger than one cell
     * @param keptPins      rooms placed by hand that the floor was built AROUND
     * @param unusedPins    {@code "Name - reason"} per placed room that could not be used
     * @param missed        what the floor misses of what was asked (SimFloorLayout's shortfalls), empty when exact
     * @param filterNote    what the room filters did, for the status line; null when nothing worth saying; starts
     *                      "filters too strict" when every room was used instead
     */
    public record Planned(MapCode.Decoded decoded, String code, int placedPuzzles, int bloodDistance,
                          int bigPlaced, List<String> keptPins, List<String> unusedPins, List<String> missed,
                          String filterNote) {

        Planned withNote(String note) {
            return new Planned(decoded, code, placedPuzzles, bloodDistance, bigPlaced, keptPins, unusedPins, missed,
                    note);
        }
    }

    /** Builds and opens a floor; {@code roomsToBlood} counts ordinary rooms between the entrance and blood (not blood, entrance or fairy). */
    public static void generate(Minecraft client, Floor floor, int puzzles, int roomsToBlood) {
        // The whole-floor flag is set by SimBuilder.build, which every build path goes through (SimWorld.open clears it here).
        Planned planned = plan(floor, puzzles, roomsToBlood);
        if (planned == null) {
            return;   // plan() has already said why
        }
        // Only this entry point knows the floor (a map code carries rooms, not a floor number).
        SimState.setFloorLabel(floor.code);
        ModChat.send("Sim", ModChat.text(floor.label + ": "),
                ModChat.value(String.valueOf(planned.decoded().nameTable().length)),
                ModChat.text(" rooms, "), ModChat.value(String.valueOf(planned.placedPuzzles())),
                ModChat.text(" puzzle(s), blood "),
                ModChat.value(String.valueOf(planned.bloodDistance())), ModChat.text(" rooms in"));
        if (planned.bigPlaced() > 0) {
            ModChat.send("Sim", ModChat.dim(planned.bigPlaced() + " room(s) larger than 1x1"));
        }
        SimWorld.open(client, planned.code(), c -> SimBuilder.build(c, planned.code()),
                "Generating " + floor.label);
    }

    /** Lays out a floor without touching the world (so tests can plan many); null when it could not (said in chat). */
    public static Planned plan(Floor floor, int puzzles, int roomsToBlood) { return plan(floor, puzzles, roomsToBlood, null); }

    /**
     * The same, laid out AROUND rooms placed on the designer's grid: each pinned room keeps its cell, its rotation is
     * chosen by {@link SimFloorLayout}. A pinned room nothing can reach is left off and named in
     * {@link Planned#unusedPins()}, and the floor is laid out again without it. A pinned Entrance is the entrance; the L-shape filter does not apply to pins.
     *
     * @param pinned cell index {@code gz * ROOM_GRID + gx} to room name; null or empty makes this the three-argument form
     */
    public static Planned plan(Floor floor, int puzzles, int roomsToBlood, Map<Integer, String> pinned) {
        Planned p = planWith(floor, puzzles, roomsToBlood, pinned, null, false);
        reportUnusedPins(p);
        return p;
    }

    /**
     * The same, drawing only on the rooms {@code allow} accepts (the designer's room filters,
     * {@link SimRoomFilters#generatorAllows}); a pinned room is always allowed.
     *
     * <p>If the filtered rooms cannot make a whole floor (SimFloorLayout's shortfalls), it is laid out again from
     * every room, said in chat and in {@link Planned#filterNote()}; the recency memory is restored first. Fewer
     * allowed puzzles than the slider asks for is not a failure: the note says how many.
     *
     * @param allow null for every room, which makes this {@link #plan(Floor, int, int, Map)}
     */
    public static Planned plan(Floor floor, int puzzles, int roomsToBlood, Map<Integer, String> pinned,
                               java.util.function.Predicate<String> allow) {
        // Before the database loads every room reads NORMAL, so a type filter would misjudge them; the unfiltered path says "still loading".
        if (allow == null || !RoomDatabase.isReady()) return plan(floor, puzzles, roomsToBlood, pinned);
        Set<String> pinnedLower = new HashSet<>();
        if (pinned != null) {
            for (String n : pinned.values()) {
                pinnedLower.add(n.toLowerCase(Locale.ROOT));
            }
        }
        java.util.function.Predicate<String> keep = n -> allow.test(n) || pinnedLower.contains(n.toLowerCase(Locale.ROOT));
        int wantPuzzles = Math.max(MIN_PUZZLES, Math.min(floor.maxPuzzles(
                Math.max(MIN_ROOMS_TO_BLOOD, Math.min(floor.maxRoomsToBlood(), roomsToBlood))), puzzles));
        int allowedPuzzles = 0;
        for (Map.Entry<String, RoomLibrary.Room> e : usableRooms().entrySet()) {
            int[] fp = cellFootprint(e.getValue());
            if ("PUZZLE".equalsIgnoreCase(typeOf(e.getKey())) && fp[0] == 1 && fp[1] == 1 && keep.test(e.getKey())) {
                allowedPuzzles++;
            }
        }
        Map<String, Double> recency = SimFloorLayout.recencySnapshot();
        Planned filtered = planWith(floor, puzzles, roomsToBlood, pinned, keep, true);
        String reason = filtered == null ? "no floor could be laid out from them"
                : filtered.missed().isEmpty() ? null : String.join(", ", filtered.missed());
        if (reason != null) {
            LOGGER.warn("Sim floor: the designer's room filters cannot make a whole {} ({}); using every room",
                    floor.label, reason);
            SimFloorLayout.restoreRecency(recency);
            ModChat.send("Sim", ModChat.text("Your room filters leave too few rooms for a whole " + floor.label
                    + " (" + reason + ") - "), ModChat.dim("generated this one from every room instead."));
            Planned full = planWith(floor, puzzles, roomsToBlood, pinned, null, false);
            reportUnusedPins(full);
            return full == null ? null : full.withNote("filters too strict - used every room");
        }
        reportUnusedPins(filtered);
        if (allowedPuzzles < wantPuzzles) {
            String note = "only " + allowedPuzzles + " puzzle" + (allowedPuzzles == 1 ? "" : "s")
                    + " allowed (slider " + wantPuzzles + ")";
            ModChat.send("Sim", ModChat.text("Your filters allow " + allowedPuzzles + " puzzle room"
                    + (allowedPuzzles == 1 ? "" : "s") + " and the slider asks for " + wantPuzzles + " - "),
                    ModChat.dim("this floor has " + filtered.placedPuzzles() + "."));
            return filtered.withNote(note);
        }
        return filtered.withNote("filtered");
    }

    /** Said in chat as well as returned, so a caller that ignores the result still reports it. */
    private static void reportUnusedPins(Planned p) {
        if (p == null) return;
        for (String note : p.unusedPins()) {
            ModChat.send("Sim", ModChat.dim("could not keep your " + note));
        }
    }

    /**
     * The layout itself. {@code keep} narrows the room pool (null keeps every room); {@code quiet} keeps the
     * "could not lay out" messages out of chat, for an attempt the caller may still replace.
     */
    private static Planned planWith(Floor floor, int puzzles, int roomsToBlood, Map<Integer, String> pinned,
                                    java.util.function.Predicate<String> keep, boolean quiet) {
        long planStart = System.currentTimeMillis();
        Map<String, RoomLibrary.Room> usable = usableRooms();
        if (usable.isEmpty()) {
            ModChat.send("Sim", ModChat.text("No usable rooms in the room library - "),
                    ModChat.dim("the shipped rooms did not load (see the log)."));
            return null;
        }
        if (keep != null) {
            usable.keySet().removeIf(n -> !keep.test(n));
        }
        // Room types come from the room database; before it loads every room reads NORMAL and the layout would
        // quietly return a floor with no Entrance, Blood, Fairy, Trap or puzzle.
        if (!RoomDatabase.isReady()) {
            RoomDatabase.ensureLoading();
            ModChat.send("Sim", ModChat.text("The room database is still loading - "),
                    ModChat.dim("try again in a few seconds (without it no room is known to be the Entrance or Blood)."));
            return null;
        }
        if (floor.ordinal() < Floor.F3.ordinal()) {
            // His runs on E, F1 and F2 had no trap room (every F3+ run had one): only a pinned trap goes in there.
            usable.keySet().removeIf(n -> SimFloorLayout.isTrap(n, typeOf(n)) && (pinned == null || !pinned.containsValue(n)));
        }
        boolean anyPuzzles = puzzles == SimSlider.RANDOM;
        boolean anyWalk = roomsToBlood == SimSlider.RANDOM;
        if (anyWalk) {
            roomsToBlood = MIN_ROOMS_TO_BLOOD + RNG.nextInt(floor.maxRoomsToBlood() - MIN_ROOMS_TO_BLOOD + 1);
        }

        int wantRooms = Math.min(floor.rooms, floor.cells);
        int wantCells = Math.max(wantRooms, Math.min(floor.cells, ROOM_GRID * ROOM_GRID));
        // The slider does not count blood, the green room or the fairy: the path is the Entrance, exactly this many
        // rooms with the Fairy among them, and Blood. Both values are clamped to what this floor holds.
        int wantDistance = Math.max(MIN_ROOMS_TO_BLOOD, Math.min(floor.maxRoomsToBlood(), roomsToBlood));
        int mostPuzzles = floor.maxPuzzles(wantDistance);
        int wantPuzzles = anyPuzzles ? MIN_PUZZLES + RNG.nextInt(mostPuzzles - MIN_PUZZLES + 1)
                : Math.max(MIN_PUZZLES, Math.min(mostPuzzles, puzzles));

        SimRecencyStore.ensureLoaded();
        SimFloorLayout.PinnedFloor pinnedOut = oldLayoutForTest ? null : SimRealFloor.generate(usable, floor.ordinal(),
                floor.across, floor.down, anyPuzzles ? SimSlider.RANDOM : wantPuzzles,
                anyWalk ? SimSlider.RANDOM : wantDistance, pinned, RNG);
        if (pinnedOut == null) {
            LOGGER.info("Sim floor: laid out without the real floors' odds");
            pinnedOut = SimFloorLayout.generate(capChampions(usable, pinned), wantRooms, wantCells, wantPuzzles,
                    wantDistance, pinned, RNG, floor.across, floor.down);
        }
        if (pinnedOut != null) {
            SimRecencyStore.save();
        }
        SimFloorLayout.Floor laid = pinnedOut == null ? null : pinnedOut.floor();
        if (laid == null || laid.rooms().size() < 3) {
            if (!quiet) {
                ModChat.send("Sim", ModChat.text("Could not lay out a floor that size - "),
                        ModChat.dim("the Entrance room has to be captured first."));
            }
            return null;
        }
        // Unused pins are reported by the public plan()s once the kept floor is known.

        int gridCells = DungeonLayout.GRID * DungeonLayout.GRID;
        int[] cellRoom = new int[gridCells];
        int[] cellDoor = new int[gridCells];
        int[] cellRotation = new int[gridCells];
        java.util.Arrays.fill(cellRoom, MapCode.NO_ROOM);
        List<String> nameTable = new ArrayList<>();

        int[] entranceCell = null;
        int[] bloodCell = null;
        int placedPuzzles = 0;
        int bigPlaced = 0;
        for (SimFloorLayout.Placement p : laid.rooms()) {
            nameTable.add(p.name());
            int id = nameTable.size() - 1;
            List<int[]> cells = new ArrayList<>();
            for (int a = 0; a < p.cellsX(); a++) {
                for (int c = 0; c < p.cellsZ(); c++) {
                    if (p.covers(a, c)) {
                        cells.add(new int[]{p.originX() + a, p.originZ() + c});
                    }
                }
            }
            markRoomCells(cellRoom, cellRotation, cells, id, p.rotation());
            if (cells.size() > 1) {
                bigPlaced++;
            }
            if ("PUZZLE".equalsIgnoreCase(p.type())) {
                placedPuzzles++;
            }
            if (entranceCell == null && "ENTRANCE".equalsIgnoreCase(p.type())) {
                entranceCell = new int[]{p.originX(), p.originZ()};
            }
            if (bloodCell == null && "BLOOD".equalsIgnoreCase(p.type())) {
                bloodCell = new int[]{p.originX(), p.originZ()};
            }
        }

        // Doors live in the cell BETWEEN two rooms (a connector needs it, and the blood search steps through it).
        // No loops: laid.links() is every adjacency, not a tree, so SimFloorLayout.doorLinks picks which become
        // doors (the Entrance-to-Blood path first, then blood and entrance links, then the rest).
        int doors = 0;
        for (SimFloorLayout.Link link : SimFloorLayout.doorLinks(laid)) {
            int a = gridCell(new int[]{link.aX(), link.aZ()});
            int bCell = gridCell(new int[]{link.bX(), link.bZ()});
            int between = (a + bCell) / 2;
            if (cellDoor[between] != DungeonLayout.DOOR_NONE) continue;
            boolean toBlood = bloodCell != null
                    && (cellRoom[a] == cellRoom[gridCell(bloodCell)]
                        || cellRoom[bCell] == cellRoom[gridCell(bloodCell)]);
            boolean fromEntrance = entranceCell != null
                    && (cellRoom[a] == cellRoom[gridCell(entranceCell)]
                        || cellRoom[bCell] == cellRoom[gridCell(entranceCell)]);
            cellDoor[between] = toBlood ? DungeonLayout.DOOR_BLOOD
                    : fromEntrance ? DungeonLayout.DOOR_ENTRANCE
                    : DungeonLayout.DOOR_NORMAL;
            doors++;
        }

        LOGGER.info("[SimPhase] layout planned in {} ms: {} room(s) over {}/{} cell(s), {} door(s), "
                        + "{} doorway(s) to brick up",
                System.currentTimeMillis() - planStart, laid.rooms().size(), SimFloorLayout.cellsOf(laid),
                wantCells, doors, laid.openDoors().size());
        // Measured on the doors written, not the layout's growth depth (which is not what the doors see).
        int[] path = SimFloorLayout.pathToBlood(laid);
        if (!anyWalk && path[0] != wantDistance || path[1] == 0) {
            LOGGER.warn("Sim floor: {} room(s) to blood (asked for {}), fairy {} the path", path[0], wantDistance,
                    path[1] == 1 ? "on" : "NOT on");
        }
        MapCode.Decoded decoded = new MapCode.Decoded(
                nameTable.toArray(new String[0]), cellRoom, cellDoor, cellRotation);
        return new Planned(decoded, MapCode.encodeDecoded(decoded), placedPuzzles, path[0], bigPlaced,
                pinnedOut.honouredPins(), pinnedOut.unusedPins(), pinnedOut.missed(), null);
    }

    /**
     * Builds exactly the floor the map editor drew. Placements are keyed by {@code gz * ROOM_GRID + gx} and anchored
     * at their top-left cell; a room that runs off the grid or over another is dropped and reported.
     *
     * @return how many rooms were placed, or -1 if there was nothing to build
     */
    public static int buildExplicit(Minecraft client, Map<Integer, String> placements) {
        Planned planned = planExplicit(placements);
        if (planned == null) return -1;
        int cut = unreachable(planned.decoded());
        if (cut > 0) {
            ModChat.send("Sim", ModChat.text("Not built: " + cut + " room(s) cannot be reached from the Entrance."));
            return -2;
        }
        ModChat.send("Sim", ModChat.text("Your map: "),
                ModChat.value(String.valueOf(planned.decoded().nameTable().length)),
                ModChat.text(" rooms, "), ModChat.value(String.valueOf(planned.bloodDistance())),
                ModChat.text(" doors"));
        SimWorld.open(client, planned.code(), c -> SimBuilder.build(c, planned.code()), "Building your map");
        return planned.decoded().nameTable().length;
    }

    /**
     * Lays out the drawn floor without touching the world - the editor's half of {@link #plan}.
     * {@code bloodDistance} carries the door count here, since a drawn floor has no generated blood path.
     */
    public static Planned planExplicit(Map<Integer, String> placements) { return planExplicit(placements, false); }

    /**
     * The same, optionally silent: the map designer re-plans on every placement and must not narrate each one.
     */
    public static Planned planExplicit(Map<Integer, String> placements, boolean quiet) {
        Map<String, RoomLibrary.Room> usable = usableRooms();
        if (placements == null || placements.isEmpty()) {
            if (!quiet) {
                ModChat.send("Sim", ModChat.text("Nothing placed on the map yet."));
            }
            return null;
        }
        int gridCells = DungeonLayout.GRID * DungeonLayout.GRID;
        int[] cellRoom = new int[gridCells];
        int[] cellDoor = new int[gridCells];
        int[] cellRotation = new int[gridCells];
        java.util.Arrays.fill(cellRoom, MapCode.NO_ROOM);
        List<String> nameTable = new ArrayList<>();

        Set<Long> filled = new java.util.HashSet<>();
        List<int[]> occupied = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        Set<Long> notches = new java.util.HashSet<>();
        int[] entrance = null;
        int[] blood = null;

        // Sorted so the same drawing builds the same floor.
        List<Integer> keys = new ArrayList<>(placements.keySet());
        java.util.Collections.sort(keys);
        for (int slot : keys) {
            String name = placements.get(slot);
            RoomLibrary.Room room = usable.get(name);
            if (room == null) {
                dropped.add(name + " (not captured)");
                continue;
            }
            int[] at = {slot % ROOM_GRID, slot / ROOM_GRID};
            int[] size = cellFootprint(room);
            List<int[]> cells = new ArrayList<>();
            boolean fits = true;
            for (int dx = 0; dx < size[0] && fits; dx++) {
                for (int dz = 0; dz < size[1] && fits; dz++) {
                    int[] c = {at[0] + dx, at[1] + dz};
                    if (c[0] >= ROOM_GRID || c[1] >= ROOM_GRID || filled.contains(key(c))) {
                        fits = false;
                    } else {
                        cells.add(c);
                    }
                }
            }
            if (!fits) {
                dropped.add(name + " (no room for its " + size[0] + "x" + size[1] + " footprint)");
                continue;
            }
            int id = nameTable.size();
            nameTable.add(name);
            for (int[] c : cells) {
                filled.add(key(c));
                occupied.add(c);
            }
            markRoomCells(cellRoom, cellRotation, cells, id, 0);
            int[] notch = RoomLShape.missingTilePasted(room, 0);
            if (notch != null) {
                notches.add(key(new int[]{at[0] + notch[0], at[1] + notch[1]}));
            }
            String type = typeOf(name);
            if (entrance == null && "ENTRANCE".equals(type)) {
                entrance = at;
            }
            if (blood == null && "BLOOD".equals(type)) {
                blood = at;
            }
        }
        if (nameTable.isEmpty()) {
            if (!quiet) {
                ModChat.send("Sim", ModChat.text("Nothing on the map could be placed."));
            }
            return null;
        }
        // No entrance drawn: the first placement stands in, so /start still has a door to open.
        if (entrance == null) {
            entrance = new int[]{keys.get(0) % ROOM_GRID, keys.get(0) / ROOM_GRID};
        }
        // An L's missing quarter keeps its box reserved but is solid wall: no door may open onto it.
        filled.removeAll(notches);
        occupied.removeIf(c -> notches.contains(key(c)));
        int doors = linkDoors(cellRoom, cellDoor, occupied, filled, entrance, blood, nameTable);

        for (String d : quiet ? List.<String>of() : dropped) {
            ModChat.send("Sim", ModChat.dim("skipped " + d));
        }
        MapCode.Decoded decoded = new MapCode.Decoded(
                nameTable.toArray(new String[0]), cellRoom, cellDoor, cellRotation);
        return new Planned(decoded, MapCode.encodeDecoded(decoded), 0, doors, 0, List.of(), List.of(), List.of(),
                null);
    }

    /** Every room that can actually be pasted - complete AND at the current footprint. */
    public static Map<String, RoomLibrary.Room> usableRooms() {
        Map<String, RoomLibrary.Room> usable = new HashMap<>();
        for (String name : RoomLibrary.names()) {
            RoomLibrary.Room r = RoomLibrary.get(name);
            if (r != null && r.usable()) {
                usable.put(name, r);
            }
        }
        return usable;
    }

    /** The database's shape for a room ("1x1", "1x2", "2x2", "L", ...), or null when it does not know it. */
    public static String shapeOf(String name) {
        var entry = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(name);
        return entry == null ? null : entry.shape;
    }

    /**
     * At most one yellow (CHAMPION) room on a floor, by trimming the candidate pool to one champion (a floor never
     * reuses a room name). A pinned champion is always the one kept.
     */
    private static Map<String, RoomLibrary.Room> capChampions(Map<String, RoomLibrary.Room> usable,
                                                              Map<Integer, String> pinned) {
        List<String> champions = new ArrayList<>();
        for (String name : usable.keySet()) {
            if ("CHAMPION".equalsIgnoreCase(typeOf(name))) {
                champions.add(name);
            }
        }
        if (champions.size() <= 1) return usable;
        String keep = null;
        if (pinned != null) {
            for (String name : champions) {
                if (pinned.containsValue(name)) {
                    keep = name;
                    break;
                }
            }
        }
        if (keep == null) {
            keep = champions.get(RNG.nextInt(champions.size()));
        }
        Map<String, RoomLibrary.Room> trimmed = new java.util.LinkedHashMap<>(usable);
        for (String name : champions) {
            if (!name.equals(keep)) {
                trimmed.remove(name);
            }
        }
        return trimmed;
    }

    /** The database's type for a room, or "NORMAL" when it does not know it. */
    public static String typeOf(String name) {
        var entry = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(name);
        return entry == null || entry.type == null ? "NORMAL" : entry.type;
    }

    /**
     * Puts a door in every gap between two different rooms that touch, unless it would close a loop (union-find
     * keyed on room id, so a 2x2's own cells never get doors). Everything else stays walled for the seal pass.
     * The only caller, {@link #planExplicit}, passes a grid with no doors yet.
     */
    private static int linkDoors(int[] cellRoom, int[] cellDoor, List<int[]> occupied, Set<Long> filled,
                                 int[] entrance, int[] blood, List<String> names) {
        Map<Integer, Integer> parent = new HashMap<>();
        List<int[]> edges = new ArrayList<>();   // {cellA, cellB, ax, az, bx, bz}
        for (int[] c : occupied) {
            for (int[] step : new int[][]{{1, 0}, {0, 1}}) {
                int[] n = {c[0] + step[0], c[1] + step[1]};
                if (!filled.contains(key(n))) continue;
                int a = gridCell(c);
                int bCell = gridCell(n);
                if (cellRoom[a] < 0 || cellRoom[bCell] < 0 || cellRoom[a] == cellRoom[bCell]) continue;
                edges.add(new int[]{a, bCell, c[0], c[1], n[0], n[1]});
            }
        }
        // The Entrance, Blood, a puzzle, a trap, a miniboss and a rare room have ONE door on Hypixel
        // (SimFloorLayout.isDeadEnd). Pass 0 joins every other room. Then each of these takes its first link to a NORMAL
        // neighbor (1), else to any other ordinary one (2). Last, the Entrance may open straight into one of them (3): a
        // drawing of only those two. One left without a door is walled in, which the editor and Play refuse.
        boolean[] deadEnd = new boolean[names.size()];
        for (int i = 0; i < deadEnd.length; i++) deadEnd[i] = SimFloorLayout.isDeadEnd(names.get(i), typeOf(names.get(i)));
        boolean[] full = new boolean[deadEnd.length];
        int doors = 0;
        for (int pass = 0; pass < 4; pass++) {
            for (int[] e : edges) {
                int ra = cellRoom[e[0]];
                int rb = cellRoom[e[1]];
                int deadEnds = (deadEnd[ra] ? 1 : 0) + (deadEnd[rb] ? 1 : 0);
                if (deadEnds != (pass == 0 ? 0 : pass == 3 ? 2 : 1) || full[ra] || full[rb]) continue;
                int[] ca = {e[2], e[3]};
                int[] cb = {e[4], e[5]};
                boolean fromEntrance = same(ca, entrance) || same(cb, entrance);
                if (pass == 1 && !"NORMAL".equalsIgnoreCase(typeOf(names.get(deadEnd[ra] ? rb : ra)))
                        || pass == 3 && !fromEntrance) continue;
                // Already reachable from each other: a door here would be a second way in.
                if (find(parent, ra) == find(parent, rb)) continue;
                union(parent, ra, rb);
                full[ra] = deadEnd[ra];
                full[rb] = deadEnd[rb];
                boolean toBlood = blood != null && (same(ca, blood) || same(cb, blood));
                cellDoor[(e[0] + e[1]) / 2] = toBlood ? DungeonLayout.DOOR_BLOOD
                        : fromEntrance ? DungeonLayout.DOOR_ENTRANCE
                        : DungeonLayout.DOOR_NORMAL;
                doors++;
            }
        }
        return doors;
    }

    /** Rooms with no way over the door array from the Entrance (the first room when none is drawn); 0 = all joined. */
    public static int unreachable(MapCode.Decoded d) {
        int n = d.nameTable().length;
        int[] up = new int[n];
        int root = 0;
        for (int i = 0; i < n; i++) {
            up[i] = i;
            if ("ENTRANCE".equalsIgnoreCase(typeOf(d.nameTable()[i]))) root = i;
        }
        int g = DungeonLayout.GRID;
        int[] room = d.cellRoom();
        for (int i = 0; i < room.length; i++) {
            if (room[i] < 0) continue;
            for (int off : new int[]{1, g}) {
                int k = i + 2 * off;
                if (k >= room.length || room[k] < 0 || off == 1 && k / g != i / g
                        || d.cellDoor()[i + off] == DungeonLayout.DOOR_NONE) continue;
                int x = room[i];
                int y = room[k];
                while (up[x] != x) x = up[x];
                while (up[y] != y) y = up[y];
                up[x] = y;
            }
        }
        int r = root;
        while (up[r] != r) r = up[r];
        int cut = 0;
        for (int i = 0; i < n; i++) {
            int x = i;
            while (up[x] != x) x = up[x];
            if (x != r) cut++;
        }
        return cut;
    }

    /** Doors cut into room {@code room}'s sides on a drawn plan, or -1 when it touches no other room yet. */
    public static int doorsOf(MapCode.Decoded d, int room) {
        int g = DungeonLayout.GRID;
        int doors = 0;
        boolean touches = false;
        for (int i = 0; i < d.cellRoom().length; i++) {
            if (d.cellRoom()[i] != room) continue;
            for (int off : new int[]{1, -1, g, -g}) {
                int j = i + off;
                int k = i + 2 * off;
                if (j < 0 || k < 0 || k >= d.cellRoom().length) continue;
                if (d.cellDoor()[j] != DungeonLayout.DOOR_NONE) doors++;
                if (d.cellRoom()[k] >= 0 && d.cellRoom()[k] != room) touches = true;
            }
        }
        return touches ? doors : -1;
    }

    private static int find(Map<Integer, Integer> parent, int room) {
        int root = room;
        while (parent.getOrDefault(root, root) != root) {
            root = parent.get(root);
        }
        // Path compression, so a long chain of rooms does not make every later lookup walk it again.
        int walk = room;
        while (parent.getOrDefault(walk, walk) != walk) {
            int next = parent.get(walk);
            parent.put(walk, root);
            walk = next;
        }
        return root;
    }

    private static void union(Map<Integer, Integer> parent, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra != rb) {
            parent.put(ra, rb);
        }
    }


    /**
     * How many grid cells a captured room covers, as {width, height}. Read from the capture, not the database's
     * shape string, because the capture is what gets pasted.
     */
    private static int[] cellFootprint(RoomLibrary.Room r) {
        return r == null ? new int[]{1, 1} : new int[]{tilesAcross(r.sizeX), tilesAcross(r.sizeZ)};
    }

    /**
     * Room cells spanned by a captured dimension: the inverse of {@link RoomLibrary#footprint},
     * {@code size = tiles * 32 + 1}, so {@code tiles = (size - 1) / 32}.
     */
    private static int tilesAcross(int size) { return Math.max(1, (size - 1) / (RoomLibrary.TILE + 1)); }

    /**
     * Marks every cell a room covers, including the connector cells between its own tiles (as a live capture does).
     * {@code SimBuilder} flood-fills one cell at a time, so unmarked connectors would split a room into one paste
     * per tile. Connectors between different rooms stay unmarked: that is where doors go.
     */
    private static void markRoomCells(int[] cellRoom, int[] cellRotation, List<int[]> cells, int id,
                                      int rotation) {
        // The whole grid box the tiles span: every tile cell plus every connector, including a 2x2's center
        // (reached by no edge midpoint). Only an L is no rectangle: its tiles and the two connectors between them.
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int[] c : cells) {
            minX = Math.min(minX, c[0]);
            minZ = Math.min(minZ, c[1]);
            maxX = Math.max(maxX, c[0]);
            maxZ = Math.max(maxZ, c[1]);
        }
        for (int gz = minZ * 2; gz <= maxZ * 2; gz++) {
            for (int gx = minX * 2; gx <= maxX * 2; gx++) {
                if (cells.size() == 3 && minX != maxX && minZ != maxZ && !between(cells, gx, gz)) {
                    continue;
                }
                int cell = gz * DungeonLayout.GRID + gx;
                cellRoom[cell] = id;
                cellRotation[cell] = rotation;
            }
        }
    }

    /** Whether every room cell the grid cell lies on or between is one of {@code cells}. */
    private static boolean between(List<int[]> cells, int gx, int gz) {
        for (int x = gx / 2; x <= (gx + 1) / 2; x++) {
            for (int z = gz / 2; z <= (gz + 1) / 2; z++) {
                int fx = x;
                int fz = z;
                if (cells.stream().noneMatch(c -> c[0] == fx && c[1] == fz)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Room cell to the 11x11 grid index - rooms live on even coordinates. */
    private static int gridCell(int[] c) { return (c[1] * 2) * DungeonLayout.GRID + (c[0] * 2); }

    private static long key(int[] c) { return ((long) c[0] << 32) ^ (c[1] & 0xffffffffL); }

    private static boolean same(int[] a, int[] b) { return a[0] == b[0] && a[1] == b[1]; }
}
