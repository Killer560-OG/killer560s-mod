package com.killer560.hub.livemap;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * A read-only view of every room the live map knows, for features outside this package that need to choose between
 * rooms (Auto Secret). Nothing here computes anything the map does not already: the unfound count is the map's own
 * "found/total" label ({@link MapPainter#secretsText}) read as a number, the state is the map's own
 * {@link MapPainter#visibleState} (which is also how the sim paints a room), and the players are the map's markers.
 * One room, one answer - CLAUDE.md "One room must not have two answers".
 *
 * <p>Client thread only. Room indices are {@link DungeonLayout} room ids of a layout captured in the same tick.
 */
public final class RoomStatus {

    private RoomStatus() {
    }

    /**
     * @param room      the {@link DungeonLayout} room id
     * @param name      the room database name, or "Unknown"
     * @param type      the database type (PUZZLE, TRAP, BLOOD, ENTRANCE, FAIRY, NORMAL, ...), upper case, or ""
     * @param secrets   the room's secret total from the room database
     * @param unfound   secrets not yet found, as the map's label counts them (never below 0)
     * @param cleared   the map shows the room cleared (white or green check)
     * @param failed    the map shows the room failed (a failed puzzle)
     * @param mainTile  the room's top-left tile cell
     * @param tiles     every tile cell of the room
     * @param cells     every cell of the room, connectors included
     */
    public record Room(int room, String name, String type, int secrets, int unfound, boolean cleared, boolean failed,
                       int mainTile, int[] tiles, int[] cells) {
        public boolean isType(String t) {
            return type.equalsIgnoreCase(t);
        }
    }

    /** Testkit only (docs/TESTING-HOOKS.md): a room of this name reads as not identified yet until set back to null. */
    public static volatile String hiddenForTest;

    /** Every room the live map has grouped, identified or not. */
    public static List<Room> rooms() {
        List<Room> out = new ArrayList<>();
        List<LiveMapFeature.RoomGroup> groups = LiveMapFeature.groupsView();
        for (int gid = 0; gid < groups.size(); gid++) {
            out.add(of(gid, groups.get(gid)));
        }
        return out;
    }

    /** The first room of this name (as {@link #rooms()} names it), or null; builds only that one. */
    public static Room room(String name) {
        List<LiveMapFeature.RoomGroup> groups = LiveMapFeature.groupsView();
        for (int gid = 0; gid < groups.size(); gid++) {
            LiveMapFeature.RoomGroup g = groups.get(gid);
            if ((hidden(g) ? "Unknown" : nameOf(g)).equals(name)) {
                return of(gid, g);
            }
        }
        return null;
    }

    private static String nameOf(LiveMapFeature.RoomGroup g) {
        return g.entry != null && g.entry.name != null ? g.entry.name : "Unknown";
    }

    private static boolean hidden(LiveMapFeature.RoomGroup g) {
        return hiddenForTest != null && hiddenForTest.equals(nameOf(g));
    }

    private static Room of(int gid, LiveMapFeature.RoomGroup g) {
        boolean hidden = hidden(g);
        String name = hidden ? "Unknown" : nameOf(g);
        String type = hidden || g.entry == null || g.entry.type == null ? "" : g.entry.type.toUpperCase(java.util.Locale.ROOT);
        int secrets = hidden || g.entry == null ? 0 : g.entry.secrets;
        int state = MapPainter.visibleState(g);
        int found = g.entry != null && secrets > 0 ? MapPainter.foundSecretsCount(g) : 0;
        // The arrays are the group's own, shared: no caller writes to them (they only iterate), and a new group is
        // built whenever the layout changes, so copying them on every call bought nothing.
        int[] count = countFor(type, secrets, found);
        return new Room(gid, name, type, count[0], count[1],
                state == DungeonMapScanner.STATE_GREEN || state == DungeonMapScanner.STATE_CLEARED,
                state == DungeonMapScanner.STATE_FAILED, g.mainIdx, g.tiles, g.cells);
    }

    /**
     * {secrets, unfound} as the planners count a room (killer560, 12-04: "only count it as a 1 secret room for both styles of
     * trap"): a trap room is one secret whatever its chest count, done once any of them is found, so Autopilot never stays or
     * comes back for the others.
     */
    public static int[] countFor(String type, int secrets, int found) {
        if ("TRAP".equalsIgnoreCase(type) && secrets > 0) {
            return new int[]{1, found > 0 ? 0 : 1};
        }
        return new int[]{secrets, Math.max(0, secrets - found)};
    }

    /** True when a teammate (not him) stands in any of these cells - the map's own player markers. */
    /** The map grid cell ({@code col + row * GRID}) a world spot is in. */
    public static int cellOf(double x, double z) {
        // LiveMapFeature.gridCellFor's math without its two allocations (called every tick per teammate)
        int cx = Math.max(0, Math.min(10, (int) Math.round((x - 0.5 - LiveMapFeature.START_X) / 32.0) * 2));
        int cz = Math.max(0, Math.min(10, (int) Math.round((z - 0.5 - LiveMapFeature.START_Z) / 32.0) * 2));
        return cx + cz * LiveMapFeature.GRID;
    }

    /** Every other player on the map (teammates with or without the mod): name and grid cell. The map's per-tick cache. */
    public static void forEachTeammate(java.util.function.ObjIntConsumer<String> out) {
        Minecraft client = Minecraft.getInstance();
        // No party list and no other player loaded: the list would hold only him, so it is not built (~1.2 KB a tick).
        if (client.level == null || client.level.players().size() <= 1
                && !com.killer560.hub.leapmenu.PartyTracker.hasTeammates()) {
            return;
        }
        java.util.List<InteractiveMapFeature.MapPlayer> players = InteractiveMapFeature.playersCached(client);
        for (int i = 0; i < players.size(); i++) {   // indexed: no iterator
            InteractiveMapFeature.MapPlayer p = players.get(i);
            if (!p.self()) {
                out.accept(p.name(), cellOf(p.worldX(), p.worldZ()));
            }
        }
    }

    /** Every living player over the room grid, you included and first: name and the main tile of the room they are in. */
    public static void forEachInRoom(java.util.function.ObjIntConsumer<String> out) {
        for (InteractiveMapFeature.MapPlayer p : InteractiveMapFeature.playersCached(Minecraft.getInstance())) {
            LiveMapFeature.RoomGroup room = LiveMapFeature.insideGridFootprint(p.worldX(), p.worldZ())
                    ? LiveMapFeature.groupAt(cellOf(p.worldX(), p.worldZ())) : null;
            if (room != null) {
                out.accept(p.name(), room.mainIdx);
            }
        }
    }

    /** Whether the map shows the room over this cell as opened and still to do: no check mark and not failed. */
    public static boolean isRoomOpen(int cell) {
        LiveMapFeature.RoomGroup room = LiveMapFeature.groupAt(cell);
        return room != null && MapPainter.visibleState(room) == DungeonMapScanner.STATE_DISCOVERED;
    }

    /** Whether the map shows the room over this cell cleared (a white or green check mark on any of its tiles). */
    public static boolean isRoomDone(int cell) {
        LiveMapFeature.RoomGroup room = LiveMapFeature.groupAt(cell);
        int state = room == null ? -1 : MapPainter.visibleState(room);
        return state == DungeonMapScanner.STATE_CLEARED || state == DungeonMapScanner.STATE_GREEN;
    }

    public static boolean teammateInside(int[] cells) {
        Minecraft client = Minecraft.getInstance();
        for (InteractiveMapFeature.MapPlayer p : InteractiveMapFeature.playersCached(client)) {
            if (p.self()) {
                continue;
            }
            int[] cell = LiveMapFeature.gridCellFor(new Vec3(p.worldX(), 70, p.worldZ()));
            int idx = cell[0] + cell[1] * LiveMapFeature.GRID;
            for (int c : cells) {
                if (c == idx) {
                    return true;
                }
            }
        }
        return false;
    }
}
