package com.killer560.hub.livemap;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The one dungeon-map painter, shared by the {@link InteractiveMapScreen} and the {@link LiveMapHudElement} HUD.
 * <p>
 * Geometry follows {@code MapRenderer.renderRooms}/{@code drawRoomConnector}: a room is 16 units, the gap between rooms is
 * 4, and a connector starts at exactly {@code +roomSize} so it is flush with both rooms. The 11x11 grid is {@link #MAP_UNITS}
 * units square; everything works in those units, placed by an (origin, units-per-pixel) pair.
 * <p>
 * Room types come from Hypixel's {@code MapColor} ids (63/85 normal, 30 entrance, 66 puzzle, 62 trap, 74 miniboss, 82
 * fairy, 18 blood, 119 wither door). The colors come from the map theme ({@link MapThemes}). Unless the theme has a
 * normal door color, a plain door takes the color of its most interesting neighboring room ({@code connectorColor}).
 */
public final class MapPainter {

    /** 6 rooms of 16 units + 5 gaps of 4 units. */
    static final int MAP_UNITS = 116;

    /** Map units a run of {@code rooms} room slots covers: rooms of 16 with 4-unit gaps between them. */
    private static int roomsToUnits(int rooms) {
        return rooms * (ROOM_UNITS + GAP_UNITS) - GAP_UNITS;
    }

    /**
     * The part of the 6x6 room grid the map shows, in map units: {@code {startX, startZ, unitsX, unitsZ}}.
     *
     * <p><b>On Hypixel:</b> the floor's own grid from its north-west corner ({@link LiveMapFeature#floorRooms}), widened only by a room the
     * vanilla map ITEM shows outside it. The world scan or a teammate must not widen it: Floor 1's boss arena reads as two
     * ROOM tiles in slots (4..5, 5) and broke the fit of small floors ({@code LiveMapFeature.scan} no longer looks outside).
     *
     * <p><b>In the sim:</b> the whole floor is published at once ({@code LiveMapFeature.publishSimFloor}), so its measured
     * bounding box is used and a small floor fills the frame. A single room is published with the whole 6x6 as its extent,
     * so it draws at F7's cell size in its own slot.
     */
    static int[] gridExtent(java.util.List<LiveMapFeature.RoomGroup> groups) {
        int[] sim = LiveMapFeature.simRoomExtent();
        int x0;
        int z0;
        int x1;
        int z1;
        if (sim != null && com.killer560.hub.dungeon.SimHooks.isActive()) {
            x0 = sim[0];
            z0 = sim[1];
            x1 = sim[2];
            z1 = sim[3];
        } else {
            int[] rooms = LiveMapFeature.currentFloorRooms();
            x0 = 0;
            z0 = 0;
            x1 = rooms[0] - 1;
            z1 = rooms[1] - 1;
            if (DungeonMapScanner.isCalibrated()) {
                for (int idx = 0; idx < LiveMapFeature.GRID * LiveMapFeature.GRID; idx++) {
                    if (DungeonMapScanner.kindAt(idx) == DungeonMapScanner.KIND_ROOM) {
                        x1 = Math.max(x1, (idx % LiveMapFeature.GRID) / 2);
                        z1 = Math.max(z1, (idx / LiveMapFeature.GRID) / 2);
                    }
                }
            }
        }
        x1 = Math.min(x1, 5);
        z1 = Math.min(z1, 5);
        int step = ROOM_UNITS + GAP_UNITS;
        return new int[]{x0 * step, z0 * step, roomsToUnits(x1 - x0 + 1), roomsToUnits(z1 - z0 + 1)};
    }

    /** Whether grid cell {@code idx} (of the 11x11) lies inside the part of the map {@link #gridExtent} shows. */
    static boolean insideExtent(int[] extent, int idx) {
        int step = ROOM_UNITS + GAP_UNITS;
        int col = (idx % LiveMapFeature.GRID) / 2;
        int row = (idx / LiveMapFeature.GRID) / 2;
        int c0 = extent[0] / step;
        int r0 = extent[1] / step;
        int c1 = c0 + (extent[2] + GAP_UNITS) / step - 1;
        int r1 = r0 + (extent[3] + GAP_UNITS) / step - 1;
        return col >= c0 && col <= c1 && row >= r0 && row <= r1;
    }

    /** A teammate's report of a cell outside this floor's grid (an older boss-arena scan, see {@link #gridExtent}). Not drawn: it would land outside the fitted map. */
    private static boolean outsideFloor(int idx) {
        return !insideExtent(gridExtent(LiveMapFeature.groupsView()), idx);
    }

    /**
     * How to draw the floor's grid inside the fixed {@link #MAP_UNITS}-square outline: {@code {scale, offsetUnitsX, offsetUnitsY}}.
     * {@code scale} blows the shown part ({@link #gridExtent}) up until its long side fills the outline (1 on 6x6, about 1.5
     * on the Entrance); the offsets center the short side and shift a part not starting at slot 0 back to the corner.
     */
    static float[] floorFit(java.util.List<LiveMapFeature.RoomGroup> groups) {
        int[] e = gridExtent(groups);
        float scale = MAP_UNITS / (float) Math.max(e[2], e[3]);
        float inner = MAP_UNITS / scale;
        return new float[]{scale, (inner - e[2]) / 2f - e[0], (inner - e[3]) / 2f - e[1]};
    }

    static final int ROOM_UNITS = 16;
    static final int GAP_UNITS = 4;

    /**
     * On BOTH jars the Dungeon Map paints a cell only when the vanilla dungeon map item has data for it; our world scan and
     * the room database are ignored for DRAWING (they keep running: solvers, Secret Waypoints and room names need
     * {@code LiveMapFeature.currentRoomEntry()}). Only the cheat build's Funny Map ({@link LiveMapConfig#isFunnyMap()}) draws
     * the scanned floor, and the Interactive Map (cheat) always does ({@link #beginFullScan}).
     */
    private static boolean fullScan = false;

    /** The Interactive Map's render: everything the scan found, whatever Funny Map says. Render thread only.
     *  @return the previous value, for {@link #endFullScan} */
    static boolean beginFullScan() {
        boolean before = fullScan;
        fullScan = true;
        return before;
    }

    static void endFullScan(boolean before) {
        fullScan = before;
    }

    /** Whether the Interactive Map's full-scan render is in progress (render thread). */
    static boolean fullScanActive() {
        return fullScan;
    }

    private MapPainter() {
    }


    /** p3sim.net has no dungeon map item, so the world scan still drives what {@link #cellRevealed}/{@link #visibleState}
     *  allow there (as {@code SkyblockGate.isP3Sim} carves out). Package-visible so {@link LiveMapHudElement}
     *  reuses this server-IP test instead of a second copy. */
    /** The ServerData the cached answer was computed for; a different one recomputes. */
    private static net.minecraft.client.multiplayer.ServerData p3SimCachedFor;
    private static boolean p3SimCached;

    /**
     * Whether the current server is p3sim. Cached on the server object: the cell painter asks per cell (up to 121 times a
     * frame) and the answer changes only with the server.
     */
    static boolean onP3Sim() {
        net.minecraft.client.multiplayer.ServerData server =
                net.minecraft.client.Minecraft.getInstance().getCurrentServer();
        if (server != p3SimCachedFor) {
            p3SimCachedFor = server;
            p3SimCached = server != null && server.ip != null
                    && server.ip.toLowerCase(Locale.ROOT).contains("p3sim");
        }
        return p3SimCached;
    }

    /** Whether the map draws only what the dungeon map item shows (the default on both jars). */
    static boolean hideUnrevealed() {
        if (fullScan || LiveMapConfig.getInstance().isFunnyMap() || onP3Sim()) {
            return false;
        }
        // The sim is exempt while it has no map item, as p3sim is: a singleplayer sim has none, so the scanner is never
        // calibrated and the map would be blank. A sim that holds a dungeon map in slot 9 is read like Hypixel.
        return !com.killer560.hub.dungeon.SimHooks.isActive() || DungeonMapScanner.hasMapItem();
    }

    /** Test hook: whether the Dungeon Map is drawing only what the dungeon map item shows right now. */
    public static boolean mapItemOnly() {
        return hideUnrevealed();
    }

    /** Test hook: whether a dungeon map item has been read and calibrated. */
    public static boolean mapItemCalibrated() {
        return DungeonMapScanner.isCalibrated();
    }

    /** Test hook: the dungeon map item's calibration {startCornerX, startCornerZ, roomSize}, or null before it. */
    public static int[] mapCalibration() {
        return DungeonMapScanner.calibration();
    }

    /** Test hook: how many of the floor's rooms the Dungeon Map would draw right now. */
    public static int revealedRoomCount() {
        return (int) LiveMapFeature.groupsView().stream().filter(MapPainter::isRevealed).count();
    }

    /**
     * A room he has not been in yet, which Darken Unexplored darkens. On the map-item map that is a gray "?" room shown as
     * unopened; on Funny Map any room the map item does not show as opened, in its real color. With no map item (the sim,
     * p3sim) nothing is known to be unexplored.
     */
    static boolean unexplored(LiveMapFeature.RoomGroup group) {
        if (!DungeonMapScanner.isCalibrated() || isStandingRoom(group)) {
            return false;
        }
        return bestTileState(group) >= DungeonMapScanner.STATE_UNOPENED;
    }

    private static int bestTileState(LiveMapFeature.RoomGroup group) {
        int best = DungeonMapScanner.STATE_UNDISCOVERED;
        for (int tile : group.tiles) {
            best = Math.min(best, DungeonMapScanner.stateAt(tile));
        }
        return best;
    }

    /** @return whether this single cell may be painted at all. */
    private static boolean cellRevealed(int idx) {
        if (!hideUnrevealed()) {
            return true;
        }
        if (DungeonMapScanner.isCalibrated() && DungeonMapScanner.kindAt(idx) != DungeonMapScanner.KIND_NONE
                && DungeonMapScanner.stateAt(idx) != DungeonMapScanner.STATE_UNDISCOVERED) {
            return true;
        }
        int standing = standingTile();
        return standing >= 0 && LiveMapFeature.groupIdAt(idx) >= 0
                && LiveMapFeature.groupIdAt(idx) == LiveMapFeature.groupIdAt(standing);
    }

    /**
     * The room he is standing in is one he has opened, so its tiles (as the world scan groups them) are drawn opened from
     * the tick he is inside its walls; Hypixel redraws the map item on its own schedule, up to a few seconds late. The map
     * item still decides everything else.
     */
    private static int standingTick = Integer.MIN_VALUE;
    private static int standingGeneration = Integer.MIN_VALUE;
    private static int standingTileCached = -1;

    /** The room tile (grid index) he is standing inside the walls of, or -1. Worked out once a client tick. */
    static int standingTile() {
        int tick = LiveMapFeature.tickCount();
        int generation = LiveMapFeature.resetGeneration();
        if (tick != standingTick || generation != standingGeneration) {
            standingTick = tick;
            standingGeneration = generation;
            standingTileCached = computeStandingTile();
        }
        return standingTileCached;
    }

