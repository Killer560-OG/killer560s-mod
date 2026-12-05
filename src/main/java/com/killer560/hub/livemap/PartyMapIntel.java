package com.killer560.hub.livemap;

import com.killer560.hub.partydata.PartyRoomIntel;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * Fills in cells THIS client has not scanned yet with rooms/doors {@link PartyRoomIntel} received from teammates (the relay
 * or another mod's socket via {@code com.killer560.hub.bridge}). Merged at most once per client tick (or on a grid reset),
 * from {@link DungeonLayout#capture()}; never from a per-frame render path.
 * <p>
 * <b>Local scans always win.</b> A cell {@link DungeonLayout} already has an answer for is skipped, and the moment a local
 * scan resolves a reported-only cell this class drops it ({@code localRoomKnown}/{@code localDoorKnown} in {@link #mergeIfNeeded}).
 * <p>
 * <b>Conflicting reports.</b> {@link PartyRoomIntel} keeps the newest report per cell; this class keeps the FIRST it accepts
 * for a still-unscanned cell, so two disagreeing teammates do not make the map flicker.
 * <p>
 * <b>Display only.</b> Nothing is written into {@link DungeonLayout}'s {@code roomOf}/{@code doorType}/{@code doorLocked}
 * arrays, which also drive the pathfinders and Auto Blood Rush: unverified network data must never steer automation.
 * {@link MapPainter} reads {@link #reportedRoomsView()}/{@link #reportedDoorsView()} for drawing only.
 * <p>
 * <b>Room identity.</b> A name is resolved against the same room database local scanning uses ({@link RoomDatabase#lookupByName});
 * one that does not resolve still gets a cell, drawn generic ({@link MapPainter#drawReportedRoom}). Nothing here throws on a bad name.
 * <p>
 * <b>Coordinates.</b> A room's wire {@code col}/{@code row} are indices into {@link DungeonLayout}'s 11x11 grid, snapped to
 * the nearest of the 6 even slots per axis ({@link #anchorRoomCell}); a door's is an exact index. Anything outside the grid is
 * ignored, whatever {@code PartyDataProtocol} validated, since it gets drawn on screen.
 */
final class PartyMapIntel {

    /** One teammate-reported room, anchored at a single 6x6 grid slot: the wire format carries one point per room, so a multi-tile room is one 16-unit box until this client's own scan takes over. */
    record ReportedRoom(int idx, String reportedName, RoomEntry entry, String reporter) {
        int col() {
            return idx % DungeonLayout.GRID;
        }

        int row() {
            return idx / DungeonLayout.GRID;
        }
    }

    record ReportedDoor(int idx, int type, String reporter) {
    }

    private static final Map<Integer, ReportedRoom> ROOMS = new HashMap<>();
    private static final Map<Integer, ReportedDoor> DOORS = new HashMap<>();
    private static int mergedTick = Integer.MIN_VALUE;
    private static int mergedGeneration = Integer.MIN_VALUE;

    private PartyMapIntel() {
    }

    /** Same lifecycle as the map's own grid reset (called from {@link LiveMapFeature#resetGrid}), so a stale {@link PartyRoomIntel} snapshot never outlives it. */
    static void reset() {
        if (!ROOMS.isEmpty() || !DOORS.isEmpty()) {
            LOGGER.info("[MapLayout] party reports cleared: {} room(s), {} door(s)", ROOMS.size(), DOORS.size());
        }
        LOGGED.clear();
        ROOMS.clear();
        DOORS.clear();
        mergedTick = Integer.MIN_VALUE;
        mergedGeneration = Integer.MIN_VALUE;
    }

    /** Direct reference, not a copy (as {@link LiveMapFeature#groupsView()}), so the render path allocates nothing. */
    static Collection<ReportedRoom> reportedRoomsView() {
        return ROOMS.values();
    }

    static Collection<ReportedDoor> reportedDoorsView() {
        return DOORS.values();
    }

    static ReportedRoom reportedRoomAt(int idx) {
        return ROOMS.get(idx);
    }

    /**
     * Merges {@link PartyRoomIntel}'s current snapshot in, at most once per {@code tick}; a {@code generation} change (a new
     * run) forces a clean re-merge first. Cheap: at most 128 rooms + 128 doors ({@link PartyRoomIntel}'s cap).
     *
     * @param localRoomKnown cell already belongs to a local {@code RoomGroup}
     * @param localDoorKnown cell's door type is already resolved locally (world scan or the held map)
     */
    static void mergeIfNeeded(int tick, int generation, IntPredicate localRoomKnown, IntPredicate localDoorKnown) {
        if (tick == mergedTick && generation == mergedGeneration) {
            return;
        }
        if (generation != mergedGeneration) {
            ROOMS.clear();
            DOORS.clear();
        }
        mergedTick = tick;
        mergedGeneration = generation;

        for (PartyRoomIntel.KnownRoom r : PartyRoomIntel.roomSnapshot().values()) {
            Integer idx = anchorRoomCell(r.col(), r.row());
            if (idx == null) {
                continue; // out of range for the 11x11 grid at all - ignore rather than guess
            }
            if (localRoomKnown.test(idx)) {
                ReportedRoom dropped = ROOMS.remove(idx); // local scan has settled this cell since
                if (dropped != null) {
                    LOGGER.info("[MapLayout] party report for {},{} ({}) dropped: the local scan has the cell now",
                            idx % DungeonLayout.GRID, idx / DungeonLayout.GRID, clip(dropped.reportedName()));
                }
                continue;
            }
            ReportedRoom existing = ROOMS.get(idx);
            if (existing == null) {
                ReportedRoom added = new ReportedRoom(idx, r.name(), resolveEntry(r.name()), r.reporter());
                ROOMS.put(idx, added);
                LOGGER.info("[MapLayout] party report accepted: room {} at {},{} from {} (database match={})",
                        clip(r.name()), idx % DungeonLayout.GRID, idx / DungeonLayout.GRID, clip(r.reporter()),
                        added.entry() != null);
            } else if (existing.entry() == null && java.util.Objects.equals(existing.reportedName(), r.name())) {
                // Same report as before (a different name is still ignored below), retried against the room database in case it finished downloading since.
                RoomEntry resolved = resolveEntry(r.name());
                if (resolved != null) {
                    LOGGER.info("[MapLayout] party report {} at {},{} now matches the room database",
                            clip(r.name()), idx % DungeonLayout.GRID, idx / DungeonLayout.GRID);
                    ROOMS.put(idx, new ReportedRoom(idx, existing.reportedName(), resolved, existing.reporter()));
                }
            } else if (!java.util.Objects.equals(existing.reportedName(), r.name()) && LOGGED.size() < 256
                    && LOGGED.add("room " + idx + " " + r.name())) {
                LOGGER.info("[MapLayout] party report conflict at {},{}: kept {} (first), ignored {} from {}",
                        idx % DungeonLayout.GRID, idx / DungeonLayout.GRID, clip(existing.reportedName()), clip(r.name()),
                        clip(r.reporter()));
            }
            // else: a different name reported for a cell we already have one for - keep the first (existing).
        }

        for (PartyRoomIntel.KnownDoor d : PartyRoomIntel.doorSnapshot().values()) {
            if (d.col() < 0 || d.col() >= DungeonLayout.GRID || d.row() < 0 || d.row() >= DungeonLayout.GRID) {
                continue;
            }
            int idx = d.row() * DungeonLayout.GRID + d.col();
            if (localDoorKnown.test(idx)) {
                if (DOORS.remove(idx) != null) {
                    LOGGER.info("[MapLayout] party door report at {},{} dropped: resolved locally", d.col(), d.row());
                }
                continue;
            }
            int type = doorTypeFromWire(d.type());
            if (type == DungeonLayout.DOOR_NONE) {
                if (LOGGED.size() < 256 && LOGGED.add("door " + idx + " none")) {
                    LOGGER.info("[MapLayout] party door report at {},{} ignored: unknown type {}", d.col(), d.row(),
                            clip(d.type()));
                }
                continue;
            }
            if (!DOORS.containsKey(idx)) {
                LOGGER.info("[MapLayout] party door report accepted: type {} at {},{} from {}", type, d.col(), d.row(),
                        clip(d.reporter()));
            }
            DOORS.computeIfAbsent(idx, k -> new ReportedDoor(idx, type, d.reporter()));
        }
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-livemap");

    /** Logging only: conflicts and ignored reports already logged this run. */
    private static final java.util.Set<String> LOGGED = new java.util.HashSet<>();

    /** Network text in a log line: bounded, and never null. */
    private static String clip(String s) {
        return s == null ? "null" : s.length() > 40 ? s.substring(0, 40) + "..." : s;
    }

    /** Snaps a wire (col,row) tile index to the nearest of the 6 even (room) slots per axis, or null if it is not inside the 11x11 grid. */
    private static Integer anchorRoomCell(int col, int row) {
        if (col < 0 || col >= DungeonLayout.GRID || row < 0 || row >= DungeonLayout.GRID) {
            return null;
        }
        return Math.round(row / 2f) * 2 * DungeonLayout.GRID + Math.round(col / 2f) * 2;
    }

    /** Test hook ({@link MapPainter#testReport}). */
    static void testPut(int idx, String name) {
        if (name == null) {
            ROOMS.remove(idx);
        } else {
            ROOMS.put(idx, new ReportedRoom(idx, name, resolveEntry(name), "test"));
        }
    }

    private static RoomEntry resolveEntry(String name) {
        try {
            return name == null || name.isBlank() ? null : RoomDatabase.lookupByName(name);
        } catch (RuntimeException e) {
            return null; // an unmapped/bad name draws generic (MapPainter.drawReportedRoom) - never crashes
        }
    }

    private static int doorTypeFromWire(String wire) {
        if (wire == null) {
            return DungeonLayout.DOOR_NONE;
        }
        return switch (wire) {
            case "normal" -> DungeonLayout.DOOR_NORMAL;
            case "wither" -> DungeonLayout.DOOR_WITHER;
            case "blood" -> DungeonLayout.DOOR_BLOOD;
            case "entrance" -> DungeonLayout.DOOR_ENTRANCE;
            default -> DungeonLayout.DOOR_NONE; // unknown/future wire value - never guess a type to draw
        };
    }
}
