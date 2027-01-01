package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.runsummary.RunHistoryStore;
import com.killer560.hub.runsummary.RunRecord;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import net.minecraft.client.Minecraft;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * "Load a Previous Run", read out of the run history this mod already keeps ({@link RunRecord}'s {@code MapSnapshot}),
 * not a second store. A room's DATABASE rotation as the live map read it is turned into the PASTE rotation by
 * {@link #pasteRotations} (taking off the capture's own turn, {@link RoomCaptureRotation}); a run saved without one
 * takes the turn whose measured doorways ({@link RoomDoors}) meet the run's doors, and that check also overrules a
 * recorded rotation that cannot fit this capture.
 */
public final class SimRunHistory {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    private SimRunHistory() {
    }

    /** Label to the run it came from, rebuilt on each listing so it cannot go stale. */
    private static final Map<String, RunRecord> BY_LABEL = new LinkedHashMap<>();

    /** Runs that can actually be rebuilt (those with a map snapshot), newest first. */
    public static synchronized List<RunRecord> runs() {
        // The store's own copy: a forced re-read could miss a just-finished run's async save.
        List<RunRecord> runs = new ArrayList<>();
        for (RunRecord run : RunHistoryStore.runs()) {
            if (run.map() != null && !run.map().isEmpty()) {
                runs.add(run);
            }
        }
        // Newest first: the run he most likely wants to redo is the one he just did.
        runs.sort(Comparator.comparingLong(SimRunHistory::when).reversed());
        return runs;
    }

    /** The runs sorted the way the menu asks, filtered to one floor key ("All" for every floor). */
    public static List<RunRecord> runs(SimMenuPrefs.RunSort sort, String floor) {
        List<RunRecord> out = new ArrayList<>();
        for (RunRecord r : runs()) {
            if (floor == null || "All".equals(floor) || floor.equals(RunHistoryStore.floorKey(r))) {
                out.add(r);
            }
        }
        Comparator<RunRecord> newest = Comparator.comparingLong(SimRunHistory::when).reversed();
        Comparator<RunRecord> order = switch (sort) {
            case NEWEST -> newest;
            case OLDEST -> Comparator.comparingLong(SimRunHistory::when);
            // Unknown scores and times last, whichever way.
            case SCORE -> Comparator.<RunRecord>comparingInt(r -> r.effectiveScore() < 0 ? Integer.MIN_VALUE
                    : r.effectiveScore()).reversed().thenComparing(newest);
            case FASTEST -> Comparator.<RunRecord>comparingLong(r -> r.totalMs() > 0 ? r.totalMs() : Long.MAX_VALUE)
                    .thenComparing(newest);
            case FLOOR -> Comparator.comparing(SimRunHistory::floorOrder).thenComparing(newest);
        };
        out.sort(order);
        return out;
    }

    /** Every floor key that has a run, in floor order, after "All". */
    public static List<String> floors() {
        List<String> out = new ArrayList<>();
        out.add("All");
        List<RunRecord> sorted = new ArrayList<>(runs());
        sorted.sort(Comparator.comparing(SimRunHistory::floorOrder));
        for (RunRecord r : sorted) {
            String key = RunHistoryStore.floorKey(r);
            if (!out.contains(key)) {
                out.add(key);
            }
        }
        return out;
    }

    private static long when(RunRecord r) { return r.endedAtMs() > 0 ? r.endedAtMs() : r.startedAtMs(); }

    /** "E" first, then F1..F7, then M1..M7, anything else last. */
    private static String floorOrder(RunRecord r) {
        String f = r.floor() == null ? "" : r.floor().toUpperCase(Locale.ROOT);
        if (f.equals("E")) return "0";
        if (f.startsWith("F")) return "1" + f;
        return f.startsWith("M") ? "2" + f : "9" + f;
    }

    /** The old label list (one line per run, newest first). Kept for anything that still picks by label. */
    public static synchronized List<String> savedRuns() {
        BY_LABEL.clear();
        List<String> labels = new ArrayList<>();
        for (RunRecord run : runs()) {
            String label = String.format(Locale.US, "%s  %s  score %d  %s",
                    run.floorLabel(), run.dateText(), run.effectiveScore(), run.hypixelTime());
            // Duplicate labels would make the picker ambiguous; the timestamp makes them unique.
            while (BY_LABEL.containsKey(label)) {
                label = label + " ";
            }
            BY_LABEL.put(label, run);
            labels.add(label);
        }
        return labels;
    }

    /** Rebuilds a listed run in the sim, by its {@link #savedRuns} label. */
    public static synchronized void load(Minecraft client, String label) { load(client, BY_LABEL.get(label)); }

    /** Rebuilds a run in the sim. */
    public static void load(Minecraft client, RunRecord run) {
        if (run == null || run.map() == null || run.map().isEmpty()) {
            ModChat.send("Sim", ModChat.text("That run has no map saved with it."));
            return;
        }
        String code = mapCodeFor(run);
        if (code == null) {
            ModChat.send("Sim", ModChat.text("Could not turn that run's map into a sim map."));
            return;
        }
        // A map code carries no floor number; the mimic and sidebar read the label. Master floors count as their F floor.
        SimState.setFloorLabel(run.floor() == null ? null : run.floor().replace('M', 'F'));
        SimWorld.open(client, code, c -> SimBuilder.build(c, code), "Rebuilding " + run.floorLabel());
    }

    /** The sim map code a run rebuilds as, or null. Public for the testkit. */
    public static String mapCodeFor(RunRecord run) { return run == null || run.map() == null ? null : toMapCode(run.map()); }

    /** Turns a run's map snapshot into a sim map code; room ids are per-run, so they are remapped onto a name table. */
    private static String toMapCode(RunRecord.MapSnapshot map) {
        int cells = DungeonLayout.GRID * DungeonLayout.GRID;
        int[] cellRoom = new int[cells];
        int[] cellDoor = new int[cells];
        int[] cellRotation = new int[cells];
        java.util.Arrays.fill(cellRoom, MapCode.NO_ROOM);
        int[] paste = pasteRotations(map);

        List<String> nameTable = new ArrayList<>();
        Map<Integer, Integer> idToIndex = new LinkedHashMap<>();
        for (int cell = 0; cell < cells; cell++) {
            int roomId = map.roomAt(cell);
            cellDoor[cell] = Math.min(DungeonLayout.DOOR_ENTRANCE, Math.max(0, map.doorAt(cell)));
            if (roomId < 0) continue;
            RunRecord.MapRoom room = map.room(roomId);
            if (room == null || room.name() == null || room.name().isBlank()) continue;
            Integer idx = idToIndex.get(roomId);
            if (idx == null) {
                nameTable.add(room.name());
                idx = nameTable.size() - 1;
                idToIndex.put(roomId, idx);
            }
            cellRoom[cell] = idx;
            cellRotation[cell] = roomId < paste.length ? paste[roomId] : 0;
        }
        if (nameTable.isEmpty()) return null;
        return MapCode.encodeDecoded(new MapCode.Decoded(
                nameTable.toArray(new String[0]), cellRoom, cellDoor, cellRotation));
    }

    /**
     * The paste rotation for every room id of {@code map}. Recorded: the run's database rotation less the capture's own
     * turn; while that turn is in doubt, another one that fits the run's doors strictly better. Not recorded: the turn whose
     * doorways back the most of the run's doors, among the turns whose footprint fits the room's cells.
     */
    static int[] pasteRotations(RunRecord.MapSnapshot map) {
        int[] out = new int[map.rooms().size()];
        for (int id = 0; id < out.length; id++) {
            RunRecord.MapRoom entry = map.room(id);
            out[id] = entry == null ? 0 : pasteRotation(map, id, entry);
        }
        return out;
    }

    private static int pasteRotation(RunRecord.MapSnapshot map, int id, RunRecord.MapRoom entry) {
        int grid = DungeonLayout.GRID;
        RoomLibrary.Room room = entry.name() == null ? null : RoomLibrary.get(entry.name());
        int recorded = -1;
        if (room != null && entry.rotation() >= 0) {
            recorded = Math.floorMod(entry.rotation() - RoomCaptureRotation.of(room), 360);
        }
        if (room == null || !room.usable()) return Math.max(0, recorded);
        // The room's tiles, in tile coordinates.
        Set<Long> tiles = new HashSet<>();
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int cell = 0; cell < grid * grid; cell++) {
            int gx = cell % grid;
            int gz = cell / grid;
            if (map.roomAt(cell) != id || gx % 2 != 0 || gz % 2 != 0) continue;
            tiles.add(key(gx / 2, gz / 2));
            minX = Math.min(minX, gx / 2);
            minZ = Math.min(minZ, gz / 2);
            maxX = Math.max(maxX, gx / 2);
            maxZ = Math.max(maxZ, gz / 2);
        }
        if (tiles.isEmpty()) return Math.max(0, recorded);
        int spanX = maxX - minX + 1;
        int spanZ = maxZ - minZ + 1;
        // The run's doors around this room: a door cell next to one of its tiles that is not inside it.
        Set<Integer> mapDoors = new HashSet<>();
        for (long t : tiles) {
            int tx = (int) (t >> 16);
            int tz = (int) (t & 0xFFFF);
            for (int side = 0; side < 4; side++) {
                int cx = tx * 2 + RoomDoors.DX[side];
                int cz = tz * 2 + RoomDoors.DZ[side];
                if (cx < 0 || cz < 0 || cx >= grid || cz >= grid) continue;
                int c = cz * grid + cx;
                if (map.roomAt(c) != id && map.doorAt(c) != 0) {
                    mapDoors.add(c);
                }
            }
        }
        RoomDoors.Mask base = RoomDoors.of(entry.name());
        int best = -1;
        int bestMissed = Integer.MAX_VALUE;
        int recordedMissed = Integer.MAX_VALUE;
        for (int rot = 0; rot < 360; rot += 90) {
            boolean quarter = rot == 90 || rot == 270;
            int tilesX = Math.max(1, (room.sizeX - 1) / (RoomLibrary.TILE + 1));
            int tilesZ = Math.max(1, (room.sizeZ - 1) / (RoomLibrary.TILE + 1));
            if ((quarter ? tilesZ : tilesX) != spanX || (quarter ? tilesX : tilesZ) != spanZ) {
                continue;   // this turn does not fit the room's cells
            }
            int missed = 0;
            if (base != null) {
                Set<Integer> doorways = new HashSet<>();
                for (int[] d : RoomDoors.doorCells(RoomDoors.rotate(base, rot), minX, minZ)) {
                    if (tiles.contains(key(d[0], d[1]))) {
                        doorways.add((d[1] * 2 + RoomDoors.DZ[d[2]]) * grid + d[0] * 2 + RoomDoors.DX[d[2]]);
                    }
                }
                for (int door : mapDoors) {
                    if (!doorways.contains(door)) {
                        missed++;
                    }
                }
            }
            if (rot == recorded) {
                // A door the capture shows no doorway for was shut on the capture's own run: no reason to turn the room.
                if (!RoomCaptureRotation.uncertainForRecording(room)) return recorded;
                recordedMissed = missed;
            }
            if (missed < bestMissed) {
                bestMissed = missed;
                best = rot;
            }
        }
        if (recorded >= 0 && (best < 0 || recordedMissed <= bestMissed)) return recorded;
        if (recorded >= 0) {
            LOGGER.warn("Sim replay: {} was recorded at rotation {} (paste {}), which leaves {} of its {} door(s) "
                            + "against a wall in this capture; using paste {} ({} missed) instead",
                    entry.name(), entry.rotation(), recorded,
                    recordedMissed == Integer.MAX_VALUE ? "all" : recordedMissed, mapDoors.size(), best, bestMissed);
        }
        return Math.max(0, best);
    }

    private static long key(int x, int z) { return ((long) x << 16) | (z & 0xFFFF); }
}