    private static int computeStandingTile() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            return -1;
        }
        int idx = LiveMapFeature.currentRoomIndex();
        if (idx < 0 || (idx % LiveMapFeature.GRID) % 2 != 0 || (idx / LiveMapFeature.GRID) % 2 != 0
                || LiveMapFeature.groupIdAt(idx) < 0) {
            return -1; // in a doorway gap, or on a tile the world scan has no room on
        }
        // Inside the walls, not in the doorway: a step into the gap does not open the room on Hypixel either.
        net.minecraft.core.BlockPos c = DungeonLayout.cellCenter(idx);
        if (Math.abs(Math.floor(client.player.getX()) - c.getX()) > 14
                || Math.abs(Math.floor(client.player.getZ()) - c.getZ()) > 14) {
            return -1;
        }
        return idx;
    }

    /** Whether {@code group} is the room he is standing in. */
    static boolean isStandingRoom(LiveMapFeature.RoomGroup group) {
        int standing = standingTile();
        if (standing >= 0) {
            for (int t : group.tiles) {
                if (t == standing) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Map state of a whole room: the most progressed of its tiles, the way the reference merges a {@code UniqueRoom}.
     *  {@code STATE_UNDISCOVERED} means "do not draw this room". */
    static int visibleState(LiveMapFeature.RoomGroup group) {
        if (group.entry == MapInference.BLOOD) {
            // No scan or map item has it yet: it stands for the shut room the map would show there.
            return hideUnrevealed() ? DungeonMapScanner.STATE_UNOPENED : DungeonMapScanner.STATE_DISCOVERED;
        }
        // The sim has no map item for the scanner to read, so a failed sim puzzle could never turn its room
        // red the way a failed real one does. The sim says so directly instead - see SimRoomState. Checked
        // first because it is an answer about THIS room, not a fallback for a missing map.
        if (com.killer560.hub.dungeon.SimHooks.isActive() && group.entry != null) {
            int simState = com.killer560.hub.dungeon.SimHooks.roomState(group.entry.name);
            if (simState >= 0) {
                return simState;
            }
        }
        if (!DungeonMapScanner.isCalibrated() && !com.killer560.hub.dungeon.PuzzleDone.marked(group.mainIdx)) {
            // Before the map item exists (start of a run, boss, p3sim): the legit map has nothing to show.
            return hideUnrevealed() ? DungeonMapScanner.STATE_UNDISCOVERED : DungeonMapScanner.STATE_DISCOVERED;
        }
        int best = bestTileState(group);
        if (best >= DungeonMapScanner.STATE_UNOPENED && isStandingRoom(group)) {
            return DungeonMapScanner.STATE_DISCOVERED; // he is inside it: opened, whether or not the map item says so yet
        }
        // A world-scanned tile (grid[] != UNKNOWN) proves the room is open even while the map item still shows a stale "?";
        // the legit build never takes this branch (hideUnrevealed()).
        if (!hideUnrevealed() && best >= DungeonMapScanner.STATE_UNOPENED) {
            for (int t : group.tiles) {
                if (LiveMapFeature.isWorldScanned(t)) {
                    return DungeonMapScanner.STATE_DISCOVERED;
                }
            }
        }
        return best;
    }

    static boolean isRevealed(LiveMapFeature.RoomGroup group) {
        return visibleState(group) != DungeonMapScanner.STATE_UNDISCOVERED;
    }

    /**
     * The state a room's MARK and name color are drawn from. Same as {@link #visibleState} except on a map that draws the
     * scanned floor (Funny Map, the Interactive Map), where {@code visibleState} promotes every scanned room to "discovered".
     * A scanned room the map item still shows unopened (or not at all) keeps Hypixel's "?"; entered stays unmarked and
     * cleared keeps its check. The room's fill is unchanged (Funny Map rooms keep their own color).
     */
    static int markState(LiveMapFeature.RoomGroup group) {
        int state = visibleState(group);
        return state == DungeonMapScanner.STATE_DISCOVERED && !hideUnrevealed() && unexplored(group)
                ? DungeonMapScanner.STATE_UNOPENED : state;
    }

    /** On the legit map a room the game only shows as a gray "unopened" block must not carry its name, secret count or real type. */
    static boolean identityRevealed(LiveMapFeature.RoomGroup group) {
        int state = visibleState(group);
        return state != DungeonMapScanner.STATE_UNDISCOVERED
                && (!hideUnrevealed() || state != DungeonMapScanner.STATE_UNOPENED);
    }

    /** Unit offset of grid index {@code g} (even = room, odd = gap). */
    static int cellPos(int g) {
        return (g / 2) * (ROOM_UNITS + GAP_UNITS) + (g % 2 == 1 ? ROOM_UNITS : 0);
    }

    static int cellSize(int g) {
        return g % 2 == 0 ? ROOM_UNITS : GAP_UNITS;
    }

    /**
     * Where a room's text goes, in map units: {@code {centreX, centreZ, boxW, boxH}} for a room made of these room tiles
     * (grid indices, even cells). A room that fills its bounding rectangle is labeled on it; any other shape (the L) on its
     * longest straight run of tiles, a row before a column ({@code textPlacement}). Drawing only.
     */
    static float[] labelBox(int[] tiles) {
        int g = LiveMapFeature.GRID;
        int mnX = Integer.MAX_VALUE;
        int mxX = Integer.MIN_VALUE;
        int mnZ = Integer.MAX_VALUE;
        int mxZ = Integer.MIN_VALUE;
        java.util.Set<Integer> set = new java.util.HashSet<>();
        for (int t : tiles) {
            set.add(t);
            mnX = Math.min(mnX, t % g);
            mxX = Math.max(mxX, t % g);
            mnZ = Math.min(mnZ, t / g);
            mxZ = Math.max(mxZ, t / g);
        }
        if (set.isEmpty()) {
            return new float[]{0, 0, ROOM_UNITS, ROOM_UNITS};
        }
        int cols = (mxX - mnX) / 2 + 1;
        int rows = (mxZ - mnZ) / 2 + 1;
        int x0 = mnX;
        int x1 = mxX;
        int z0 = mnZ;
        int z1 = mxZ;
        if (set.size() != cols * rows) {
            // Not a rectangle: the longest run along a row, else along a column; the first in grid order on a tie.
            int[] sorted = set.stream().mapToInt(Integer::intValue).sorted().toArray();
            int bestLen = 0;
            for (boolean column : new boolean[]{false, true}) {
                for (int t : sorted) {
                    int tx = t % g;
                    int tz = t / g;
                    int start = column ? tz : tx;
                    if (start < 2 || !set.contains(t - (column ? 2 * g : 2))) {
                        int end = start;
                        while (end + 2 < g && set.contains(column ? (end + 2) * g + tx : tz * g + end + 2)) {
                            end += 2;
                        }
                        int len = (end - start) / 2 + 1;
                        if (len > bestLen) {
                            bestLen = len;
                            x0 = tx;
                            z0 = tz;
                            x1 = column ? tx : end;
                            z1 = column ? end : tz;
                        }
                    }
                }
            }
        }
        float left = cellPos(x0);
        float right = cellPos(x1) + ROOM_UNITS;
        float top = cellPos(z0);
        float bottom = cellPos(z1) + ROOM_UNITS;
        return new float[]{(left + right) / 2f, (top + bottom) / 2f, right - left, bottom - top};
    }

    /** Map-unit position of a world coordinate (tile centers land on tile centers). */
    static double worldToUnits(double world) {
        return (world - LiveMapFeature.START_X) * 0.625 + 8;
    }

    /** World x (or z) of a point given in map units: {@link #worldToUnits} backward. */
    static double unitsToWorld(double units) {
        return (units - 8) / 0.625 + LiveMapFeature.START_X;
    }

    /** @return the grid index under a point given in map units, or -1. */
    static int unitToGrid(double u) {
        if (u < 0) {
            return -1;
        }
        int k = (int) Math.floor(u / (ROOM_UNITS + GAP_UNITS));
        double r = u - k * (double) (ROOM_UNITS + GAP_UNITS);
        int g = r < ROOM_UNITS ? 2 * k : 2 * k + 1;
        return g > 10 ? -1 : g;
    }

    static int px(float origin, double units, float ppu) {
        return Math.round(origin + (float) units * ppu);
    }

    static int multiply(int argb, float f) {
        int a = (argb >>> 24) & 0xFF;
        int r = Math.min(255, Math.round(((argb >> 16) & 0xFF) * f));
        int g = Math.min(255, Math.round(((argb >> 8) & 0xFF) * f));
        int b = Math.min(255, Math.round((argb & 0xFF) * f));
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /**
     * The gray a room or door the map item shows as unopened is drawn in (the "?" rooms and the door into one): the
     * Unopened color of {@code RoomTile.getColor}/{@code DoorTile.getColor} (65, 65, 65), then Darken Unexplored (default 0).
     */
    public static int unopenedFill(LiveMapConfig cfg) {
        return multiply(cfg.getColorUnopened(), 1f - cfg.getDarkenUnopened());
    }

    /**
     * A room (or door) drawn in its own color although he has not opened it yet - every such room on Funny Map, and the
     * Blood Room behind its blood door. The cheater map draws these {@code color.darker.darker}
     * ({@code MapRenderer.renderRooms}); Darken Unexplored darkens further from there, 0 by default.
     */
    static int unexploredFill(int argb, LiveMapConfig cfg) {
        if (cfg.noammStyle() && cfg.getDarkenUnopened() == 0f) {
            // That style's unexplored room is exactly half its color; a Darken Unexplored he set replaces the half.
            return (argb & 0xFF000000) | ((argb >> 1) & 0x7F7F7F);
        }
        if (cfg.isFunnyMap()) {
            // On Funny Map an unopened room keeps its own color (the map item hands over only when the run starts); only Darken Unexplored darkens it.
            return multiply(argb, 1f - cfg.getDarkenUnopened());
        }
        return multiply(awtDarker(awtDarker(argb)), 1f - cfg.getDarkenUnopened());
    }

    /** Something that draws a 1 px rectangle outline: {@code GuiRects.outline} or {@code GuiGraphicsExtractor.outline}. */
    @FunctionalInterface
    interface Outliner {
        void outline(int x, int y, int w, int h, int argb);
    }

    /**
     * The Wither Door Outline round a door drawn at {@code x0,y0..x1,y1}: Wither Door Outline Thickness rings of 1 px in
     * its color, the innermost on the door's own edge and each further one 1 px outside it. The defaults (2 rings, amber
     * 0xFFFFAA00) are the two outlines it was always drawn with, one on the edge and one just outside.
     */
    static void witherDoorOutline(Outliner out, int x0, int y0, int x1, int y1, LiveMapConfig cfg) {
        witherDoorOutline(out, x0, y0, x1, y1, cfg, cfg.drawnWitherDoorOutlineColor());
    }

    static void witherDoorOutline(Outliner out, int x0, int y0, int x1, int y1, LiveMapConfig cfg, int color) {
        for (int ring = cfg.getWitherDoorOutlineThickness() - 1; ring >= 0; ring--) {
            out.outline(x0 - ring, y0 - ring, x1 - x0 + 2 * ring, y1 - y0 + 2 * ring, color);
        }
    }

    /** {@code java.awt.Color.darker()}: each channel times 0.7, truncated; alpha kept. */
    static int awtDarker(int argb) {
        int r = (int) (((argb >> 16) & 0xFF) * 0.7);
        int g = (int) (((argb >> 8) & 0xFF) * 0.7);
        int b = (int) ((argb & 0xFF) * 0.7);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    /** The reference {@code base.mix(roomInCol.withAlpha(255), roomInCol.alpha)}. */
    static int mix(int base, int overlay) {
        float t = ((overlay >>> 24) & 0xFF) / 255f;
        int r = Math.round(((base >> 16) & 0xFF) * (1 - t) + ((overlay >> 16) & 0xFF) * t);
        int g = Math.round(((base >> 8) & 0xFF) * (1 - t) + ((overlay >> 8) & 0xFF) * t);
        int b = Math.round((base & 0xFF) * (1 - t) + (overlay & 0xFF) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Database type where the room is identified, else the dungeon map item's own room byte. */
    static String roomType(LiveMapFeature.RoomGroup group) {
        if (!identityRevealed(group)) {
            return "UNKNOWN"; // legit map: unopened means unopened, type included
        }
        if (group.entry != null && group.entry.type != null) {
            return group.entry.type.toUpperCase(Locale.ROOT);
        }
        if (group.mainIdx == MapInference.bloodTile(hideUnrevealed())) {
            return "BLOOD"; // scanned and not identified yet
        }
        // A room not in the database is drawn as an ordinary room, never in the unopened gray.
        String mapType = LiveMapFeature.mapColorType(group.mainIdx);
        return mapType != null ? mapType : "NORMAL";
    }

    /**
     * A room still shown unopened that sits behind a blood door (red on the map): grayed in the Funny Map's brown and on the
     * regular map with no "?". Told apart by the blood door being its only door (the map item gives no type for an
     * unopened room), or by its database type where the identity is already shown.
     */
    static boolean unopenedBloodRoom(LiveMapFeature.RoomGroup group) {
        // Unopened by the map item's own word: Funny Map promotes a scanned room to "discovered" in visibleState, but the
        // room behind the red door is still one he has not opened.
        if (!unexplored(group)) {
            return false;
        }
        if (identityRevealed(group) && group.entry != null && group.entry.type != null) {
            // Its type is already shown: that answers it, whichever doors are next to it.
            return group.entry.type.equalsIgnoreCase("BLOOD");
        }
        return deadEndAtBloodDoor(group);
    }

    /**
     * Whether an unidentified room beside the blood door can be the Blood Room: one tile whose only known door is the blood
     * door. A blood door has a room on BOTH sides and the near one is often still unopened too; the Blood Room is the dead end.
     */
    static boolean deadEndAtBloodDoor(LiveMapFeature.RoomGroup group) {
        if (group.tiles.length > 1) {
            return false;
        }
        boolean bloodDoor = false;
        int g = LiveMapFeature.GRID;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int tile : group.tiles) {
            int gx = tile % g;
            int gz = tile / g;
            for (int[] d : dirs) {
                int dx = gx + d[0];
                int dz = gz + d[1];
                if (dx < 0 || dz < 0 || dx >= g || dz >= g) {
                    continue;
                }
                LiveMapFeature.Tile t = LiveMapFeature.effectiveTile(dz * g + dx);
                if (t == LiveMapFeature.Tile.DOOR_BLOOD) {
                    bloodDoor = true;
                } else if (t == LiveMapFeature.Tile.DOOR_NORMAL || t == LiveMapFeature.Tile.DOOR_WITHER
                        || t == LiveMapFeature.Tile.DOOR_ENTRANCE) {
                    return false;
                }
            }
        }
        return bloodDoor;
    }

    static int typeColor(String type, LiveMapConfig cfg) {
        return switch (type) {
            case "ENTRANCE" -> cfg.getColorEntrance();
            case "PUZZLE" -> cfg.getColorPuzzle();
            case "TRAP" -> cfg.getColorTrap();
            case "CHAMPION", "MINIBOSS", "YELLOW" -> cfg.getColorMiniboss();
            case "BLOOD" -> cfg.getColorBlood();
            case "FAIRY" -> cfg.getColorFairy();
            case "RARE" -> cfg.getColorRare();
            case "UNKNOWN" -> cfg.getColorUnopened();
            default -> cfg.getColorNormal();
        };
    }

    static String typeName(String type) {
        return switch (type) {
            case "CHAMPION", "MINIBOSS", "YELLOW" -> "Miniboss";
            case "UNKNOWN" -> "Unknown";
            default -> type.charAt(0) + type.substring(1).toLowerCase(Locale.ROOT);
        };
    }

    /** The reference {@code RoomTypes.prio}: which neighbor a plain door borrows its color from. Fairy sits BELOW normal because {@code DoorTile.getColor} prefers a non-fairy neighbor. */
    public static int typePriority(String type) {
        return switch (type) {
            case "BLOOD" -> 0;
            case "ENTRANCE" -> 10;
            case "PUZZLE" -> 20;
            case "TRAP" -> 30;
            case "CHAMPION", "MINIBOSS", "YELLOW" -> 40;
            case "RARE" -> 50;
            case "FAIRY" -> 85;
            case "UNKNOWN" -> 90;
            default -> 80;
        };
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-livemap");
    /** Rooms already logged as Blood this run, keyed by reset generation + tiles, so the per-frame color logs once. */
    private static final Set<String> BLOOD_LOGGED = new HashSet<>();
    private static int bloodLogGeneration = Integer.MIN_VALUE;

    /** One INFO line the first time a room is colored as Blood in a run. */
    private static void logBloodRoom(LiveMapFeature.RoomGroup group) {
        int generation = LiveMapFeature.resetGeneration();
        if (generation != bloodLogGeneration) {
            bloodLogGeneration = generation;
            BLOOD_LOGGED.clear();
        }
        String tiles = java.util.Arrays.toString(group.tiles);
        if (BLOOD_LOGGED.add(tiles)) {
            LOGGER.info("[LiveMap] Blood Room colored red at tiles {} (funnyMap={}, opened={}, identified={})", tiles,
                    LiveMapConfig.getInstance().isFunnyMap(), !unexplored(group), group.entry != null && group.entry != MapInference.BLOOD);
        }
    }

    /** Whether the map labels this room "Blood": the room behind the blood door, or a shown room of type Blood. */
    static boolean bloodLabelled(LiveMapFeature.RoomGroup group) {
        if (!isRevealed(group)) {
            return false;
        }
        return unopenedBloodRoom(group) || (identityRevealed(group) && "BLOOD".equals(roomType(group)));
    }

    /** Room fill before the current-room/hover tweaks ({@code RoomTile.getColor}): an unopened room is gray whatever its real type, as that is all the map knows. */
    static int roomColor(LiveMapFeature.RoomGroup group, LiveMapConfig cfg) {
        int state = visibleState(group);
        if (state != DungeonMapScanner.STATE_UNDISCOVERED && unopenedBloodRoom(group)) {
            // The room behind the blood door is the Blood Room: Blood color (darkened as unexplored) in both styles; on the regular map only once its blood door is known.
            logBloodRoom(group);
            return unexploredFill(cfg.getColorBlood(), cfg);
        }
        // Funny Map: an unopened room the scan has not reached is still a Funny Map room: its own color darkened below, not the regular map's gray.
        if (state == DungeonMapScanner.STATE_UNDISCOVERED
                || (state == DungeonMapScanner.STATE_UNOPENED && !cfg.isFunnyMap())) {
            return unopenedFill(cfg);
        }
        String type = roomType(group);
        int color = cfg.isColourByType() ? typeColor(type, cfg) : cfg.getColorNormal();
        if (cfg.isColourByType() && "BLOOD".equals(type)) {
            logBloodRoom(group);
        }
        // A failed puzzle does NOT recolor its square: the NAME goes red (stateColor of STATE_FAILED), which SimRoomState reaches in the sim.
        // Mimic room: a faint blend over the FILL only (checkmark, name and secrets draw over it). Both builds color it once the
        // mimic is known to be there: the cheat build in advance (trapped chest scan), the legit build only after HE kills it
        // (onMimicKillTick). The default is 20% red (0x33 = 51/255, the reference's lerp 0.2); the cheat build's Mimic Room Color recolors it.
        if (hasLiveMimic(group)) {
            color = mix(color, cfg.getMimicColor());
        }
        if (unexplored(group)) {
            color = unexploredFill(color, cfg);
        }
        return color;
    }

    /**
     * Every room TILE (grid index) that has shown the mimic this run. Once a second the scan below looks for a
     * {@code trapped_chest} at each identified room's database secret chest positions and latches the room's tiles here until
     * {@link #forgetMimics} (a grid reset). Latched because the mimic's chest is replaced when it springs and its chunk can
     * unload, so a per-second snapshot lost the tint. Tiles rather than {@code mainIdx}: a room's group is rebuilt as more of
     * it is revealed and its top-left tile can change.
     */
    private static final Set<Integer> MIMIC_TILES = new HashSet<>();
    private static long mimicScanStampMs = 0L;
    private static final long MIMIC_SCAN_TTL_MS = 1000L;

    /** Called by {@code LiveMapFeature.resetGrid}: the latched mimic rooms belong to one run. */
    static void forgetMimics() {
        MIMIC_TILES.clear();
        MIMIC_DEATHS_SEEN.clear();
        mimicScanStampMs = 0L;
    }

    /** Test hook: the tiles currently latched as the mimic's room. */
    public static int[] mimicTiles() {
        return MIMIC_TILES.stream().mapToInt(Integer::intValue).sorted().toArray();
    }

    /** Baby zombies already seen dying, so one death latches once. Cleared with the latch. */
    private static final Set<Integer> MIMIC_DEATHS_SEEN = new HashSet<>();
    /** How close to him a dying baby zombie must be to count as HIS mimic kill: a sword or a Hyperion at the mimic. */
    private static final double MIMIC_KILL_RANGE = 12.0;

    /**
     * Every client tick in a dungeon (from {@code LiveMapFeature.tick}), BOTH builds: the mimic dying near him latches its
     * room, so on the legit map a room where HE killed the mimic turns red. The signal is the one Auto Routes'
     * {@code AwaitEvents} and the score calculator use (a baby zombie dying) within {@link #MIMIC_KILL_RANGE}; never a chest scan, which stays cheat-only.
     */
    static void onMimicKillTick(Minecraft client) {
        if (client.level == null || client.player == null) {
            return;
        }
        for (net.minecraft.world.entity.Entity e : client.level.entitiesForRendering()) {
            if (e instanceof net.minecraft.world.entity.monster.zombie.Zombie z && z.isBaby() && z.isDeadOrDying()
                    && z.distanceTo(client.player) <= MIMIC_KILL_RANGE && MIMIC_DEATHS_SEEN.add(z.getId())) {
                int tile = tileAt(z.getX(), z.getZ());
                int gid = tile < 0 ? -1 : LiveMapFeature.groupIdAt(tile);
                if (gid >= 0) {
                    latchTiles(LiveMapFeature.groupsView().get(gid).tiles);
                } else if (tile >= 0) {
                    MIMIC_TILES.add(tile);
                }
            }
        }
    }

    private static void latchTiles(int[] tiles) {
        for (int t : tiles) {
            MIMIC_TILES.add(t);
        }
    }

    /** The room tile (even grid cell) whose 32x32 footprint holds this x/z: the nearest tile center. */
    private static int tileAt(double x, double z) {
        int best = -1;
        double bestD = 16.5 * 16.5 * 2;
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if ((idx % DungeonLayout.GRID) % 2 != 0 || (idx / DungeonLayout.GRID) % 2 != 0) {
                continue;
            }
            BlockPos c = DungeonLayout.cellCenter(idx);
            double dx = c.getX() - x;
            double dz = c.getZ() - z;
            if (dx * dx + dz * dz < bestD) {
                bestD = dx * dx + dz * dz;
                best = idx;
            }
        }
        return best;
    }

    /** For the Dungeon Map's draw cache: runs the mimic scan when due, as painting a room does, and says how many tiles are latched (only added within a run; a grid reset bumps the map's version). */
    static int mimicDrawVersion() {
        if (LiveMapConfig.getInstance().isMimicScan()) {
            refreshMimicScanIfStale();
        }
        return MIMIC_TILES.size();
    }

    private static boolean hasLiveMimic(LiveMapFeature.RoomGroup group) {
        if (StreamSafeMap.hidingFunny()) {
            return false;   // Stream Safe: the mimic room shows only on his overlay
        }
        // The scan that knows the mimic's room in advance is the cheat build's Funny Map with Show Mimic Room.
        if (LiveMapConfig.getInstance().isMimicScan()) {
            refreshMimicScanIfStale();
        }
        return java.util.Arrays.stream(group.tiles).anyMatch(MIMIC_TILES::contains);
    }

    private static void refreshMimicScanIfStale() {
        long now = System.currentTimeMillis();
        if (now - mimicScanStampMs < MIMIC_SCAN_TTL_MS) {
            return;
        }
        mimicScanStampMs = now;
        var level = Minecraft.getInstance().level;
        if (level == null) {
            return;   // never clears the latch: only a grid reset does
        }
        for (LiveMapFeature.RoomGroup group : LiveMapFeature.groupsView()) {
            RoomEntry entry = group.entry;
            if (entry == null || entry.secretCoords == null || entry.secretCoords.chest == null
                    || entry.secretCoords.chest.isEmpty()) {
                continue;
            }
            int[] clayRot = LiveMapFeature.clayAndRotation(group);
            if (clayRot == null) {
                continue;
            }
            for (RoomEntry.Pos relative : entry.secretCoords.chest) {
                // Shifted with the floor, like Secret Waypoints' copy of the transform: unshifted, the tint reads air in the sim.
                BlockPos real = RoomDatabase.toRealCoord(relative, clayRot[0], clayRot[1], clayRot[2])
                        .above(DungeonLayout.simYOffset());
                if (level.isLoaded(real) && level.getBlockState(real).getBlock() == Blocks.TRAPPED_CHEST) {
                    latchTiles(group.tiles);
                    break;
                }
            }
        }
    }

    /** A teammate-reported room's fill: its real type color once {@link RoomDatabase#lookupByName} resolves it, else a plain
     *  generic box, never the gray "unseen" treatment; dimmed as {@link #drawDoors} dims a reported door when {@link LiveMapConfig#isMarkReportedRooms()} is on. */
    static int reportedRoomColor(PartyMapIntel.ReportedRoom room, LiveMapConfig cfg) {
        // an unresolved name stays a generic discovered room, never dropped
        int color = room.entry() != null && room.entry().type != null && cfg.isColourByType()
                ? typeColor(room.entry().type.toUpperCase(Locale.ROOT), cfg) : cfg.getColorNormal();
        return cfg.isMarkReportedRooms() ? multiply(color, REPORTED_DIM) : color;
    }

    /** Fills a reported room's single 16-unit anchor cell (see {@link PartyMapIntel.ReportedRoom}: a multi-tile room only gets one box). */
    static void drawReportedRoom(GuiGraphicsExtractor graphics, PartyMapIntel.ReportedRoom room, LiveMapConfig cfg,
                                 float ox, float oy, float ppu) {
        if (outsideFloor(room.idx()) || drawnGroupAt(room.idx()) >= 0) {
            return;
        }
        int gx = room.col();
        int gz = room.row();
        int color = reportedRoomColor(room, cfg);
        int x0 = px(ox, cellPos(gx), ppu);
        int y0 = px(oy, cellPos(gz), ppu);
        int x1 = px(ox, cellPos(gx) + ROOM_UNITS, ppu);
        int y1 = px(oy, cellPos(gz) + ROOM_UNITS, ppu);
        graphics.fill(x0, y0, x1, y1, color);
        if (cfg.isMarkReportedRooms()) {
            int m = Math.max(3, Math.round(4 * ppu));
            graphics.fill(x0, y0, Math.min(x1, x0 + m), Math.min(y1, y0 + m), ThemeAccent.light(REPORTED_MARK_COLOR));
        }
    }

    /** The room group the map draws on this tile: its own scanned one, else the one {@link MapInference} completed onto it; negative for none. */
    static int drawnGroupAt(int idx) {
        int gid = LiveMapFeature.groupIdAt(idx);
        int[] inferred = MapInference.current().cell();
        return gid >= 0 || idx < 0 || idx >= inferred.length ? gid : inferred[idx];
    }

    /**
     * Whether the map itself already writes this reported room's name: it draws a room on the report's tile, or one of its own
     * rooms carries the name. Else the far tile of an already completed room got a second box and a second small name.
     */
    static boolean reportedNamedByMap(PartyMapIntel.ReportedRoom room) {
        if (drawnGroupAt(room.idx()) >= 0) {
            return true;
        }
        String name = room.entry() != null ? room.entry().name : room.reportedName();
        for (LiveMapFeature.RoomGroup g : LiveMapFeature.groupsView()) {
            if (g.entry != null && g.entry.name != null && g.entry.name.equals(name) && isRevealed(g)) {
                return true;
            }
        }
        return false;
    }

    /** Test hooks: a teammate's report of {@code name} on a tile (null forgets it), and what the map draws for it there: "none", "box" or "box+name". */
    public static void testReport(int idx, String name) {
        PartyMapIntel.testPut(idx, name);
    }

    public static String testReportedDrawn(int idx) {
        PartyMapIntel.ReportedRoom room = PartyMapIntel.reportedRoomAt(idx);
        return room == null || drawnGroupAt(idx) >= 0 ? "none"
                : reportedNamedByMap(room) ? "box" : "box+name";
    }

    /** Same {@code found/total} shape {@link #secretsText} draws for a local room; {@code found} can only come from a teammate's own {@code PartyInteropState} report. */
    static String reportedSecretsText(PartyMapIntel.ReportedRoom room) {
        RoomEntry entry = room.entry();
        if (entry == null) {
            return "?";
        }
        if (entry.secrets == 0) {
            return "0";
        }
        com.killer560.hub.interop.PartyInteropState.Fact<com.killer560.hub.interop.PartyInteropState.RoomSecrets> fact =
                com.killer560.hub.interop.PartyInteropState.roomSecrets(entry.name);
        int found = fact != null ? fact.value().found() : -1;
        return (found < 0 ? "?" : String.valueOf(found)) + "/" + entry.secrets;
    }

    /** A reported room's name/secrets label, drawn independently of {@link #labels} (it has no {@code RoomGroup}) but in the same {@code roomLabels} style. */
    static void drawReportedLabel(GuiGraphicsExtractor graphics, Font font, int style, LiveMapConfig cfg,
                                  PartyMapIntel.ReportedRoom room, float ox, float oy, float ppu) {
        if (style == 0 || style == 1 || outsideFloor(room.idx()) || reportedNamedByMap(room)) {
            return; // style 1 (checkmarks) has nothing to draw here - a reported room has no scan state
        }
        RoomEntry entry = room.entry();
        String type = entry != null && entry.type != null ? entry.type.toUpperCase(Locale.ROOT) : null;
        List<String> lines = new ArrayList<>();
        if (style == 2) {
            lines.add(reportedSecretsText(room));
        } else {
            boolean skipName = "ENTRANCE".equals(type) || "FAIRY".equals(type) || "BLOOD".equals(type);
            if (!skipName) {
                String name = entry != null && entry.name != null ? entry.name : room.reportedName();
                if (name != null && !name.isBlank()) {
                    java.util.Collections.addAll(lines, name.split(" "));
                }
            }
            if (style == 4 && entry != null && entry.secrets > 0) {
                lines.add(reportedSecretsText(room));
            }
        }
        if (lines.isEmpty()) {
            return;
        }
        // neutral color: a reported room has no cleared/failed/unopened state
        drawFittedLines(graphics, font, lines.toArray(new String[0]), ox + (cellPos(room.col()) + ROOM_UNITS / 2f) * ppu,
                oy + (cellPos(room.row()) + ROOM_UNITS / 2f) * ppu, ROOM_UNITS * ppu, ROOM_UNITS * ppu,
                LABEL_SCALE * cfg.getFontScale() * ppu, 0xFFCCCCCC, cfg.isTextShadow());
    }

    /** Color a plain corridor inherits from the rooms it joins. */
    static int connectorColor(int idx, LiveMapConfig cfg) {
        int g = LiveMapFeature.GRID;
        int gx = idx % g;
        int gz = idx / g;
        int best = Integer.MAX_VALUE;
        int color = cfg.getColorNormal();
        for (int side = 0; side < 2; side++) {
            int nx = gx % 2 == 1 ? gx + (side == 0 ? -1 : 1) : gx;
            int nz = gz % 2 == 1 ? gz + (side == 0 ? -1 : 1) : gz;
            if (nx == gx && nz == gz || nx < 0 || nz < 0 || nx >= g || nz >= g) {
                continue;
            }
            LiveMapFeature.RoomGroup group = MapInference.roomAt(nx + nz * g);
            if (group == null || !isRevealed(group)) {
                continue;
            }
            int prio = typePriority(roomType(group));
            // NoammAddons style: between two rooms of one kind the door is drawn as the unexplored one's.
            if (prio < best || (prio == best && cfg.noammStyle() && unexplored(group))) {
                best = prio;
                int door = cfg.palette()[MapThemes.NORMAL_DOOR];
                color = door == MapThemes.FOLLOW || prio != typePriority("NORMAL") ? roomColor(group, cfg)
                        : unexplored(group) ? unexploredFill(door, cfg) : door;
            }
        }
        return color;
    }

    /** The room the map shows (and names) as the Fairy room on either side of door cell {@code idx}, or null. */
    static LiveMapFeature.RoomGroup fairyBeside(int idx) {
        int g = LiveMapFeature.GRID;
        int gx = idx % g;
        int gz = idx / g;
        if ((gx % 2 == 1) == (gz % 2 == 1)) {
            return null; // not a connector cell
        }
        for (int side = 0; side < 2; side++) {
            int nx = gx % 2 == 1 ? gx + (side == 0 ? -1 : 1) : gx;
            int nz = gz % 2 == 1 ? gz + (side == 0 ? -1 : 1) : gz;
            if (nx < 0 || nz < 0 || nx >= g || nz >= g) {
                continue;
            }
            int gid = LiveMapFeature.groupIdAt(nx + nz * g);
            if (gid < 0 || gid >= LiveMapFeature.groupsView().size()) {
                continue;
            }
            LiveMapFeature.RoomGroup group = LiveMapFeature.groupsView().get(gid);
            if (isRevealed(group) && identityRevealed(group) && "FAIRY".equals(roomType(group))) {
                return group;
            }
        }
        return null;
    }

    private static DungeonLayout entryDoorLayout;
    private static int entryDoorRoom = -1;
    private static int entryDoor = -1;

    /** The door into room {@code fairy} on the way from the Entrance (Hypixel's self-opening Fairy door), else its only
     *  door, else -1. Cached per layout snapshot: the map draws every frame. */
    static int fairyEntryDoor(DungeonLayout layout, int fairy) {
        if (layout != entryDoorLayout || fairy != entryDoorRoom) {
            entryDoorLayout = layout;
            entryDoorRoom = fairy;
            entryDoor = findEntryDoor(layout, fairy);
        }
        return entryDoor;
    }

    private static int findEntryDoor(DungeonLayout layout, int fairy) {
        if (fairy < 0) {
            return -1;
        }
        int entrance = -1;
        for (int r = 0; r < layout.roomCount() && entrance < 0; r++) {
            RoomEntry e = layout.entry(r);
            if ((e != null && "ENTRANCE".equalsIgnoreCase(e.type)) || "Entrance".equalsIgnoreCase(layout.name(r))) {
                entrance = r;
            }
        }
        List<com.killer560.hub.livemap.autoclear.DungeonMapPathfinder.RoomStep> path =
                com.killer560.hub.livemap.autoclear.DungeonMapPathfinder.findPath(layout, entrance, fairy, true);
        if (path != null && path.size() > 1) {
            return path.get(path.size() - 2).door();
        }
        List<int[]> doors = com.killer560.hub.livemap.autoclear.DungeonMapPathfinder.neighbours(layout, fairy, true);
        return doors.size() == 1 ? doors.get(0)[1] : -1;
    }

    static void drawRoom(GuiGraphicsExtractor graphics, LiveMapFeature.RoomGroup group, int gid, int color,
                         float ox, float oy, float ppu) {
        com.killer560.hub.hud.GuiRects rects = com.killer560.hub.hud.GuiRects.begin(graphics);
        drawRoom(rects, group, gid, color, ox, oy, ppu);
        rects.submit();
    }

    /** {@link #drawRoom(GuiGraphicsExtractor, LiveMapFeature.RoomGroup, int, int, float, float, float)} into a batch, so the HUD map submits every room as one render-state element. */
    static void drawRoom(com.killer560.hub.hud.GuiRects graphics, LiveMapFeature.RoomGroup group, int gid, int color,
                         float ox, float oy, float ppu) {
        int n = 0;
        for (int c : group.cells) {
            int gx = c % LiveMapFeature.GRID;
            int gz = c / LiveMapFeature.GRID;
            if (!drawnCell(gid, gx, gz) || !cellRevealed(c)) {
                continue;
            }
            if (n * 4 + 4 > ROOM_RECTS.length) {
                fillMerged(graphics, ROOM_RECTS, n, color);
                n = 0;
            }
            ROOM_RECTS[n * 4] = px(ox, cellPos(gx), ppu);
            ROOM_RECTS[n * 4 + 1] = px(oy, cellPos(gz), ppu);
            ROOM_RECTS[n * 4 + 2] = px(ox, cellPos(gx) + cellSize(gx), ppu);
            ROOM_RECTS[n * 4 + 3] = px(oy, cellPos(gz) + cellSize(gz), ppu);
            n++;
        }
        fillMerged(graphics, ROOM_RECTS, n, color);
        // No diagonal stripes over unexplored rooms, whatever any setting says.
    }

    /**
     * Whether {@link #drawRoom} paints cell (gx, gz) of room {@code gid}: every tile; a 2x2 room's center; and a gap between
     * two tiles only when the room's tiles on BOTH sides are in the room. A gap joined to one room alone is a wall, else it
     * bridges a room into its neighbor.
     */
    static boolean drawnCell(int gid, int gx, int gz) {
        boolean oddX = gx % 2 == 1;
        boolean oddZ = gz % 2 == 1;
        if (oddX && oddZ) {
            return centreOfSquare(gid, gx, gz); // an L-room's inner corner is not part of the room (the reference lCorners)
        }
        if (!oddX && !oddZ) {
            return true;
        }
        int g = LiveMapFeature.GRID;
        int ax = oddX ? gx - 1 : gx;
        int az = oddX ? gz : gz - 1;
        int bx = oddX ? gx + 1 : gx;
        int bz = oddX ? gz : gz + 1;
        return ax >= 0 && az >= 0 && bx < g && bz < g
                && LiveMapFeature.groupIdAt(ax + az * g) == gid && LiveMapFeature.groupIdAt(bx + bz * g) == gid;
    }

    /** Scratch for {@link #drawRoom}'s cell rectangles (render thread only): x0, y0, x1, y1 per cell. */
    private static final int[] ROOM_RECTS = new int[4 * 64];

    /**
     * Fills {@code n} disjoint rectangles of one color as few fills as cover exactly the same pixels: rectangles sharing a
     * full edge are joined, along rows first and then down columns. Every GUI fill is a render-state element the next is
     * intersection-tested against (docs/LESSONS-GUI.md). Only edge-to-edge rectangles join, so a translucent color blends once.
     */
    static void fillMerged(com.killer560.hub.hud.GuiRects graphics, int[] r, int n, int color) {
        boolean merged = true;
        while (merged) {
            merged = false;
            for (int i = 0; i < n; i++) {
                if (r[i * 4] == Integer.MIN_VALUE) {
                    continue;
                }
                for (int j = 0; j < n; j++) {
                    if (j == i || r[j * 4] == Integer.MIN_VALUE) {
                        continue;
                    }
                    int a = i * 4;
                    int b = j * 4;
                    if (r[a + 1] == r[b + 1] && r[a + 3] == r[b + 3] && r[a + 2] == r[b]) {
                        r[a + 2] = r[b + 2]; // b continues a's row to the right
                        r[b] = Integer.MIN_VALUE;
                        merged = true;
                    } else if (r[a] == r[b] && r[a + 2] == r[b + 2] && r[a + 3] == r[b + 1]) {
                        r[a + 3] = r[b + 3]; // b continues a's column downward
                        r[b] = Integer.MIN_VALUE;
                        merged = true;
                    }
                }
            }
        }
        for (int i = 0; i < n; i++) {
            if (r[i * 4] != Integer.MIN_VALUE) {
                graphics.fill(r[i * 4], r[i * 4 + 1], r[i * 4 + 2], r[i * 4 + 3], color);
            }
        }
    }

    static boolean centreOfSquare(int gid, int gx, int gz) {
        int g = LiveMapFeature.GRID;
        return gx > 0 && gz > 0 && gx < g - 1 && gz < g - 1
                && LiveMapFeature.groupIdAt(gx - 1 + gz * g) == gid && LiveMapFeature.groupIdAt(gx + 1 + gz * g) == gid
                && LiveMapFeature.groupIdAt(gx + (gz - 1) * g) == gid && LiveMapFeature.groupIdAt(gx + (gz + 1) * g) == gid;
    }

    static boolean sameRoom(int gid, int gx, int gz) {
        int g = LiveMapFeature.GRID;
        return gx >= 0 && gz >= 0 && gx < g && gz < g && LiveMapFeature.groupIdAt(gx + gz * g) == gid
                && (gx % 2 != 1 || gz % 2 != 1 || centreOfSquare(gid, gx, gz));
    }

    /** Fill color a reported-but-unseen cell is dimmed by when {@link LiveMapConfig#isMarkReportedRooms()} is on: still its real color, not mistaken for a seen one. */
    private static final float REPORTED_DIM = 0.78f;
    /** Accent color for the small reported-cell corner marker, the amber of the locked-wither-door outline. */
    private static final int REPORTED_MARK_COLOR = 0xFFFFAA00;

    /**
     * A doorway's box in map units, {@code {x, z, width, height}}, for the odd grid cell {@code (gx, gz)}: the
     * {@link #GAP_UNITS}-long stub across the gap, 6 units wide, centered on the 16-unit room. Shared with the sim's map designer.
     */
    public static float[] doorUnits(int gx, int gz) {
        float ux = gx % 2 == 1 ? cellPos(gx) : cellPos(gx) + 5;
        float uz = gz % 2 == 1 ? cellPos(gz) : cellPos(gz) + 5;
        float uw = gx % 2 == 1 ? GAP_UNITS : 6;
        float uh = gz % 2 == 1 ? GAP_UNITS : 6;
        return new float[]{ux, uz, uw, uh};
    }

    static int[] doorPx(int gx, int gz, float ox, float oy, float ppu) {
        float[] b = doorUnits(gx, gz);
        return new int[]{px(ox, b[0], ppu), px(oy, b[1], ppu), px(ox, b[0] + b[2], ppu), px(oy, b[1] + b[3], ppu)};
    }

    /** Map units from one room's origin to the next: the room plus the gap after it. */
    public static final int ROOM_PITCH_UNITS = ROOM_UNITS + GAP_UNITS;

    /** The reference {@code drawRoomConnector}: the stub starts at exactly {@code +roomSize}, flush with the rooms on both sides, the 4-unit gap long and 6 units wide. */
    static void drawDoors(GuiGraphicsExtractor graphics, DungeonLayout layout, LiveMapConfig cfg,
                          float ox, float oy, float ppu, int hoveredDoor) {
        // Every door's fill and outlines as ONE render-state element, in the same order (hud/GuiRects).
        com.killer560.hub.hud.GuiRects rects = com.killer560.hub.hud.GuiRects.begin(graphics);
        for (int idx = 0; idx < LiveMapFeature.GRID * LiveMapFeature.GRID; idx++) {
            int type = layout.doorType(idx);
            boolean locked = layout.isLocked(idx);
            if (hideUnrevealed()) {
                // Legit build: the door and its lock come from the map item's own byte, never the world scan or chunk cache (an opened wither door turns room-colored).
                type = switch (DungeonMapScanner.doorTileAt(idx)) {
                    case DOOR_WITHER -> DungeonLayout.DOOR_WITHER;
                    case DOOR_BLOOD -> DungeonLayout.DOOR_BLOOD;
                    case DOOR_ENTRANCE -> DungeonLayout.DOOR_ENTRANCE;
                    case DOOR_NORMAL -> DungeonLayout.DOOR_NORMAL;
                    default -> DungeonLayout.DOOR_NONE;
                };
                locked = type == DungeonLayout.DOOR_WITHER || type == DungeonLayout.DOOR_BLOOD;
            }
            if (type == DungeonLayout.DOOR_NONE || !cellRevealed(idx)) {
                continue;
            }
            // SIM ONLY: an ordinary sim door where a real floor would have a wither door, drawn wither-colored with a SINGLE amber outline since it is passable.
            boolean theoreticalWither = type == DungeonLayout.DOOR_NORMAL
                    && com.killer560.hub.dungeon.SimHooks.witherDoorTheoretical(idx);
            int gx = idx % LiveMapFeature.GRID;
            int gz = idx / LiveMapFeature.GRID;
            int color = theoreticalWither ? cfg.getColorWitherDoor() : switch (type) {
                case DungeonLayout.DOOR_WITHER -> locked ? cfg.getColorWitherDoor() : connectorColor(idx, cfg);
                case DungeonLayout.DOOR_BLOOD -> locked ? cfg.color(MapThemes.BLOOD_DOOR) : connectorColor(idx, cfg);
                case DungeonLayout.DOOR_ENTRANCE -> cfg.getColorEntrance();
                default -> connectorColor(idx, cfg);
            };
            // The Fairy door is pink: ordinary doors take the color of the room they lead from and connectorColor prefers a non-fairy neighbor, so it was brown on Funny Map; a map-WITHER door is black until the room is known.
            LiveMapFeature.RoomGroup fairy = theoreticalWither || type == DungeonLayout.DOOR_BLOOD
                    || type == DungeonLayout.DOOR_ENTRANCE || (type == DungeonLayout.DOOR_WITHER && locked && hideUnrevealed())
                    ? null : fairyBeside(idx);
            if (fairy != null && type == DungeonLayout.DOOR_WITHER && locked
                    && idx != fairyEntryDoor(layout, layout.roomOfCell(fairy.tiles[0]))) {
                fairy = null; // a shut wither door further out of Fairy (on to Blood) is a real wither door
            }
            boolean fairyDoor = fairy != null;
            if (fairyDoor) {
                int own = cfg.palette()[MapThemes.FAIRY_DOOR];
                color = own == MapThemes.FOLLOW ? roomColor(fairy, cfg) // the Fairy room's own pink, as that room is drawn
                        : unexplored(fairy) ? unexploredFill(own, cfg) : own;
            }
            int mapByte = hideUnrevealed() ? DungeonMapScanner.doorColorAt(idx) : 0;
            if (!fairyDoor && mapByte == 85) {
                // The map item's own gray ("Unopened Door"): a door into a room nobody has opened, not the opened room's color.
                color = multiply(cfg.color(MapThemes.UNOPENED_DOOR), 1f - cfg.getDarkenUnopened());
            } else if (!fairyDoor && DungeonMapScanner.isCalibrated()
                    && DungeonMapScanner.stateAt(idx) >= DungeonMapScanner.STATE_UNOPENED && !cfg.isFunnyMap()) {
                // Not on Funny Map: there a door's color is already the room color as drawn (roomColor darkens an unexplored room itself).
                color = unexploredFill(color, cfg);
            }
            if (idx == hoveredDoor) {
                color = multiply(color, 1.15f);
            }
            int[] dr = doorPx(gx, gz, ox, oy, ppu);
            int x0 = dr[0];
            int y0 = dr[1];
            int x1 = dr[2];
            int y1 = dr[3];
            rects.fill(x0, y0, x1, y1, color);
            if (type == DungeonLayout.DOOR_WITHER && locked && !fairyDoor && cfg.isWitherDoorOutline()) {
                // Wither Door Outline (default OFF): the real map's locked wither door is near-black (#101010) and vanishes into the HUD background; an outline (default two amber rings) makes it read as a warning without touching the fill.
                witherDoorOutline(rects::outline, x0, y0, x1, y1, cfg);
            }
            if (theoreticalWither) {
                rects.outline(x0, y0, x1 - x0, y1 - y0, ThemeAccent.light(0xFFFFAA00));
            }
            if (idx == hoveredDoor) {
                rects.outline(x0 - 1, y0 - 1, x1 - x0 + 2, y1 - y0 + 2, 0xB4FFFFFF);
            }
        }
        // A door the rooms already read prove (DoorPredictor) whose chunk has not come: plain, between two shown rooms, never in the layout.
        for (int idx : DoorPredictor.shown(layout)) {
            int gx = idx % LiveMapFeature.GRID;
            int gz = idx / LiveMapFeature.GRID;
            int step = gx % 2 != 0 ? 1 : LiveMapFeature.GRID;
            if (!cellRevealed(idx - step) || !cellRevealed(idx + step)) {
                continue;
            }
            int[] dr = doorPx(gx, gz, ox, oy, ppu);
            rects.fill(dr[0], dr[1], dr[2], dr[3], connectorColor(idx, cfg));
        }
        PredictedLayout.drawDoors(rects, cfg, ox, oy, ppu);
        rects.submit();
    }

    /**
     * Teammate-reported doors this client has not scanned, drawn independently of {@link #drawDoors}/{@link DungeonLayout},
     * which also feed the pathfinders and Auto Blood Rush: unverified network data must never reach automation, only this
     * display path, fed from {@link PartyMapIntel} (which drops a cell a local scan settled). The wire format carries no
     * lock state, so a wither/blood door is always drawn LOCKED.
     */
    static void drawReportedDoors(GuiGraphicsExtractor graphics, LiveMapConfig cfg, float ox, float oy, float ppu) {
        boolean mark = cfg.isMarkReportedRooms();
        for (PartyMapIntel.ReportedDoor door : PartyMapIntel.reportedDoorsView()) {
            int idx = door.idx();
            if (outsideFloor(idx)) {
                continue;
            }
            int type = door.type();
            int gx = idx % LiveMapFeature.GRID;
            int gz = idx / LiveMapFeature.GRID;
            int color = switch (type) {
                case DungeonLayout.DOOR_WITHER -> cfg.getColorWitherDoor();
                case DungeonLayout.DOOR_BLOOD -> cfg.color(MapThemes.BLOOD_DOOR);
                case DungeonLayout.DOOR_ENTRANCE -> cfg.getColorEntrance();
                default -> cfg.color(MapThemes.NORMAL_DOOR);
            };
            if (mark) {
                color = multiply(color, REPORTED_DIM);
            }
            int[] dr = doorPx(gx, gz, ox, oy, ppu);
            int x0 = dr[0];
            int y0 = dr[1];
            int x1 = dr[2];
            int y1 = dr[3];
            graphics.fill(x0, y0, x1, y1, color);
            if (type == DungeonLayout.DOOR_WITHER && cfg.isWitherDoorOutline()) {
                witherDoorOutline(graphics::outline, x0, y0, x1, y1, cfg);
            }
            if (mark) {
                int m = Math.max(2, Math.round(3 * ppu));
                graphics.fill(x0, y0, Math.min(x1, x0 + m), Math.min(y1, y0 + m), ThemeAccent.light(REPORTED_MARK_COLOR));
            }
        }
    }

    /** A cell that is a door on the current layout (used for hover/click tests). */
    static boolean isDoorCell(int idx) {
        LiveMapFeature.Tile t = LiveMapFeature.effectiveTile(idx);
        return t.compareTo(LiveMapFeature.Tile.DOOR_NORMAL) >= 0;
    }

    // The real map draws bitmap sprites, not glyphs; these are the same shapes as run-length filled rows, so no texture is needed.
    private static final String[] CHECK = {
            "........##",
            ".......##.",
            "......##..",
            "#....##...",
            "##..##....",
            ".##.##....",
            "..####....",
            "...##.....",
    };
    private static final String[] CROSS = {
            "##....##",
            "###..###",
            ".######.",
            "..####..",
            "..####..",
            ".######.",
            "###..###",
            "##....##",
    };
    private static final String[] QUESTION = {
            ".#####..",
            "##...##.",
            "##...##.",
            "....##..",
            "...##...",
            "...##...",
            "........",
            "...##...",
    };

    /** Label (and mark) color by room state, from the map theme. */
    static int stateColor(int state) {
        return LiveMapConfig.getInstance().color(switch (state) {
            case DungeonMapScanner.STATE_GREEN -> MapThemes.GREEN_TEXT;
            case DungeonMapScanner.STATE_CLEARED -> MapThemes.CLEARED_TEXT;
            case DungeonMapScanner.STATE_FAILED -> MapThemes.FAILED_TEXT;
            default -> MapThemes.OTHER_TEXT;
        });
    }

    /** Name color of a scanned room he has never entered (Funny Map / Interactive Map); entered-not-cleared is 0xFFAAAAAA. */
    static final int NEVER_ENTERED_TEXT = 0xFF707070;

    /** @return the mark for a room state, or null when the room has none. */
    private static String[] markSprite(int state) {
        return switch (state) {
            case DungeonMapScanner.STATE_CLEARED, DungeonMapScanner.STATE_GREEN -> CHECK;
            case DungeonMapScanner.STATE_FAILED -> CROSS;
            case DungeonMapScanner.STATE_UNOPENED -> QUESTION;
            default -> null;
        };
    }

    private static void drawSprite(GuiGraphicsExtractor graphics, String[] rows, float cx, float cy, float size, int color) {
        com.killer560.hub.hud.GuiRects rects = com.killer560.hub.hud.GuiRects.begin(graphics);
        drawSprite(rects, rows, cx, cy, size, color);
        rects.submit();
    }

    /** The runs of one sprite into a batch: one GUI element instead of one per run (a checkmark is about a dozen). */
    private static void drawSprite(com.killer560.hub.hud.GuiRects graphics, String[] rows, float cx, float cy, float size,
                                   int color) {
        int h = rows.length;
        int w = rows[0].length();
        float unit = size / w;
        float x0 = cx - size / 2f;
        float y0 = cy - h * unit / 2f;
        for (int r = 0; r < h; r++) {
            String row = rows[r];
            int c = 0;
            while (c < w) {
                if (row.charAt(c) != '#') {
                    c++;
                    continue;
                }
                int start = c;
                while (c < w && row.charAt(c) == '#') {
                    c++;
                }
                int ry0 = Math.round(y0 + r * unit);
                int ry1 = Math.max(ry0 + 1, Math.round(y0 + (r + 1) * unit));
                int rx0 = Math.round(x0 + start * unit);
                int rx1 = Math.max(rx0 + 1, Math.round(x0 + c * unit));
                graphics.fill(rx0, ry0, rx1, ry1, color);
            }
        }
    }

    /**
     * Room text size per map unit at Font Scale 1, and the smallest it is shrunk to: the "Map Text Scale" default 1 and its
     * "Limit Room Name Size" floor 0.39. The text is as big as it can be up to that and shrinks only to fit the room.
     */
    public static final float LABEL_SCALE = 1f;
    public static final float LABEL_MIN_SCALE = 0.39f;

    /** One room's text label, in map units so the same cache serves the HUD and the full-screen map. */
    private record Label(String[] lines, int maxWidth, int color, float boxW, float boxH, float cx, float cy,
                         int fill) {
    }

    /**
     * Whether text in {@code text} would be hard to read on a room filled with {@code fill}: measured by perceived
     * brightness (0.299/0.587/0.114 weighting), a problem within a quarter of the range, since every color is his to change.
     */
    private static boolean lowContrast(int text, int fill) {
        return Math.abs(luminance(text) - luminance(fill)) < 0.25;
    }

    private static double luminance(int argb) {
        return (0.299 * ((argb >> 16) & 0xFF) + 0.587 * ((argb >> 8) & 0xFF) + 0.114 * (argb & 0xFF)) / 255.0;
    }

    private static final List<Label> LABEL_CACHE = new ArrayList<>();
    private static int labelTick = Integer.MIN_VALUE;
    private static int labelGeneration = Integer.MIN_VALUE;
    private static int labelStyle = -1;
    /** Whether the cache was built for the map-item-only map: the Interactive Map draws the full scan in the same tick. */
    private static boolean labelHide = false;

    /** Rebuilt at most once a tick: nothing a label depends on (map state, found secrets, room identity) changes more often. */
    private static List<Label> labels(int style, Font font) {
        int tick = LiveMapFeature.tickCount();
        int generation = LiveMapFeature.resetGeneration();
        boolean hide = hideUnrevealed();
        if (tick == labelTick && generation == labelGeneration && style == labelStyle && hide == labelHide) {
            return LABEL_CACHE;
        }
        labelTick = tick;
        labelGeneration = generation;
        labelStyle = style;
        labelHide = hide;
        LABEL_CACHE.clear();
        for (LiveMapFeature.RoomGroup group : MapInference.rooms()) {
            RoomEntry entry = group.entry;
            List<String> lines;
            if (style >= 3 && bloodLabelled(group)) {
                // The Blood Room is labeled "Blood" in both styles, known by its blood door even before it is opened or identified.
                lines = new ArrayList<>(List.of("Blood"));
            } else if (entry == null || !identityRevealed(group)) {
                continue; // unidentified (or, on the legit map, still-unopened) rooms only get a checkmark
            } else {
                lines = labelLines(style, roomType(group), group.nameLines, entry.secrets, secretsText(group), true);
            }
            if (lines.isEmpty()) {
                continue;
            }
            int maxWidth = lines.stream().mapToInt(font::width).max().orElse(0);
            float[] box = drawnLabelBox(group);
            // A scanned room never entered (Funny Map) is named in a dimmer gray than one entered but not cleared.
            int textColor = markState(group) == DungeonMapScanner.STATE_UNOPENED && visibleState(group) != DungeonMapScanner.STATE_UNOPENED
                    && !LiveMapConfig.getInstance().noammStyle() ? NEVER_ENTERED_TEXT : stateColor(visibleState(group));
            LABEL_CACHE.add(new Label(lines.toArray(new String[0]), maxWidth,
                    textColor, box[2], box[3], box[0], box[1],
                    roomColor(group, LiveMapConfig.getInstance())));
        }
        return LABEL_CACHE;
    }

    /** A predicted room's certain tiles plus the painted tiles of the map's own room around each (an unidentified room, or one of the same name), so its text centers on the whole room; the certain tiles alone when the join would exceed the room's shape. */
    static int[] knownTiles(int[] certain, String name) {
        com.killer560.hub.roomdatabase.RoomEntry entry = com.killer560.hub.roomdatabase.RoomDatabase.lookupByName(name);
        java.util.Set<Integer> set = new java.util.TreeSet<>();
        for (int t : certain) {
            set.add(t);
            int gid = LiveMapFeature.groupIdAt(t);
            LiveMapFeature.RoomGroup g = gid >= 0 ? LiveMapFeature.groupsView().get(gid) : null;
            if (g != null && (g.entry == null || g.entry.name == null || g.entry.name.equals(name))) {
                for (int u : g.tiles) {
                    if (cellRevealed(u)) {
                        set.add(u);
                    }
                }
            }
        }
        if (entry != null && set.size() > com.killer560.hub.roomdatabase.RoomDatabase.shapeTileCount(entry.shape)) {
            return certain;
        }
        return set.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * {@link #labelBox} over the room's tiles the map actually paints (all when it paints none), so the text never lands on
     * an undrawn tile, including the tiles {@link MapInference} paints as this room before the world scan fills them in.
     */
    private static float[] drawnLabelBox(LiveMapFeature.RoomGroup group) {
        int n = 0;
        int[] shown = new int[group.tiles.length + 3]; // a shape is at most four tiles, one of them seen
        for (int t : group.tiles) {
            if (cellRevealed(t)) {
                shown[n++] = t;
            }
        }
        int[] inferred = MapInference.current().cell();
        int gid = group.tiles.length == 0 || inferred.length == 0 || !isRevealed(group) ? -1
                : LiveMapFeature.groupIdAt(group.tiles[0]);
        int g = LiveMapFeature.GRID;
        for (int t = 0; gid >= 0 && t < inferred.length && n < shown.length; t += 2) {
            if (inferred[t] == gid && (t / g) % 2 == 0) {
                shown[n++] = t;
            }
        }
        return labelBox(n == 0 ? group.tiles : java.util.Arrays.copyOf(shown, n));
    }

    /** Test hook: where the live map writes the name of the room called {@code name} ({@link #labelBox} format), or null when no room group has that name. */
    public static float[] testGroupLabelBox(String name) {
        for (LiveMapFeature.RoomGroup g : LiveMapFeature.groupsView()) {
            if (g.entry != null && name.equals(g.entry.name)) {
                return drawnLabelBox(g);
            }
        }
        return null;
    }

    /**
     * The text lines the live map writes on a room for a Room Labels style (2 secrets, 3 name, 4 name + secrets);
     * shared so the sim's map designer writes the same lines.
     *
     * @param hideSpecialNames the live map writes no name on an Entrance, Fairy or Blood room; the designer keeps
     *                         them (false) because there the name is how a placed room is told apart
     * @param secretsText      the "found/total" line, already worked out by the caller
     */
    public static List<String> labelLines(int style, String type, String[] nameLines, int secrets,
                                          String secretsText, boolean hideSpecialNames) {
        List<String> lines = new ArrayList<>();
        if (style == 2) {
            lines.add(secretsText);
            return lines;
        }
        if (hideSpecialNames && (type.equals("ENTRANCE") || type.equals("FAIRY") || type.equals("BLOOD"))) {
            return lines; // The reference renderName: no names on Entrance, Fairy or Blood.
        }
        java.util.Collections.addAll(lines, nameLines);
        if (style == 4 && secrets > 0) {
            lines.add(secretsText);
        }
        return lines;
    }

    /** The secrets line of a room nobody has opened: {@code 0/N}, or a bare {@code 0} for a room with no secrets. */
    public static String unvisitedSecretsText(int secrets) {
        return secrets <= 0 ? "0" : "0/" + secrets;
    }

    /** The color the live map writes an unopened room's text in. */
    public static int unopenedTextColor() {
        return stateColor(DungeonMapScanner.STATE_UNOPENED);
    }

    /** Whether the live map would put a shadow under text of this color on this fill (Text Shadow setting or low contrast), so the designer's labels match. */
    public static boolean labelShadow(LiveMapConfig cfg, int textColor, int fillColor) {
        return cfg.isTextShadow() || lowContrast(textColor, fillColor);
    }

    static String secretsText(LiveMapFeature.RoomGroup group) {
        RoomEntry entry = group.entry;
        if (entry == null || !identityRevealed(group)) {
            return "?";
        }
        return entry.secrets == 0 ? "0" : foundSecretsCount(group, LiveMapFeature.shownSecrets(entry.name)) + "/" + entry.secrets;
    }

    /** A room's secrets found (0 where {@link #secretsText} shows no "found/total"), his newest in it before that label shows them. */
    static int foundSecretsCount(LiveMapFeature.RoomGroup group) {
        return foundSecretsCount(group, group.entry == null ? -1 : LiveMapFeature.foundSecrets(group.entry.name));
    }

    private static int foundSecretsCount(LiveMapFeature.RoomGroup group, int found) {
        RoomEntry entry = group.entry;
        if (entry == null || entry.secrets <= 0 || !identityRevealed(group)) {
            return 0;
        }
        if (visibleState(group) == DungeonMapScanner.STATE_GREEN) {
            found = entry.secrets;
        } else {
            // A teammate's own found-count (PartyInteropState, RELAY source) is monotonic within a run, so take whichever is higher; never regresses what we show.
            com.killer560.hub.interop.PartyInteropState.Fact<com.killer560.hub.interop.PartyInteropState.RoomSecrets> fact =
                    com.killer560.hub.interop.PartyInteropState.roomSecrets(entry.name);
            if (fact != null) {
                found = Math.max(found, fact.value().found());
            }
        }
        return found < 0 ? 0 : found;
    }

    /** Checkmarks / secrets / room names over the rooms. Style is
     *  {@code LiveMapConfig.ROOM_LABEL_NAMES}: 0 Off, 1 Checkmarks, 2 Secrets, 3 Room Name, 4 Name + Secrets. */
    static void drawLabels(GuiGraphicsExtractor graphics, Font font, int style, LiveMapConfig cfg,
                           float ox, float oy, float ppu) {
        if (style == 0) {
            return;
        }
        // Rooms with no database entry can only ever show a mark, whatever the style is.
        for (LiveMapFeature.RoomGroup group : MapInference.rooms()) {
            if (style != 1 && identityRevealed(group) && group.entry != null) {
                continue;
            }
            if (!isRevealed(group) || (!cfg.isFunnyMap() && unopenedBloodRoom(group))) {
                continue;
            }
            // The unopened Blood Room carries its "Blood" label (labels below) instead of a "?" under it.
            if (style >= 3 && unopenedBloodRoom(group)) {
                continue;
            }
            // A room Predictive Rooms names is drawn over by PredictedRoomsPainter; a "?" drawn here first showed through as a smudge behind the name.
            if (PredictedRoomsPainter.namesAny(group.tiles)) {
                continue;
            }
            float[] box = drawnLabelBox(group);
            drawMark(graphics, group, markState(group), cfg, ox, oy, ox + box[0] * ppu, oy + box[1] * ppu, ppu);
        }
        if (style == 1) {
            return;
        }
        for (Label label : labels(style, font)) {
            float want = LABEL_SCALE * cfg.getFontScale() * ppu;
            // A shadow whenever the name would otherwise blend into the room, whatever his Text Shadow setting says.
            boolean shadow = cfg.isTextShadow() || lowContrast(label.color, label.fill);
            drawFittedLines(graphics, font, label.lines, ox + label.cx * ppu, oy + label.cy * ppu,
                    label.boxW * ppu, label.boxH * ppu, want, label.color, shadow);
        }
    }

    /**
     * Room-name text, one word per line, scaled down until it fits a box and centered on it: the live map's own fitting rule,
     * shared with the sim's map designer.
     *
     * @param boxW  the room's width in screen pixels
     * @param boxH  the room's height in screen pixels
     * @param want  the scale the text would like to be at; it only ever shrinks from there, never below
     *              {@link #LABEL_MIN_SCALE}
     */
    public static void drawFittedLines(GuiGraphicsExtractor graphics, Font font, String[] lines, float cx,
                                       float cy, float boxW, float boxH, float want, int color, boolean shadow) {
        if (lines == null || lines.length == 0) {
            return;
        }
        int maxWidth = 0;
        for (String line : lines) {
            maxWidth = Math.max(maxWidth, font.width(line));
        }
        float fit = Math.min(boxW / Math.max(1, maxWidth), boxH / (lines.length * font.lineHeight));
        float scale = Math.max(LABEL_MIN_SCALE, Math.min(want, fit));
        graphics.pose().pushMatrix();
        graphics.pose().translate(cx, cy);
        graphics.pose().scale(scale, scale);
        int top = Math.round(-lines.length * font.lineHeight / 2f);
        for (int i = 0; i < lines.length; i++) {
            String s = lines[i];
            graphics.text(font, s, -font.width(s) / 2, top + i * font.lineHeight, color, shadow);
        }
        graphics.pose().popMatrix();
    }

    /**
     * A room's mark (see {@link MapMarks}). Custom Checkmark Sprite off: Hypixel's own, copied off the map item where
     * Hypixel drew it, else the built-in copy of its shapes at the label point. On: the mod's sprites or his own.
     */
    static void drawMark(GuiGraphicsExtractor graphics, LiveMapFeature.RoomGroup group, int state, LiveMapConfig cfg,
                         float ox, float oy, float cx, float cy, float ppu) {
        if (!cfg.isCustomCheckmarks() && state != DungeonMapScanner.STATE_DISCOVERED
                && MapMarks.drawHypixel(graphics, group, ox, oy, ppu)) {
            lastMarkSource = "hypixel-item";
            return;
        }
        drawSampleMark(graphics, state, cfg, cx, cy, ppu);
    }

    /** A mark centered on (cx, cy) without a map item to copy from: the built-in copy of Hypixel's shapes, or with
     *  Custom Checkmark Sprite on the mod's sprites or his own. The scheme editor's sample floor draws through here. */
    static void drawSampleMark(GuiGraphicsExtractor graphics, int state, LiveMapConfig cfg, float cx, float cy, float ppu) {
        float size = Math.max(6f, 10f * ppu);
        if (cfg.isCustomCheckmarks()) {
            MapMarks.Sprite user = cfg.getCheckmarkSource() == 1 ? MapMarks.userSprite(state) : null;
            MapMarks.Sprite sprite = user != null ? user : MapMarks.modSprite(state);
            if (sprite != null) {
                lastMarkSource = user != null ? "user" : "mod";
                MapMarks.drawSprite(graphics, sprite, cx, cy, size);
            }
            return;
        }
        String[] sprite = markSprite(state);
        if (sprite != null) {
            lastMarkSource = "hypixel-builtin";
            drawSprite(graphics, sprite, cx, cy, size,
                    state == DungeonMapScanner.STATE_UNOPENED ? 0xFF1A1A1A : stateColor(state));
        }
    }

    /** Test hook: which kind of mark the last {@link #drawMark} drew ("hypixel-item", "hypixel-builtin", "mod", "user"). */
    private static volatile String lastMarkSource = "";

    public static String lastMarkSource() {
        return lastMarkSource;
    }

    /** How opaque a teammate head's class-color ring is: faint, so it reads as a tint around the head, not a frame. */
    static final int CLASS_RING_ALPHA = 0x90;
    /** Test hook: the last class ring drawn around a head (ARGB), 0 for none yet. */
    private static volatile int lastClassRing = 0;

    public static int lastClassRing() {
        return lastClassRing;
    }

    /** A player head's size in map units at Player Marker Size 1 (the 12). */
    static final int HEAD_UNITS = 12;

    /** His own marker's fill. Unchanged green; what keeps it off a green room is the contrast outline below. */
    static final int SELF_MARKER_COLOR = 0xFF55FF55;
    /** Outline thickness of an arrow / heading tick, in marker units (one unit = one skin pixel on a head). */
    private static final float MARKER_OUTLINE = 1f;
    /** Sub-rows per unit a triangle is filled at, so a one-unit outline stays one unit at any rotation. */
    private static final int TRI_RES = 2;

    /** One player marker. {@code markerScale} multiplies the icon size so the full-screen map keeps its fixed 8px icons while the HUD scales them with the map.
     *  <p>
     *  With Player Heads on, a player whose skin is known ({@link MapHeads}) is drawn as their face turned so the TOP of the
     *  head points where they face; anyone else keeps the arrow. {@link InteractiveMapFeature#players} only takes vouched
     *  teammates, so no mob gets a head. Every arrow and tick has a solid outline contrasting with its fill ({@link #outlineFor}).
     *  @return whether {@code (mouseX, mouseY)} is over this marker. */
    static boolean drawMarker(GuiGraphicsExtractor graphics, Font font, InteractiveMapFeature.MapPlayer mp,
                              LiveMapConfig cfg, float ox, float oy, float ppu, float markerScale,
                              boolean classColours, boolean showName, double mouseX, double mouseY) {
        float x = ox + (float) worldToUnits(mp.worldX()) * ppu;
        float y = oy + (float) worldToUnits(mp.worldZ()) * ppu;
        int size = Math.max(5, Math.round(8 * cfg.getIconScale() * markerScale));
        DungeonClass cls = mp.dungeonClass();
        float yaw = mp.self() ? selfYaw() : mp.yaw();
        int fillColor = mp.self() ? SELF_MARKER_COLOR : (classColours && cls != null ? cls.color() : 0xFFFFFFFF);

        net.minecraft.world.entity.player.PlayerSkin skin =
                (mp.self() ? cfg.isPlayerHeads() : cfg.teammateHeads()) ? MapHeads.skinFor(mp) : null;
        if (mp.self() && cfg.noammStyle()) {
            float pointer = Math.max(5f, SELF_POINTER_UNITS * cfg.getIconScale() * markerScale);
            size = Math.round(pointer);
            drawSelfPointer(graphics, x, y, pointer, yaw);
        } else if (skin != null) {
            // The head is 12 map pixels with a 1px black frame (MapRenderer.drawPlayerHead), half again the arrow's 8, so the face tells who it is.
            size = Math.max(5, Math.round(HEAD_UNITS * cfg.getIconScale() * markerScale));
            // A teammate's head gets a translucent ring in his class color outside its black edge.
            int ring = !mp.self() && classColours && cls != null ? (CLASS_RING_ALPHA << 24) | (cls.color() & 0xFFFFFF) : 0;
            drawHead(graphics, skin, x, y, size, yaw, ring);
        } else {
            graphics.pose().pushMatrix();
            graphics.pose().translate(x, y);
            graphics.pose().rotate((float) Math.toRadians(headRotationDegrees(yaw)));
            drawArrow(graphics, Math.round(size * 0.9f), fillColor);
            graphics.pose().popMatrix();
        }

        if (showName) {
            // The "Player Name Scale" 0.5, under the marker (MapConfig.kt line 33, MapRenderer.kt line 300).
            float nameScale = 0.5f * cfg.getIconScale();
            graphics.pose().pushMatrix();
            graphics.pose().translate(x, y + size / 2f + 2);
            graphics.pose().scale(nameScale, nameScale);
            int nameColor = classColours && cls != null ? cls.color() : cfg.color(MapThemes.PLAYER_NAME);
            graphics.text(font, mp.name(), -font.width(mp.name()) / 2, 0, nameColor, true);
            graphics.pose().popMatrix();
        }
        return Math.abs(mouseX - x) <= size / 2f + 1 && Math.abs(mouseY - y) <= size / 2f + 1;
    }

    /** A {@code size}-unit face (skin face + hat layer) centered on {@code (x, y)}, framed by a one-unit black edge and turned by the arrow's rotation ({@link #headRotationDegrees}): facing north the head is upright. No arrow or tick is drawn. */
    private static void drawHead(GuiGraphicsExtractor graphics, net.minecraft.world.entity.player.PlayerSkin skin,
                                 float x, float y, int size, float yaw, int ring) {
        float half = size / 2f;
        graphics.pose().pushMatrix();
        try {
            graphics.pose().translate(x, y);
            graphics.pose().rotate((float) Math.toRadians(headRotationDegrees(yaw)));
            graphics.pose().translate(-half, -half);
            if (ring != 0) {
                graphics.fill(-2, -2, size + 2, size + 2, ring);
                lastClassRing = ring;
            }
            graphics.fill(-1, -1, size + 1, size + 1, 0xFF000000);
            net.minecraft.resources.Identifier texture = skin.body().texturePath();
            float scale = size / 8.0f;
            graphics.pose().scale(scale, scale);
            graphics.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, texture, 0, 0, 8f, 8f, 8, 8, 64, 64);
            graphics.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, texture, 0, 0, 40f, 8f, 8, 8, 64, 64);
        } finally {
            graphics.pose().popMatrix();
        }
    }

    /** The NoammAddons style's own marker: the vanilla map's green pointer, this many map units square at Player Marker Size 1. */
    static final float SELF_POINTER_UNITS = 9.5f;
    private static final net.minecraft.resources.Identifier SELF_POINTER =
            net.minecraft.resources.Identifier.withDefaultNamespace("textures/map/decorations/frame.png");
    /** Test hook: the size the pointer was last drawn at, 0 for never. */
    private static volatile float lastSelfPointer = 0;

    public static float lastSelfPointer() {
        return lastSelfPointer;
    }

    /** The 8x8 pointer texture, {@code size} units square, centered on {@code (x, y)} with its tip where he faces. */
    private static void drawSelfPointer(GuiGraphicsExtractor graphics, float x, float y, float size, float yaw) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(x, y);
        graphics.pose().rotate((float) Math.toRadians(headRotationDegrees(yaw)));
        graphics.pose().scale(size / 8f, size / 8f);
        graphics.blit(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, SELF_POINTER, -4, -4, 0f, 0f, 8, 8, 8, 8, 8, 8,
                0xFF00FF00);
        graphics.pose().popMatrix();
        lastSelfPointer = size;
    }

    /** What the map draws for the player himself, upright, centered on {@code (cx, cy)} and {@code size} units square:
     *  his head with Player Heads on and his skin known, else the arrow in {@link #SELF_MARKER_COLOR}. The Interactive
     *  Map's "You" legend row. */
    static void drawSelfIcon(GuiGraphicsExtractor graphics, float cx, float cy, int size) {
        if (LiveMapConfig.getInstance().noammStyle()) {
            drawSelfPointer(graphics, cx, cy, size, 180f);
            return;
        }
        net.minecraft.world.entity.player.PlayerSkin skin = LiveMapConfig.getInstance().isPlayerHeads() ? MapHeads.selfSkin() : null;
        if (skin != null) {
            drawHead(graphics, skin, cx, cy, size, 180f, 0);
            return;
        }
        graphics.pose().pushMatrix();
        graphics.pose().translate(cx, cy);
        drawArrow(graphics, size, SELF_MARKER_COLOR);
        graphics.pose().popMatrix();
    }

    /** His own heading for this frame: the tick yaw eased by the frame's partial tick the way the camera is, so a fast spin turns the head with the view instead of in 20 Hz steps. */
    static float selfYaw() {
        net.minecraft.client.player.LocalPlayer p = net.minecraft.client.Minecraft.getInstance().player;
        return p == null ? 0f : lerpYaw(p.yRotO, p.getYRot(), net.minecraft.client.Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false));
    }

    /** {@code prev} to {@code cur} by {@code t}, the short way round. */
    static float lerpYaw(float prev, float cur, float t) {
        return prev + net.minecraft.util.Mth.wrapDegrees(cur - prev) * t;
    }

    /** The turn, in degrees clockwise on screen, that points a marker's local -y (the arrow's tip, the head's top)
     *  where a player with this Minecraft yaw faces on the north-up map: yaw 180 (north) is 0, yaw 270 (east) 90. */
    public static float headRotationDegrees(float yaw) {
        return 180f + yaw;
    }

    /** Map marker pointing toward local -y (rotated to the player's heading by the caller): a plain triangle, width
     *  non-decreasing from the tip to a flat back edge. Two solid triangles, an outline triangle {@link #MARKER_OUTLINE} unit
     *  bigger on every side and then the fill (thin side strips broke up under rotation and left no edge on a green room). */
    public static void drawArrow(GuiGraphicsExtractor graphics, int size, int color) {
        int half = Math.max(3, size / 2);
        outlinedTriangle(graphics, -half, half, color);
    }

    /** A filled triangle from {@code tipY} (point, x = 0) down to a flat edge at {@code baseY}, half as wide as it is
     *  tall on each side, inside a solid outline {@link #MARKER_OUTLINE} unit thick on all three sides. */
    private static void outlinedTriangle(GuiGraphicsExtractor graphics, float tipY, float baseY, int color) {
        float t = MARKER_OUTLINE;
        // Offsetting the two slanted sides (half-angle atan(0.5)) outward by t moves the point by t / sin = t * sqrt 5.
        fillTriangle(graphics, tipY - t * 2.2360680f, baseY + t, outlineFor(color));
        fillTriangle(graphics, tipY, baseY, color);
    }

    /** Rows of a point-up triangle at {@link #TRI_RES} sub-rows per unit, equal-width rows merged into one fill (every GUI fill costs a render-state element; docs/LESSONS.md "Every GUI fill"). Full-width rows abut, so there are no gaps under rotation. */
    private static void fillTriangle(GuiGraphicsExtractor graphics, float tipY, float baseY, int color) {
        int top = Math.round(tipY * TRI_RES);
        int bottom = Math.round(baseY * TRI_RES);
        if (bottom <= top) {
            return;
        }
        graphics.pose().pushMatrix();
        graphics.pose().scale(1f / TRI_RES, 1f / TRI_RES);
        // The rows as one render-state element (hud/GuiRects: same fills, same order, same pixels).
        com.killer560.hub.hud.GuiRects rows = com.killer560.hub.hud.GuiRects.begin(graphics);
        int runStart = top;
        int runW = -1;
        for (int r = top; r < bottom; r++) {
            // Half-width = half the distance from the point, at the row's middle; never less than one sub-unit.
            int w = Math.max(1, Math.round((r + 0.5f - tipY * TRI_RES) * 0.5f));
            if (w != runW) {
                if (runW > 0) {
                    rows.fill(-runW, runStart, runW, r, color);
                }
                runStart = r;
                runW = w;
            }
        }
        rows.fill(-runW, runStart, runW, bottom, color);
        rows.submit();
        graphics.pose().popMatrix();
    }

    /** Black around a light fill, white around a dark one: whatever color a room is (every room color is a picker), it cannot match both, so the marker always has an edge. */
    static int outlineFor(int fill) {
        int r = (fill >> 16) & 0xFF;
        int g = (fill >> 8) & 0xFF;
        int b = fill & 0xFF;
        float luma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f;
        return luma < 0.4f ? 0xFFFFFFFF : 0xFF000000;
    }

    /** A small circle at each queued etherwarp hop ({@link com.killer560.hub.livemap.autoclear.ClearExecutor#plannedHopPositions()}), in order, with a line joining consecutive hops, in the theme accent. Gated on {@link LiveMapConfig#isShowEtherwarpPath()}. */
    static void drawEtherwarpPath(GuiGraphicsExtractor graphics, LiveMapConfig cfg, float ox, float oy, float ppu) {
        if (!cfg.isShowEtherwarpPath()) {
            return;
        }
        List<Vec3> hops = com.killer560.hub.livemap.autoclear.ClearExecutor.plannedHopPositions();
        if (hops.isEmpty()) {
            return;
        }
        final int lineColor = ThemeAccent.light(0xB4FFA500);
        final int dotColor = ThemeAccent.light(0xFFFFA500);
        final int dotOutline = 0xFF000000;
        float prevX = 0f;
        float prevY = 0f;
        boolean hasPrev = false;
        for (Vec3 hop : hops) {
            float x = ox + (float) worldToUnits(hop.x) * ppu;
            float y = oy + (float) worldToUnits(hop.z) * ppu;
            if (hasPrev) {
                drawLineSegment(graphics, prevX, prevY, x, y, lineColor);
            }
            fillCircle(graphics, Math.round(x), Math.round(y), 3, dotColor, dotOutline);
            prevX = x;
            prevY = y;
            hasPrev = true;
        }
    }

    /** A small filled circle (scanline fill via {@code fill()} rects, as {@code GuiGraphicsExtractor} has no round primitive) with a 1px darker ring so it reads on any room color. */
    private static void fillCircle(GuiGraphicsExtractor graphics, int cx, int cy, int radius, int argb, int outlineArgb) {
        for (int dy = -radius - 1; dy <= radius + 1; dy++) {
            int outerDx = (int) Math.round(Math.sqrt(Math.max(0, (radius + 1) * (radius + 1) - dy * dy)));
            graphics.fill(cx - outerDx, cy + dy, cx + outerDx + 1, cy + dy + 1, outlineArgb);
        }
        for (int dy = -radius; dy <= radius; dy++) {
            int dx = (int) Math.round(Math.sqrt(Math.max(0, radius * radius - dy * dy)));
            graphics.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, argb);
        }
    }

    /** A 1px line between two screen points, stepped in ~2px dabs ({@code horizontalLine}/{@code verticalLine} are axis-only). */
    private static void drawLineSegment(GuiGraphicsExtractor graphics, float x1, float y1, float x2, float y2, int argb) {
        double dist = Math.hypot(x2 - x1, y2 - y1);
        int steps = Math.max(1, (int) Math.ceil(dist / 2.0));
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            int px = Math.round(x1 + (x2 - x1) * t);
            int py = Math.round(y1 + (y2 - y1) * t);
            graphics.fill(px, py, px + 1, py + 1, argb);
        }
    }
}
