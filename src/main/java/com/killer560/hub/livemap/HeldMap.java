package com.killer560.hub.livemap;

import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What the dungeon map in his hotbar shows, and nothing more, for the features that may only know what that map knows:
 * Wither Doors without Show All Doors, the Fairy door inference, and Predictive Rooms' "which tiles are already opened".
 * On Hypixel every answer is {@link DungeonMapScanner}'s reading of the map item; nothing here reads the world.
 *
 * <p><b>The sim</b> sends no map item, so a stand-in follows the real map's rules (measured, docs/SIM-MAP.md). Opened: the
 * Entrance, every room someone has stood in, and the rooms on both sides of a door that has opened (the gate as the run
 * starts, a wither or blood door), with nobody in them. An unopened room is one tile, the one beside the door to an opened
 * room. A door is shown once one of its rooms is opened: red for blood, black for a shut wither door and for the door into
 * an unentered Fairy room. {@link #emulated()} is false whenever the sim is not active.
 */
public final class HeldMap {

    public static final int STATE_OPENED = DungeonMapScanner.STATE_DISCOVERED;
    public static final int STATE_UNOPENED = DungeonMapScanner.STATE_UNOPENED;
    public static final int STATE_NOT_SHOWN = DungeonMapScanner.STATE_UNDISCOVERED;

    private static final int GRID = DungeonLayout.GRID;
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-livemap");

    /** Ticks from a door opening to the map drawing its rooms opened: Hypixel's median (2 to 9 measured), after its chat line. */
    private static final int DOOR_DRAW_TICKS = 5;

    /** Sim stand-in: the rooms (by layout room id) opened this floor. */
    private static final Set<Integer> SIM_OPENED = new HashSet<>();
    /** Sim stand-in: cells of doors that have opened -> the tick the map draws it. */
    private static final Map<Integer, Integer> SIM_DOORS_OPENED = new HashMap<>();
    private static final java.util.Set<Integer> SIM_FALLEN = new java.util.HashSet<>();
    /** The snapshot {@link #SIM_OPENED}'s room ids are numbered by. */
    private static DungeonLayout simNumberedBy;
    private static int simGeneration = Integer.MIN_VALUE;
    private static int simTick = Integer.MIN_VALUE;
    /** Bumped whenever {@link #SIM_OPENED} changes (the Dungeon Map's draw cache keys on it). */
    private static int simVersion = 0;

    private static boolean simAdd(int room) {
        if (SIM_OPENED.add(room)) {
            simVersion++;
            return true;
        }
        return false;
    }

    /** What the sim's stand-in answers can have changed since the last different value; refreshes it first. On Hypixel it never refreshes. */
    static int drawVersion() {
        if (emulated()) {
            simRefresh();
        }
        return simVersion;
    }

    /** Changes whenever any answer of this class can have: the map item's version, the sim stand-in's, and which of the two answers. */
    public static long answersVersion() {
        return DungeonMapScanner.version() * 1000003L + drawVersion() * 2L + (emulated() ? 1 : 0);
    }

    private HeldMap() {
    }

    /** Whether there is a map to read: the map item is calibrated, or the sim's stand-in is up. */
    public static boolean available() {
        return DungeonMapScanner.isCalibrated() || emulated();
    }

    /** The sim's stand-in is answering (sim active and no real map item read). */
    public static boolean emulated() {
        boolean sim = com.killer560.hub.dungeon.SimHooks.isActive();
        boolean calibrated = DungeonMapScanner.isCalibrated();
        // Not during a run's countdown: Hypixel hands the map over when the run starts, so before it features that may only
        // know what the map knows must cope with none (Predictive Rooms' pre-run peek). The sim answers as the server does.
        boolean preRun = com.killer560.hub.dungeon.SimHooks.runArmed() && !com.killer560.hub.dungeon.SimHooks.runStarted();
        boolean emulated = sim && !calibrated && !preRun;
        // Asked every frame: logged only when the source of the map's answers changes.
        int source = emulated ? 1 : calibrated ? 2 : 0;
        if (source != lastSource) {
            lastSource = source;
            LOGGER.info("[HeldMap] map answers now come from {} (sim={} mapCalibrated={} preRun={})",
                    source == 1 ? "the sim stand-in" : source == 2 ? "the map item" : "nothing (no map)", sim, calibrated,
                    preRun);
        }
        return emulated;
    }

    /** The answer source last logged (logging only): -1 none yet, 0 no map, 1 sim stand-in, 2 map item. */
    private static int lastSource = -1;

    /** A room tile's state as the map shows it: {@link #STATE_OPENED} or lower (green, cleared, failed count as opened), {@link #STATE_UNOPENED}, or {@link #STATE_NOT_SHOWN}. */
    public static int roomState(int tile) {
        if (tile < 0 || tile >= GRID * GRID) {
            return STATE_NOT_SHOWN;
        }
        if (emulated()) {
            return simRoomState(tile);
        }
        if (DungeonMapScanner.kindAt(tile) != DungeonMapScanner.KIND_ROOM) {
            return STATE_NOT_SHOWN;
        }
        return DungeonMapScanner.stateAt(tile);
    }

    public static boolean roomOpened(int tile) {
        return roomState(tile) < STATE_UNOPENED;
    }

    public static boolean roomShown(int tile) {
        return roomState(tile) != STATE_NOT_SHOWN;
    }

    /** A door cell as the map shows it: a {@link DungeonLayout} DOOR_* constant, DOOR_NONE when it shows none. */
    public static int doorType(int idx) {
        if (idx < 0 || idx >= GRID * GRID || !isDoorCell(idx)) {
            return DungeonLayout.DOOR_NONE;
        }
        if (emulated()) {
            return simDoorType(idx);
        }
        return DungeonLayout.typeOfDoorTile(DungeonMapScanner.doorTileAt(idx));
    }

    /** Whether the map joins the two tiles either side of connector cell {@code idx} into one room. */
    public static boolean joined(int idx) {
        if (idx < 0 || idx >= GRID * GRID || !isDoorCell(idx)) {
            return false;
        }
        if (emulated()) {
            DungeonLayout layout = DungeonLayout.current();
            int[] t = sides(idx);
            int a = layout.roomOfCell(t[0]);
            return a >= 0 && a == layout.roomOfCell(t[1]) && layout.roomOfCell(idx) == a && simOpened(a);
        }
        return DungeonMapScanner.kindAt(idx) == DungeonMapScanner.KIND_SEPARATOR;
    }

    /** An OPENED tile's room type as the map colors it ("FAIRY", "PUZZLE", ...), or null for a tile not opened (an unopened room is gray whatever it is). */
    public static String roomType(int tile) {
        if (!roomOpened(tile)) {
            return null;
        }
        if (emulated()) {
            DungeonLayout layout = DungeonLayout.current();
            RoomEntry e = layout.entry(layout.roomOfCell(tile));
            return e == null || e.type == null ? "NORMAL" : e.type.toUpperCase(Locale.ROOT);
        }
        String type = LiveMapFeature.mapColorType(tile);
        return type != null ? type : "NORMAL";
    }

    /** Room slots {across, down} of the floor being played; the whole 6x6 in the sim, which lays floors out anywhere. */
    public static int[] floorTiles() {
        return com.killer560.hub.dungeon.SimHooks.isActive() ? new int[]{6, 6} : LiveMapFeature.currentFloorRooms();
    }

    /** The two room tiles either side of door cell {@code idx}: {west, east} or {north, south}. */
    public static int[] sides(int idx) {
        int gx = idx % GRID;
        int gz = idx / GRID;
        if (gx % 2 == 1) {
            return new int[]{gz * GRID + gx - 1, gz * GRID + gx + 1};
        }
        return new int[]{(gz - 1) * GRID + gx, (gz + 1) * GRID + gx};
    }

    /** A connector cell: exactly one of its grid coordinates odd. */
    public static boolean isDoorCell(int idx) {
        int gx = idx % GRID;
        int gz = idx / GRID;
        return (gx % 2 == 1) != (gz % 2 == 1);
    }


    private static void simNewFloor() {
        int gen = LiveMapFeature.resetGeneration();
        if (gen != simGeneration) {
            LOGGER.info("[HeldMap] sim: new floor generation {} - forgetting {} opened room(s)", gen, SIM_OPENED.size());
            simGeneration = gen;
            SIM_OPENED.clear();
            SIM_DOORS_OPENED.clear();
            SIM_FALLEN.clear();
            simVersion++;
        }
    }

    /** Whether the sim has not opened the wither door at cell {@code idx} on this floor. */
    static boolean simDoorStands(int idx) {
        simNewFloor();
        return !SIM_FALLEN.contains(idx);
    }

    /** The sim opened the door this block is part of. Client thread. */
    public static void simDoorOpened(BlockPos block) {
        simNewFloor();
        int gx = Math.round((block.getX() - LiveMapFeature.START_X) / (float) LiveMapFeature.HALF_ROOM);
        int gz = Math.round((block.getZ() - LiveMapFeature.START_Z) / (float) LiveMapFeature.HALF_ROOM);
        if (gx >= 0 && gz >= 0 && gx < GRID && gz < GRID && isDoorCell(gz * GRID + gx)) {
            SIM_DOORS_OPENED.putIfAbsent(gz * GRID + gx, LiveMapFeature.tickCount() + DOOR_DRAW_TICKS);
            SIM_FALLEN.add(gz * GRID + gx);
        }
    }

    /** Opens the rooms of the doors whose time has come. The door into Fairy has no lock on Hypixel: only standing in Fairy opens it. */
    private static void simDrawDoors(DungeonLayout layout, int tick) {
        for (Iterator<Map.Entry<Integer, Integer>> it = SIM_DOORS_OPENED.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Integer, Integer> door = it.next();
            if (tick < door.getValue()) {
                continue;
            }
            it.remove();
            int[] s = sides(door.getKey());
            int a = layout.roomOfCell(s[0]);
            int b = layout.roomOfCell(s[1]);
            if (a < 0 || b < 0 || isFairy(layout, a) && !SIM_OPENED.contains(a) || isFairy(layout, b) && !SIM_OPENED.contains(b)) {
                continue;
            }
            if (simAdd(a) | simAdd(b)) {
                LOGGER.info("[HeldMap] sim: {} and {} opened by the door between them", layout.name(a), layout.name(b));
            }
        }
    }

    /** Rooms someone stands in become opened; ticked from whoever asks first each client tick. */
    private static void simRefresh() {
        int tick = LiveMapFeature.tickCount();
        simNewFloor();
        if (simFrozen || tick == simTick) {
            return;
        }
        simTick = tick;
        Minecraft client = Minecraft.getInstance();
        DungeonLayout layout = DungeonLayout.current();
        if (!layout.numbersLike(simNumberedBy)) {
            // A new snapshot numbers its rooms afresh: map the opened rooms over by their cells.
            layout.sameRooms(simNumberedBy, SIM_OPENED);
            simVersion++;
        }
        simNumberedBy = layout;
        for (int r = 0; r < layout.roomCount(); r++) {
            RoomEntry e = layout.entry(r);
            String n = layout.name(r);
            if ((e != null && "ENTRANCE".equalsIgnoreCase(e.type)) || "Entrance".equalsIgnoreCase(n)) {
                if (simAdd(r)) {
                    LOGGER.info("[HeldMap] sim: {} (room {}) opened as the Entrance", n, r);
                }
            }
        }
        if (client.player != null && layout.currentRoom() >= 0 && insideRoom(layout, layout.currentRoom(),
                client.player.getX(), client.player.getZ()) && simAdd(layout.currentRoom())) {
            LOGGER.info("[HeldMap] sim: {} opened (you at {}, {})", layout.name(layout.currentRoom()),
                    Math.round(client.player.getX()), Math.round(client.player.getZ()));
        }
        for (LiveMapReads.Mate m : LiveMapReads.teammates(client)) {
            int r = layout.roomAtWorld(m.x(), m.z());
            if (r >= 0 && insideRoom(layout, r, m.x(), m.z()) && simAdd(r)) {
                LOGGER.info("[HeldMap] sim: {} opened ({} at {}, {})", layout.name(r), m.name(), Math.round(m.x()),
                        Math.round(m.z()));
            }
        }
        simDrawDoors(layout, tick);
    }

    /** Inside the room's walls, not just in its doorway: a step into the gap does not open the room on Hypixel. */
    private static boolean insideRoom(DungeonLayout layout, int room, double x, double z) {
        for (int t : layout.tiles(room)) {
            BlockPos c = DungeonLayout.cellCenter(t);
            if (Math.abs(Math.floor(x) - c.getX()) <= 14 && Math.abs(Math.floor(z) - c.getZ()) <= 14) {
                return true;
            }
        }
        return false;
    }

    private static boolean simOpened(int room) {
        simRefresh();
        return room >= 0 && SIM_OPENED.contains(room);
    }

    static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static int simRoomState(int tile) {
        DungeonLayout layout = DungeonLayout.current();
        int r = layout.roomOfCell(tile);
        if (r < 0) {
            return STATE_NOT_SHOWN;
        }
        if (simOpened(r)) {
            return STATE_OPENED;
        }
        int gx = tile % GRID;
        int gz = tile / GRID;
        for (int[] d : DIRS) {
            int nx = gx + 2 * d[0];
            int nz = gz + 2 * d[1];
            if (nx < 0 || nz < 0 || nx >= GRID || nz >= GRID) {
                continue;
            }
            int other = layout.roomOfCell(nz * GRID + nx);
            if (other >= 0 && other != r && layout.isDoor((gz + d[1]) * GRID + gx + d[0]) && simOpened(other)) {
                return STATE_UNOPENED;
            }
        }
        return STATE_NOT_SHOWN;
    }

    private static int simDoorType(int idx) {
        DungeonLayout layout = DungeonLayout.current();
        if (!layout.isDoor(idx)) {
            return DungeonLayout.DOOR_NONE;
        }
        int[] s = sides(idx);
        int a = layout.roomOfCell(s[0]);
        int b = layout.roomOfCell(s[1]);
        boolean aOpen = simOpened(a);
        boolean bOpen = simOpened(b);
        if (!aOpen && !bOpen) {
            return DungeonLayout.DOOR_NONE;
        }
        int type = layout.doorType(idx);
        if (type == DungeonLayout.DOOR_BLOOD) {
            return type;
        }
        // An opened door is the color of its rooms on the map, and the Entrance's gate has no color of its own.
        boolean black = type == DungeonLayout.DOOR_WITHER
                || com.killer560.hub.dungeon.SimHooks.witherDoorTheoretical(idx) && isFairy(layout, aOpen ? b : a);
        return black && !(aOpen && bOpen) ? DungeonLayout.DOOR_WITHER : DungeonLayout.DOOR_NORMAL;
    }

    private static boolean isFairy(DungeonLayout layout, int room) {
        if (room < 0) {
            return false;
        }
        RoomEntry e = layout.entry(room);
        return (e != null && "FAIRY".equalsIgnoreCase(e.type)) || "Fairy".equalsIgnoreCase(layout.name(room));
    }

    private static boolean simFrozen;

    /** Test hook: the sim stand-in stops opening rooms, like a map item that has not refreshed. */
    public static void simFreeze(boolean frozen) {
        simFrozen = frozen;
    }

    /** Test hook: forget every opened room and door of the sim (a new run without rebuilding the floor). */
    public static void resetSimVisits() {
        SIM_OPENED.clear();
        SIM_DOORS_OPENED.clear();
        simVersion++;
        simTick = Integer.MIN_VALUE;
    }

    /** Test hook: the sim stand-in counts layout room {@code room} as opened. */
    public static void simVisit(int room) {
        simRefresh();
        simAdd(room);
    }

    /** Test hook: the sim stand-in's opened rooms, by layout room id. */
    public static int[] simVisitedRooms() {
        simRefresh();
        return SIM_OPENED.stream().mapToInt(Integer::intValue).sorted().toArray();
    }
}
