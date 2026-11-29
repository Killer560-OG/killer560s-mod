package com.killer560.hub.livemap;

import com.killer560.hub.dungeonclass.DungeonClass;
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
 * The one dungeon-map painter, shared by the {@link InteractiveMapScreen} and the
 * {@link LiveMapFeature.LiveMapHudElement} HUD.
 * <p>
 * killer560, 2026-09-17 (screenshots {@code 14.17.05} = ours vs {@code 14.18.46} = the real held map): the HUD map
 * "does not look like the real dungeon map" - it drew every room the same gray on a uniform 8px grid with a 1px inset
 * on all four sides, so rooms, corridors and gaps were all the same size and nothing ever touched anything. Only the
 * interactive map had the real layout, so that painter was pulled out here and the HUD now calls it too.
 * <p>
 * Geometry is the {@code MapRenderer.renderRooms}/{@code drawRoomConnector}: a room is 16 units, the gap
 * between two rooms is 4 units, and a connector starts at exactly {@code +roomSize} so it is flush with both rooms
 * (nothing is ever inset). The whole 11x11 grid is therefore {@link #MAP_UNITS} units square. Everything here works
 * in those units and is placed by an (origin, units-per-pixel) pair, so the same code draws a 116px HUD map and a
 * zoomed full-screen one.
 * <p>
 * Room types come from the real map's own bytes: /{@code DoorType.kt} decode Hypixel's
 * {@code MapColor} ids (63/85 normal, 30 entrance, 66 puzzle, 62 trap, 74 miniboss, 82 fairy, 18 blood, 119 wither
 * door). The default COLORS they are drawn in are ones since 2026-10-19 (killer560:
 * "ours should essentially match that style"), Blood excepted - see {@link MapThemes#REAL}; a Custom scheme recolors
 * any of them.
 * A plain door takes the color of its most interesting neighboring room (
 * The reference {@code doorColor}) - that is why corridors on the real map are the same brown as the rooms they join.
 */
public final class MapPainter {

    /** 6 rooms of 16 units + 5 gaps of 4 units. */
    static final int MAP_UNITS = 116;

    /**
     * Room slots, {@code {across, down}}, of the grid each Catacombs floor is generated on.
     *
     * <p>killer560 (2026-10-04): "It should always have the same outline, it should auto know the scale based on
     * the floor I am playing to adjust that. It shouldn't do this weird fill in and shrink in real dungeons." The
     * map used to zoom to the bounding box of the rooms REVEALED so far ({@code autoFit}/{@code panelUnits}, removed
     * here), so the box changed shape and the rooms shrank every time a far room came into view. The scale now
     * comes from the floor alone and is fixed from the moment the run starts.
     *
     * <p>Where the numbers come from. {@link DungeonMapScanner#calibrate}'s per-floor start corners (the
     * {@code MapUtils}) put the Entrance at 4x4 (corner 22,22), Floor 1 at 4 across by 5 down (22,11), and Floors
     * 2-3 at 5x5 (11,11); everything above that is the 16px-room map, i.e. a 6-wide grid. {@code FloorSizeLog}'s
     * fully-revealed samples from his own runs agree (E 4x4, F1 4x5, F2/F3 5x5, F4 6x5, F5-F7 and M7 6x6) and
     * settle F4's 6 across by 5 down. Master Mode floors are the same grid as the floor of the same number - the
     * scanner's {@code floorNumber()} already calibrates M1 exactly like F1. Hypixel always lays a floor out from
     * the dungeon's north-west corner, so a small floor occupies slots {@code 0..across-1, 0..down-1}.
     *
     * <p>The sim reports M7 ({@link com.killer560.hub.secrets.DungeonState#getFloor}) and its generator lays
     * every floor out anywhere on the full 6x6 ({@code SimFloorGen.ROOM_GRID}), so the map fits a sim floor to its
     * published extent instead ({@link #gridExtent}). Unknown or unparseable floor: 6x6, the largest, so nothing
     * can fall outside it.
     */
    public static int[] floorRooms(String floor) {
        char last = floor == null || floor.isEmpty() ? ' ' : floor.charAt(floor.length() - 1);
        return switch (floor != null && floor.equals("E") ? 0 : Character.isDigit(last) ? last - '0' : -1) {
            case 0 -> new int[]{4, 4};
            case 1 -> new int[]{4, 5};
            case 2, 3 -> new int[]{5, 5};
            case 4 -> new int[]{6, 5};
            default -> new int[]{6, 6};
        };
    }

    /** Map units a run of {@code rooms} room slots covers: rooms of 16 with 4-unit gaps between them. */
    private static int roomsToUnits(int rooms) {
        return rooms * (ROOM_UNITS + GAP_UNITS) - GAP_UNITS;
    }

    /** Room slots {@code {across, down}} of the floor being played - {@link #floorRooms} of the current floor. */
    static int[] currentFloorRooms() {
        return floorRooms(com.killer560.hub.secrets.DungeonState.getFloor());
    }

    /**
     * The part of the 6x6 room grid the map shows, in map units: {@code {startX, startZ, unitsX, unitsZ}}.
     *
     * <p><b>On Hypixel:</b> the floor's own grid from its north-west corner ({@link #floorRooms}). It is widened
     * only by a room the vanilla map ITEM shows outside it, which would mean the table is wrong for some floor.
     * Until 2026-10-07 it was also widened by any room the WORLD SCAN or a teammate reported outside it, and that is
     * exactly what broke small floors (killer560, 2026-10-07: "the map doesn't rescale very well for other floors").
     * Floor 1's boss arena (Bonzo's, x &gt; -71, z &gt; -39) stands in room slots (4..5, 5) of the 6x6 footprint;
     * the block scan read its roof as two ROOM tiles, the grid widened to 6x6 to take them in, and the real 4x5
     * floor sat in the top-left two thirds of the frame with two brown "rooms" floating at the bottom right. The
     * scan no longer looks outside the floor's grid ({@code LiveMapFeature.scan}), and nothing but the map item may
     * widen it.
     *
     * <p><b>In the sim:</b> the sim reports M7 but lays out every floor size on the full 6x6, anywhere in it. The
     * whole floor is published at once ({@code LiveMapFeature.publishSimFloor}), so its measured bounding box is
     * known exactly from the start and is used instead - an F1-sized sim floor fills the frame like a real F1.
     * A single room is published with the whole 6x6 as its extent instead (killer560, 2026-10-07: "if it is only a
     * single room on the map for sim, then have it at the normal F7 scale size"), so it draws at F7's cell size in
     * its own slot rather than blown up to fill the frame.
     */
    static int[] gridExtent(java.util.List<LiveMapFeature.RoomGroup> groups) {
        int[] sim = LiveMapFeature.simRoomExtent();
        int x0;
        int z0;
        int x1;
        int z1;
        if (sim != null && com.killer560.hub.roomsim.SimState.isActive()) {
            x0 = sim[0];
            z0 = sim[1];
            x1 = sim[2];
            z1 = sim[3];
        } else {
            int[] rooms = currentFloorRooms();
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

    /** A teammate's report of a cell outside this floor's grid: an older scan of a boss arena (see
     *  {@link #gridExtent}). Not drawn - it would land outside the fitted map. */
    private static boolean outsideFloor(int idx) {
        return !insideExtent(gridExtent(LiveMapFeature.groupsView()), idx);
    }

    /**
     * How to draw the floor's grid inside the fixed {@link #MAP_UNITS}-square outline:
     * {@code {scale, offsetUnitsX, offsetUnitsY}}.
     *
     * <p>{@code scale} blows the shown part of the grid ({@link #gridExtent}) up until its long side fills the
     * outline (1 on a 6x6 floor, about 1.5 on the Entrance's 4x4); the offsets, in the floor's own units, center the
     * short side and shift a part that does not start at slot 0 (a sim floor) back to the outline's corner. Multiply
     * the pixels-per-unit by the scale and add the offsets times that ppu to the origin, and every drawing call
     * stays untouched.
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
     * killer560, 2026-09-20: "the map the legit version should have is the non funnymap style where it only shows
     * opened rooms"; 2026-10-15: "For dungeon map by default it should only display what is on the normal handheld
     * map meaning rooms you have already opened. It should not be able to scan to see what rooms there are. Funnymap
     * the toggle should be in cheat version only and that means it scans for rooms." So on BOTH jars the Dungeon Map
     * paints a cell only when the vanilla dungeon map item has data for it - our own world block scan and the room
     * database are ignored for DRAWING (they keep running: the solvers, Secret Waypoints and room names all still need
     * {@code LiveMapFeature.currentRoomEntry()}, which is about the room you are standing in, not a reveal). Only the
     * cheat build's Funny Map ({@link LiveMapConfig#isFunnyMap()}) draws the scanned floor, and the Interactive Map
     * (cheat) always does ({@link #beginFullScan}).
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

    // ------------------------------------------------------------------------------- what the map item has revealed

    /** p3sim.net has no dungeon map item at all, so the strict reveal-only rule above would leave the map
     *  permanently blank there. It is a practice site, not Hypixel, so the world scan still drives what
     *  {@link #cellRevealed}/{@link #visibleState} allow onto the Interactive Map and the pathfinders that
     *  read through it - same carve-out {@code SkyblockGate.isP3Sim} already makes for the Skyblock gate.
     *  Package-visible (not {@code private}) so {@link LiveMapFeature.LiveMapHudElement} can reuse this same
     *  server-IP test for its own, separate p3sim rule (killer560: hide the Dungeon Map HUD on p3sim, same
     *  as a boss room) instead of a second copy of the check. */
    /** The ServerData the cached answer was computed for; a different one recomputes. */
    private static net.minecraft.client.multiplayer.ServerData p3SimCachedFor;
    private static boolean p3SimCached;

    /**
     * Whether the current server is p3sim.
     *
     * <p>Cached on the server object. This is called from {@code hideUnrevealed}, which the cell painter asks
     * per cell - up to 121 times a frame - and each call was {@code getCurrentServer} plus a
     * {@code toLowerCase} allocation plus a {@code contains}. The answer cannot change without the server
     * changing, and comparing the ServerData reference catches that exactly.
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
        // The dungeon SIM is exempt while it has no map item, exactly as p3sim is: the map only draws what the vanilla
        // map ITEM has revealed, and a singleplayer sim has none, so the scanner is never calibrated, every cell reads
        // as undiscovered and the map would simply be blank. Nothing is being revealed early: the floor is one the mod
        // built itself and he drew or generated. A sim that DOES hold a dungeon map in slot 9 is read like Hypixel.
        return !com.killer560.hub.roomsim.SimState.isActive() || DungeonMapScanner.hasMapItem();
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
     * A room he has not been in yet, which Darken Unexplored darkens. On the map-item map that is a gray "?" room the
     * map shows as unopened; on Funny Map it is any room the map item does not show as opened yet, drawn in its real
     * color. With no map item to ask (the sim, p3sim) nothing is known to be unexplored.
     * <p>killer560, 2026-10-15: "Darken Unexplored does not work." It darkened only rooms in the UNDISCOVERED state,
     * and those are exactly the rooms the map never draws; and on the cheat jar every scanned room was promoted to
     * discovered first, so the slider could not reach a single drawn pixel.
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
     * killer560, 2026-10-19: "sometimes, after entering a room, it takes a while for the map to fill in the new
     * split-off part of that room." The map drew a room's tiles only as the map item showed them, and Hypixel redraws the
     * map item on its own schedule: the tile he walked into showed at once, the rest of the room up to a few seconds
     * later. The room he is standing in is a room he has opened - he can see all of it - so its tiles (as the world scan
     * groups them, which is what this map's rooms are) are drawn opened from the tick he is inside its walls. The map item
     * still decides everything else.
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
        return standing >= 0 && java.util.Arrays.stream(group.tiles).anyMatch(t -> t == standing);
    }

    /** Map state of a whole room: the most progressed of its tiles, the way the reference merges a {@code UniqueRoom}.
     *  {@code STATE_UNDISCOVERED} means "do not draw this room". */
    static int visibleState(LiveMapFeature.RoomGroup group) {
        // The sim has no map item for the scanner to read, so a failed sim puzzle could never turn its room
        // red the way a failed real one does. The sim says so directly instead - see SimRoomState. Checked
        // first because it is an answer about THIS room, not a fallback for a missing map.
        if (com.killer560.hub.roomsim.SimState.isActive() && group.entry != null) {
            int simState = com.killer560.hub.roomsim.SimRoomState.stateFor(group.entry.name);
            if (simState >= 0) {
                return simState;
            }
        }
        if (!DungeonMapScanner.isCalibrated()) {
            // Before the map item exists (start of a run, boss, p3sim): the legit map has nothing to show.
            return hideUnrevealed() ? DungeonMapScanner.STATE_UNDISCOVERED : DungeonMapScanner.STATE_DISCOVERED;
        }
        int best = bestTileState(group);
        if (best >= DungeonMapScanner.STATE_UNOPENED && isStandingRoom(group)) {
            return DungeonMapScanner.STATE_DISCOVERED; // he is inside it: opened, whether or not the map item says so yet
        }
        // killer560, 2026-09-20 (screenshot 14.52.05, cheat build): "it still isn't properly showing each room as
        // gray - some still have question marks" - two teammates were standing INSIDE a room our own world scan had
        // long since marked visited, yet it kept drawing gray with "?" because the held map's own byte for it was
        // still STATE_UNOPENED, not STATE_UNDISCOVERED - the old check here only forgave UNDISCOVERED, so a room the
        // map item is merely slow to redraw as opened stayed stuck behind its stale "?" even on the cheat build. Any
        // world-scanned tile (grid[] != UNKNOWN, i.e. we resolved a real roof height there) proves the room is open,
        // whatever the map item currently says - the legit build still never takes this branch (hideUnrevealed()).
        if (!hideUnrevealed() && best >= DungeonMapScanner.STATE_UNOPENED
                && java.util.Arrays.stream(group.tiles).anyMatch(LiveMapFeature::isWorldScanned)) {
            return DungeonMapScanner.STATE_DISCOVERED;
        }
        return best;
    }

    static boolean isRevealed(LiveMapFeature.RoomGroup group) {
        return visibleState(group) != DungeonMapScanner.STATE_UNDISCOVERED;
    }

    /**
     * The state a room's MARK and name color are drawn from. Same as {@link #visibleState} except on a map that draws the
     * scanned floor (Funny Map, the Interactive Map): there {@code visibleState} promotes every scanned room to
     * "discovered", so a room he has never entered looked exactly like one he entered and has not cleared (killer560,
     * 2026-11-03: "the funny map style currently has no way for me to tell if a room has been entered but not cleared or
     * never entered"). A scanned room the map item still shows unopened (or does not show) keeps Hypixel's "?", as on the
     * real map; entered stays unmarked and cleared keeps its check. The room's fill is unchanged (the 2026-11-02 rule:
     * Funny Map rooms keep their own color, darkened only by Darken Unexplored).
     */
    static int markState(LiveMapFeature.RoomGroup group) {
        int state = visibleState(group);
        return state == DungeonMapScanner.STATE_DISCOVERED && !hideUnrevealed() && unexplored(group)
                ? DungeonMapScanner.STATE_UNOPENED : state;
    }

    /** On the legit map a room the game only shows as a gray "unopened" block must not carry its name, its secret
     *  count or its real type - Hypixel has not told you what is in there yet. */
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
     * (grid indices, even cells). A room that fills its bounding rectangle (1x1, 1xN, 2x2) is labeled on the rectangle;
     * any other shape - the L - on its longest straight run of tiles, a row before a column (the
     * {@code textPlacement}: the L's horizontal pair). Drawing only: nothing here feeds the room's logic.
     * <p>killer560, 2026-10-19 (23:15:17): Predictive Rooms labeled the L room Chambers on the center of its 2x2
     * bounding box, the empty corner, so "Chambers 0/5" sat half outside the room and was sized for a 2x2 room.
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
     * The gray a room or door the map item shows as unopened is drawn in (the "?" rooms, and the door into one): the
     * Unopened color {@code RoomTile.getColor}/{@code DoorTile.getColor} draw it (65, 65, 65, not
     * darkened), then Darken Unexplored, whose default 0 leaves it exactly the gray (killer560, 2026-10-19).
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
        if (cfg.isFunnyMap()) {
            // killer560, 2026-11-02: "the dungeon map when using funny map is one color while in green room then once the
            // door drops it gets alot darker. have it be the same color and not change." Hypixel hands the map item over
            // when the run starts, and "unopened" is the map item's word: before it every scanned room is drawn in its own
            // color, after it every room not yet opened went two darker() steps down at once. On Funny Map an unopened
            // room keeps its own color, as before the run; only Darken Unexplored (0 by default) darkens it.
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
        int color = cfg.drawnWitherDoorOutlineColor();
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

    /** Database type where the room is identified, else the dungeon map item's own room byte
     * . */
    static String roomType(LiveMapFeature.RoomGroup group) {
        if (!identityRevealed(group)) {
            return "UNKNOWN"; // legit map: unopened means unopened, type included
        }
        if (group.entry != null && group.entry.type != null) {
            return group.entry.type.toUpperCase(Locale.ROOT);
        }
        // killer560, 2026-10-18 (to-do 20): "just show it as normal no grey" - a room that is not in the database is
        // drawn as an ordinary room, never in the unopened gray.
        String mapType = mapColorType(group.mainIdx);
        return mapType != null ? mapType : "NORMAL";
    }

    /** The room type the dungeon map item's color byte at {@code mainIdx} stands for, or null when it names none. */
    static String mapColorType(int mainIdx) {
        return switch (DungeonMapScanner.roomColorAt(mainIdx)) {
            case 18 -> "BLOOD";
            case 82 -> "FAIRY";
            case 34 -> "RARE";
            case 74 -> "CHAMPION";
            case 66 -> "PUZZLE";
            case 62 -> "TRAP";
            case 30 -> "ENTRANCE";
            case 63, 85 -> "NORMAL";
            default -> null;
        };
    }

    /**
     * A room still shown unopened that sits behind a blood door (the Blood Room's door, red on the map): killer560,
     * 2026-10-18: grayed out in the Funny Map's grayed brown in both styles, and on the regular map with no "?" over it.
     * Such a room is told apart by the blood door beside it being its only door (the map item gives no type for an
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
        // A blood door has a room on BOTH sides, and the one it is reached from is often still unopened as well (the
        // Gold room in killer560's 2026-10-18 screenshot was grayed with the blood room). The Blood Room is the dead end:
        // the blood door is its only door.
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

    /** The reference {@code RoomTypes.prio} - which neighbor a plain door borrows its color from. Fairy sits BELOW
     *  normal because the {@code DoorTile.getColor} explicitly prefers a non-fairy neighbor. */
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

    /** One INFO line the first time a room is colored as Blood in a run (killer560 checks it in latest.log). */
    private static void logBloodRoom(LiveMapFeature.RoomGroup group) {
        int generation = LiveMapFeature.resetGeneration();
        if (generation != bloodLogGeneration) {
            bloodLogGeneration = generation;
            BLOOD_LOGGED.clear();
        }
        String tiles = java.util.Arrays.toString(group.tiles);
        if (BLOOD_LOGGED.add(tiles)) {
            LOGGER.info("[LiveMap] Blood Room colored red at tiles {} (funnyMap={}, opened={}, identified={})", tiles,
                    LiveMapConfig.getInstance().isFunnyMap(), !unexplored(group), group.entry != null);
        }
    }

    /** Whether the map labels this room "Blood": the room behind the blood door, or a shown room of type Blood. */
    static boolean bloodLabelled(LiveMapFeature.RoomGroup group) {
        if (!isRevealed(group)) {
            return false;
        }
        return unopenedBloodRoom(group) || (identityRevealed(group) && "BLOOD".equals(roomType(group)));
    }

    /** Room fill before the current-room/hover tweaks. The reference {@code RoomTile.getColor}: an unopened room is
     *  gray whatever its real type is, because that is all the map itself knows about it. */
    static int roomColor(LiveMapFeature.RoomGroup group, LiveMapConfig cfg) {
        int state = visibleState(group);
        if (state != DungeonMapScanner.STATE_UNDISCOVERED && unopenedBloodRoom(group)) {
            // killer560, 2026-10-19 (15:52:11): "the map is not labeling blood or showing it as red either for funny map."
            // The room behind the blood door is the Blood Room: drawn in the Blood color (darkened as unexplored, like
            // every other room he has not been in), in both styles. It was the grayed Normal brown (2026-10-18), which
            // on Funny Map read as an ordinary unopened room. On the regular map only once its blood door is known.
            logBloodRoom(group);
            return unexploredFill(cfg.getColorBlood(), cfg);
        }
        // Funny Map: an unopened room the world scan has not reached yet is still a Funny Map room - its own color
        // (the map item's byte, Normal brown for a plain unopened room) darkened below, not the regular map's gray.
        if (state == DungeonMapScanner.STATE_UNDISCOVERED
                || (state == DungeonMapScanner.STATE_UNOPENED && !cfg.isFunnyMap())) {
            return unopenedFill(cfg);
        }
        String type = roomType(group);
        int color = cfg.isColourByType() ? typeColor(type, cfg) : cfg.getColorNormal();
        if (cfg.isColourByType() && "BLOOD".equals(type)) {
            logBloodRoom(group);
        }
        // A failed puzzle does NOT recolor its square. killer560, 2026-10-01: "no not the square the text
        // should become red." The room keeps its own type color and the NAME goes red, which it already does
        // - every label's color is stateColor(visibleState(group)), and STATE_FAILED's is 0xFFFF0000. So the
        // only thing the sim had to add was a way to reach that state without a map item (SimRoomState).
        // killer560, 2026-09-27: "if you have cheater map then it should highlight the room tha thas mimic
        // as a faint red instead of the normal brown" - cheat build only, same live "is this known secret
        // chest position actually a trapped_chest right now" check SecretWaypointsFeature already uses for
        // its own per-chest tint (see isMimic() there), just evaluated for every identified+rotated room
        // instead of only the one the player is standing in - this map shows the whole run at once, not
        // just the current room. A faint blend (mix(), same helper reportedRoomColor's dimming above uses),
        // not a flat overwrite, so it reads as "this brown room" plus a warning, not a different room type.
        // The sim's mimic is a real trapped chest at one of the room's database secret positions (SimMimic), so
        // this one check covers it too; the sim-only branch that asked SimMimic for its cell is gone (2026-10-13).
        // The tint only blends the FILL: the room's checkmark, name color and secret count are drawn over it as
        // before, so a cleared mimic room reads "red-tinted brown with its checkmark".
        // Both builds: a room is red once the mimic is known to be there. The cheat build knows it in advance (the
        // trapped chest scan); the legit build only once HE has killed it there (onMimicKillTick), killer560 2026-10-13.
        // The default tint is 20% red over the room's own color - the mimic room highlight exactly: its
        // MapRenderer draws ColorUtils.lerp(roomColour, colorMimic, 0.2) with colorMimic (255, 0, 0) (javap of
        // The reference 1.2.7, 2026-10-05). 0x33 = 51/255 = 0.2. The cheat build's Mimic Room Color recolors it; its
        // alpha is how strongly it is blended.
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
     * {@code trapped_chest} at each identified room's database secret chest positions, and any room it finds one
     * in has its tiles added here - and never removed until {@link #forgetMimics} (a grid reset: new floor, new
     * world, a sim rebuild).
     *
     * <p>killer560, 2026-10-13: "If i get a mimic in a room do not have that room go back to being gray it should
     * stay red on my map." It went back because this used to be a per-second SNAPSHOT of what the world held:
     * when the mimic springs, Hypixel replaces its trapped chest (the sim does the same, with air), and when he
     * walks away the chunk can unload ({@code isLoaded} false) - either way the next scan found nothing and the
     * tint was gone the moment he had found the mimic. A room that has had the mimic keeps it.
     *
     * <p>Tiles rather than {@code mainIdx}: a room's group is rebuilt as more of it is revealed, and its top-left
     * tile can change with it, while the tiles already seen stay part of the room.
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
     * Every client tick in a dungeon (from {@code LiveMapFeature.tick}), BOTH builds: the mimic dying near him latches
     * its room. killer560's coordinator, 2026-10-13: on the legit map too, "a room where HE killed the mimic turns red
     * and stays red for the rest of the run (no advance warning - only after his own kill)". The signal is the one
     * Auto Routes' {@code AwaitEvents} and the score calculator use for the mimic kill - a baby zombie dying (the reference
     * Mimic.kt) - here within {@link #MIMIC_KILL_RANGE} of him; never a chest scan, which stays cheat-only.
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

    /** For the Dungeon Map's draw cache: runs the mimic scan when it is due, exactly as painting a room does, and says
     *  how many tiles are latched (they are only ever added within a run; a grid reset bumps the map's version). */
    static int mimicDrawVersion() {
        if (LiveMapConfig.getInstance().isMimicScan()) {
            refreshMimicScanIfStale();
        }
        return MIMIC_TILES.size();
    }

    private static boolean hasLiveMimic(LiveMapFeature.RoomGroup group) {
        if (StreamSafeMap.hidingFunny()) {
            return false;   // Stream Safe (killer560 2026-11-18): the mimic room shows only on his overlay
        }
        // The scan that knows the mimic's room in advance is the cheat build's Funny Map with Show Mimic Room
        // (killer560, 2026-10-15: "In the normal map it cannot scan for mimic to know which rooms has it").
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
                // Shifted with the floor, like Secret Waypoints' copy of the same transform. Without it the
                // mimic tint reads air in the sim and the room is never marked, even with a mimic in it.
                BlockPos real = RoomDatabase.toRealCoord(relative, clayRot[0], clayRot[1], clayRot[2])
                        .above(DungeonLayout.simYOffset());
                if (level.isLoaded(real) && level.getBlockState(real).getBlock() == Blocks.TRAPPED_CHEST) {
                    latchTiles(group.tiles);
                    break;
                }
            }
        }
    }

    /** A teammate-reported room's fill color: its real type color once {@link RoomDatabase#lookupByName}
     *  resolves it, else a plain generic box - never the "unopened"/gray treatment {@link #roomColor} gives
     *  an unseen local cell, since a reported cell is not "unseen", it is "seen by someone else". Dimmed the
     *  same way {@link #drawDoors} dims a reported door when {@link LiveMapConfig#isMarkReportedRooms()} is on. */
    static int reportedRoomColor(PartyMapIntel.ReportedRoom room, LiveMapConfig cfg) {
        // an unresolved name stays a generic discovered room, never dropped
        int color = room.entry() != null && room.entry().type != null && cfg.isColourByType()
                ? typeColor(room.entry().type.toUpperCase(Locale.ROOT), cfg) : cfg.getColorNormal();
        return cfg.isMarkReportedRooms() ? multiply(color, REPORTED_DIM) : color;
    }

    /** Fills a reported room's single 16-unit anchor cell - see {@link PartyMapIntel.ReportedRoom}'s doc for
     *  why a multi-tile room only ever gets one box here. */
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
            graphics.fill(x0, y0, Math.min(x1, x0 + m), Math.min(y1, y0 + m), REPORTED_MARK_COLOR);
        }
    }

    /** The room group the map draws on this tile: its own scanned one, else the one {@link MapInference} completed
     *  onto it; negative for none. */
    static int drawnGroupAt(int idx) {
        int gid = LiveMapFeature.groupIdAt(idx);
        int[] inferred = MapInference.current().cell();
        return gid >= 0 || idx < 0 || idx >= inferred.length ? gid : inferred[idx];
    }

    /**
     * Whether the map itself already writes this reported room's name: it draws a room on the report's tile, or one of
     * its own rooms carries the name. A report is one tile of the room, often not the one the scan saw first, so the
     * far tile of a room the map had already completed got a second box and a second, small "Cathedral ?/8" under the
     * real name (killer560, 2026-11-29 12:40:51 AM: "why does the map look goofy", Cathedral and Crypt named twice).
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

    /** Test hooks (testkit 1129-logic-map-names-onename): a teammate's report of {@code name} on a tile (null forgets
     *  it), and what the map draws for the report there: "none", "box" or "box+name". */
    public static void testReport(int idx, String name) {
        PartyMapIntel.testPut(idx, name);
    }

    public static String testReportedDrawn(int idx) {
        PartyMapIntel.ReportedRoom room = PartyMapIntel.reportedRoomAt(idx);
        return room == null || drawnGroupAt(idx) >= 0 ? "none"
                : reportedNamedByMap(room) ? "box" : "box+name";
    }

    /** Same {@code found/total} shape {@link #secretsText} draws for a local room, for a reported one -
     *  {@code found} can only ever come from a teammate's own {@code PartyInteropState} report here, since
     *  this client has not opened the room itself. */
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

    /** A reported room's name/secrets label, drawn independently of {@link #labels} (a reported room has no
     *  {@code RoomGroup} - no tiles, no map-item state, no checkmark) but following the same
     *  {@code roomLabels} style so it does not visually contradict the local rooms around it. */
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
        // neutral color - a reported room has no cleared/failed/unopened state to color by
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
            int gid = LiveMapFeature.groupIdAt(nx + nz * g);
            if (gid < 0) {
                continue;
            }
            LiveMapFeature.RoomGroup group = LiveMapFeature.groupsView().get(gid);
            if (!isRevealed(group)) {
                continue;
            }
            int prio = typePriority(roomType(group));
            if (prio < best) {
                best = prio;
                color = roomColor(group, cfg);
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

    static void drawRoom(GuiGraphicsExtractor graphics, LiveMapFeature.RoomGroup group, int gid, int color,
                         float ox, float oy, float ppu) {
        com.killer560.hub.hud.GuiRects rects = com.killer560.hub.hud.GuiRects.begin(graphics);
        drawRoom(rects, group, gid, color, ox, oy, ppu);
        rects.submit();
    }

    /** {@link #drawRoom(GuiGraphicsExtractor, LiveMapFeature.RoomGroup, int, int, float, float, float)} into a batch,
     *  so the HUD map can submit every room as one render-state element (rooms never overlap one another). */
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
        // No diagonal stripes over unexplored rooms, whatever any setting says (killer560, 2026-10-19: "That stripe should
        // never exist no matter what setting"). Stripe Unexplored and its hatch were removed.
    }

    /**
     * Whether {@link #drawRoom} paints cell (gx, gz) of room {@code gid}: every tile; a 2x2 room's center; and a gap
     * between two tiles only when the room's tiles on BOTH sides of it are in the room. A gap the grouping joined to one
     * room alone (its union with the room on the other side was refused, or that side is not a room) is a wall, not part
     * of the room. killer560, 2026-10-19 15:39: "map broke again and looks all weird" - such a strip bridged a room into
     * its neighbor, and the standing-room fill (cellRevealed) painted it even where the map item shows nothing.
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
     * Fills {@code n} disjoint rectangles of one color as few fills as cover exactly the same pixels: rectangles that
     * share a full edge are joined, along rows first and then down columns. A room of four cells and its connectors was
     * nine fills, and every GUI fill is a render-state element that the next one is intersection-tested against (see
     * the GUI fill lesson in docs/LESSONS-GUI.md); the map was ~120 fills a frame on F7 (FPS sweep, 2026-10-07). Only
     * rectangles meeting edge to edge are joined, so nothing ever overlaps and a translucent room color blends once.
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

    /** Fill color a reported-but-unseen cell is dimmed by, when {@link LiveMapConfig#isMarkReportedRooms()}
     *  is on - "subtly", per killer560s-mod-relay task (2026-09-21): still readable as its real color, just
     *  not mistaken for something this client actually saw. */
    private static final float REPORTED_DIM = 0.78f;
    /** Accent color for the small reported-cell corner marker - the same amber already used for the
     *  locked-wither-door outline below, so it reads as "the mod's own accent", not a new color language. */
    private static final int REPORTED_MARK_COLOR = 0xFFFFAA00;

    /**
     * A doorway's box in map units, {@code {x, z, width, height}}, for the odd grid cell {@code (gx, gz)} that
     * holds it: the {@link #GAP_UNITS}-long stub across the gap, 6 units wide across the doorway, centered on the
     * 16-unit room. Shared with the Dungeon Sim's map designer so both draw the same doorway.
     */
    public static float[] doorUnits(int gx, int gz) {
        float ux = gx % 2 == 1 ? cellPos(gx) : cellPos(gx) + 5;
        float uz = gz % 2 == 1 ? cellPos(gz) : cellPos(gz) + 5;
        float uw = gx % 2 == 1 ? GAP_UNITS : 6;
        float uh = gz % 2 == 1 ? GAP_UNITS : 6;
        return new float[]{ux, uz, uw, uh};
    }

    private static int[] doorPx(int gx, int gz, float ox, float oy, float ppu) {
        float[] b = doorUnits(gx, gz);
        return new int[]{px(ox, b[0], ppu), px(oy, b[1], ppu), px(ox, b[0] + b[2], ppu), px(oy, b[1] + b[3], ppu)};
    }

    /** Map units from one room's origin to the next: the room plus the gap after it. */
    public static final int ROOM_PITCH_UNITS = ROOM_UNITS + GAP_UNITS;

    /**
     * The reference {@code drawRoomConnector}: the stub starts at exactly {@code +roomSize} so it is flush with the
     *  rooms on both sides, is the 4-unit gap long, and 6 units wide across the doorway. */
    static void drawDoors(GuiGraphicsExtractor graphics, DungeonLayout layout, LiveMapConfig cfg,
                          float ox, float oy, float ppu, int hoveredDoor) {
        // Every door's fill and outlines as ONE render-state element, in the same order (hud/GuiRects).
        com.killer560.hub.hud.GuiRects rects = com.killer560.hub.hud.GuiRects.begin(graphics);
        for (int idx = 0; idx < LiveMapFeature.GRID * LiveMapFeature.GRID; idx++) {
            int type = layout.doorType(idx);
            boolean locked = layout.isLocked(idx);
            if (hideUnrevealed()) {
                // Legit build: the door AND whether it is still locked come from the map item's own byte, never
                // from the world scan or the chunk cache - an opened wither door turns room-colored on the real
                // map, so that is the only thing we are allowed to know.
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
            // SIM ONLY (isTheoretical is false unless SimState.isActive()): an ordinary sim door where a real
            // floor would have a wither door. Drawn in the wither color with a SINGLE amber outline, against the
            // double one a real locked wither door gets, because it is passable and the pathfinders treat it so.
            boolean theoreticalWither = type == DungeonLayout.DOOR_NORMAL
                    && com.killer560.hub.roomsim.SimWitherDoors.isTheoretical(idx);
            int gx = idx % LiveMapFeature.GRID;
            int gz = idx / LiveMapFeature.GRID;
            int color = theoreticalWither ? cfg.getColorWitherDoor() : switch (type) {
                case DungeonLayout.DOOR_WITHER -> locked ? cfg.getColorWitherDoor() : connectorColor(idx, cfg);
                case DungeonLayout.DOOR_BLOOD -> locked ? cfg.getColorBlood() : connectorColor(idx, cfg);
                case DungeonLayout.DOOR_ENTRANCE -> cfg.getColorEntrance();
                default -> connectorColor(idx, cfg);
            };
            // The Fairy door, pink (to-do Doc, 2026-11-01: "the fairy door should be pink no orange highlight. That is the
            // default"): a door into the Fairy room, wherever the map knows that room is Fairy. Ordinary doors take the
            // color of the room they lead from, and connectorColor deliberately prefers a non-fairy neighbor, so the door
            // into Fairy was brown on Funny Map; a map-WITHER door is black on Hypixel's map until the room is known.
            LiveMapFeature.RoomGroup fairy = theoreticalWither || type == DungeonLayout.DOOR_BLOOD
                    || type == DungeonLayout.DOOR_ENTRANCE || (type == DungeonLayout.DOOR_WITHER && locked && hideUnrevealed())
                    ? null : fairyBeside(idx);
            boolean fairyDoor = fairy != null;
            if (fairyDoor) {
                color = roomColor(fairy, cfg); // the Fairy room's own pink, as that room is drawn
            }
            int mapByte = hideUnrevealed() ? DungeonMapScanner.doorColorAt(idx) : 0;
            if (!fairyDoor && mapByte == 85) {
                // The map item's own gray: a door into a room nobody has opened yet. Hypixel draws it gray (the reference
                // DoorTile: "Unopened Door"), not in the color of the opened room it leads from; it used to be drawn as
                // that room's color darkened, so it read as an opened corridor.
                color = unopenedFill(cfg);
            } else if (!fairyDoor && DungeonMapScanner.isCalibrated()
                    && DungeonMapScanner.stateAt(idx) >= DungeonMapScanner.STATE_UNOPENED && !cfg.isFunnyMap()) {
                // Not on Funny Map (to-do Doc, 2026-11-01: "For funny map style the doors are too dark on the map, they
                // should be the same color of the rooms"): there a door's color is already the room color as drawn
                // (connectorColor reads roomColor, which darkens an unexplored room itself), and darkening it again here
                // drew every door to an unexplored room two awt-darker steps below the rooms either side of it.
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
                // Wither Door Outline, OFF by default since 2026-11-01 ("no orange highlight. That is the default").
                // killer560, 2026-09-20: "wither doors are very hard to see on the map" - the real map's own byte
                // for a locked wither door is near-black (default #101010), which vanishes into the HUD background.
                // A double amber outline (the mod's own accent color) makes it read as a warning at a glance
                // without touching the fill color itself, which is still the real map's own and still a picker.
                // Its color and thickness are settings since 2026-11-02; the defaults draw exactly the old two amber rings.
                witherDoorOutline(rects::outline, x0, y0, x1, y1, cfg);
            }
            if (theoreticalWither) {
                rects.outline(x0, y0, x1 - x0, y1 - y0, 0xFFFFAA00);
            }
            if (idx == hoveredDoor) {
                rects.outline(x0 - 1, y0 - 1, x1 - x0 + 2, y1 - y0 + 2, 0xB4FFFFFF);
            }
        }
        rects.submit();
    }

    /**
     * killer560s-mod-relay task (2026-09-21): teammate-reported doors this client has not scanned itself yet
     * - drawn entirely independently of {@link #drawDoors}/{@link DungeonLayout}, which also feed the
     * teleport pathfinders and Auto Blood Rush ({@code livemap.autoclear}). Unverified network data must
     * never reach automation, only this display path, fed straight from {@link PartyMapIntel}. A cell
     * {@link PartyMapIntel} has already dropped (local scan settled it) simply is not in
     * {@link PartyMapIntel#reportedDoorsView()} any more, so this can never draw over a real local door.
     * <p>
     * The wire format carries only the door TYPE, never a lock state, so this always draws the LOCKED color
     * for a wither/blood door - the safer default for a door nobody here has actually checked.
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
                case DungeonLayout.DOOR_BLOOD -> cfg.getColorBlood();
                case DungeonLayout.DOOR_ENTRANCE -> cfg.getColorEntrance();
                default -> cfg.getColorNormal();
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
                graphics.fill(x0, y0, Math.min(x1, x0 + m), Math.min(y1, y0 + m), REPORTED_MARK_COLOR);
            }
        }
    }

    /** A cell that is a door on the current layout (used for hover/click tests). */
    static boolean isDoorCell(int idx) {
        LiveMapFeature.Tile t = LiveMapFeature.effectiveTile(idx);
        return t.compareTo(LiveMapFeature.Tile.DOOR_NORMAL) >= 0;
    }

    // The real map draws bitmap sprites, not font glyphs (killer560's screenshot: fat white/green checks, a red
    // cross, a black '?'). These are the same shapes drawn as run-length filled rows so no texture is needed.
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

    /** Label (and mark) color by room state: the {@code MapRenderer.renderText} (lines 177-182) - green
     *  85,255,85, cleared white, failed pure red 255,0,0 (ours was 255,85,85 until 2026-10-19), anything else 170 gray. */
    static int stateColor(int state) {
        return switch (state) {
            case DungeonMapScanner.STATE_GREEN -> 0xFF55FF55;
            case DungeonMapScanner.STATE_CLEARED -> 0xFFFFFFFF;
            case DungeonMapScanner.STATE_FAILED -> 0xFFFF0000;
            default -> 0xFFAAAAAA;
        };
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
     * Room text size per map unit at Font Scale 1, and the smallest it is ever shrunk to: the "Map Text Scale"
     * default 1 and its "Limit Room Name Size" floor 0.39 ({@code MapConfig.kt} line 30, {@code MapRenderer.kt} line 199).
     * The text is as big as it can be up to that, and shrinks only to fit the room. Until 2026-10-19 this was 0.4 and 0.3
     * , which kept every name well under the room's width.
     */
    public static final float LABEL_SCALE = 1f;
    public static final float LABEL_MIN_SCALE = 0.39f;

    /** One room's text label, in map units so the same cache serves the HUD and the full-screen map. */
    private record Label(String[] lines, int maxWidth, int color, float boxW, float boxH, float cx, float cy,
                         int fill) {
    }

    /**
     * Whether text in {@code text} would be hard to read on a room filled with {@code fill}.
     *
     * <p>killer560 (2026-09-29): "for those rare rooms that are gray, make a way for the room name text on the
     * map to stand out. Right now it doesnt." A rare room is gray and the label is light, so the two sit at
     * nearly the same brightness and the name disappears into the fill.
     *
     * <p>Measured rather than special-cased on "RARE", because every one of these colors is his to change in
     * the GUI - a rule written around today's gray would be wrong the moment he recolors anything. This
     * compares perceived brightness (the usual 0.299/0.587/0.114 weighting, since green reads far brighter
     * than blue at the same value) and calls it a problem when they are within a quarter of the range.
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

    /** Rebuilt at most once a tick (fps report 2026-09-20: the map rebuilt every room's line list, and measured every
     *  line, on every single frame). Nothing a label depends on - map state, found secrets, room identity - can
     *  change more often than a tick. */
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
        for (LiveMapFeature.RoomGroup group : LiveMapFeature.groupsView()) {
            RoomEntry entry = group.entry;
            List<String> lines;
            if (style >= 3 && bloodLabelled(group)) {
                // killer560, 2026-10-19: the Blood Room is labeled "Blood" in both styles, known by its blood door even
                // before it is opened or identified (the renderName writes no name on it; he wants one).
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
                    ? NEVER_ENTERED_TEXT : stateColor(visibleState(group));
            LABEL_CACHE.add(new Label(lines.toArray(new String[0]), maxWidth,
                    textColor, box[2], box[3], box[0], box[1],
                    roomColor(group, LiveMapConfig.getInstance())));
        }
        return LABEL_CACHE;
    }

    /** A predicted room's certain tiles plus the painted tiles of the map's own room around each of them (an unidentified
     *  room, or one of the same name), so its text centers on the whole room; the certain tiles alone when the join
     *  would exceed the room's shape. */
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
     * {@link #labelBox} over the room's tiles the map actually paints (all of them when it paints none), so the text
     * never lands on a tile of the room that is not drawn. That includes the tiles {@link MapInference} paints as this
     * room: the world scan fills a floor in over about ten seconds, the inference draws a room's missing tiles from its
     * database shape at once, and the name sat on the scanned part of a room that was already drawn whole (killer560,
     * 2026-11-28 8:18:32 PM, before the start: Skull on one tile of two, Deathmite on two of three, Atlas on the top
     * row of its square).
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

    /** Test hook (testkit 1128-logic-map-names-inferred): where the live map writes the name of the room called
     *  {@code name} ({@link #labelBox} format), or null when no room group has that name. */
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

    /** The secrets line of a room nobody has opened: what {@link #secretsText} gives for a revealed room with
     *  nothing found, {@code 0/N}, or a bare {@code 0} for a room with no secrets. */
    public static String unvisitedSecretsText(int secrets) {
        return secrets <= 0 ? "0" : "0/" + secrets;
    }

    /** The color the live map writes an unopened room's text in. */
    public static int unopenedTextColor() {
        return stateColor(DungeonMapScanner.STATE_UNOPENED);
    }

    /** Whether the live map would put a shadow under text of this color on this fill (its Text Shadow setting,
     *  or low contrast), so the designer's labels read the way the map's do. */
    public static boolean labelShadow(LiveMapConfig cfg, int textColor, int fillColor) {
        return cfg.isTextShadow() || lowContrast(textColor, fillColor);
    }

    static String secretsText(LiveMapFeature.RoomGroup group) {
        RoomEntry entry = group.entry;
        if (entry == null || !identityRevealed(group)) {
            return "?";
        }
        return entry.secrets == 0 ? "0" : foundSecretsCount(group) + "/" + entry.secrets;
    }

    /** The "found" half of {@link #secretsText} as a number (0 where that label shows no "found/total"), so a caller
     *  that wants the count does not format the label and parse it back. */
    static int foundSecretsCount(LiveMapFeature.RoomGroup group) {
        RoomEntry entry = group.entry;
        if (entry == null || entry.secrets <= 0 || !identityRevealed(group)) {
            return 0;
        }
        int found = LiveMapFeature.foundSecrets(entry.name);
        if (visibleState(group) == DungeonMapScanner.STATE_GREEN) {
            found = entry.secrets;
        } else {
            // killer560s-mod-relay task (2026-09-21): a teammate's own found-count (PartyInteropState, RELAY
            // source) is at least as fresh as ours - it is monotonic within a run, same as our own action-bar
            // parse - so take whichever is higher instead of only ever trusting our own. Never regresses what
            // we already show ourselves.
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
        for (LiveMapFeature.RoomGroup group : LiveMapFeature.groupsView()) {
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
            // A room Predictive Rooms names is drawn over by PredictedRoomsPainter, name and secrets included. Its "?"
            // drawn here first showed through as a dark smudge behind the name (killer560's Stairs, 2026-10-19 15:22:38).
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
            // A shadow whenever the name would otherwise blend into the room it is written on, whatever
            // his Text Shadow setting says. The setting is about how he likes the map to look; this is
            // about the name being readable at all, and it only overrides when it has to.
            boolean shadow = cfg.isTextShadow() || lowContrast(label.color, label.fill);
            drawFittedLines(graphics, font, label.lines, ox + label.cx * ppu, oy + label.cy * ppu,
                    label.boxW * ppu, label.boxH * ppu, want, label.color, shadow);
        }
    }

    /**
     * Room-name text, one word per line, scaled down until it fits a box and centered on it - the live map's
     * own fitting rule, shared so the sim's map designer writes names exactly the way this map does.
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
        int maxWidth = java.util.Arrays.stream(lines).mapToInt(font::width).max().orElse(0);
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

    /** One player marker. {@code markerScale} is a straight multiplier on the icon size so the full-screen map can
     *  keep its fixed 8px icons while the HUD scales them with the map.
     *  <p>
     *  killer560, 2026-10-07: "make an option to have people's symbols be by player head for the default ones. It
     *  should work on your own head as well. Also don't make the green blend in so well with green room for the
     *  arrow pointer." With Player Heads on, a player whose skin is known ({@link MapHeads}) is drawn as their face
     *  turned so the TOP of the head points where they face (killer560, same day: "it shouldn't have that arrow for
     *  where they face, it should just rotate their head ... with the top of their head being their facing
     *  direction"; until then it was upright with a heading tick orbiting it); anyone else keeps the arrow.
     *  (The skin-head option removed on 2026-09-20, "i do not want it showing the white heads for mobs", drew mobs
     *  because the marker list took every Player entity; {@link InteractiveMapFeature#players} only takes vouched
     *  teammates since, so no mob can get a head.) Every arrow and tick has a solid outline in the color that
     *  contrasts with its own fill ({@link #outlineFor}), which is what keeps the green arrow off a green room.
     *  @return whether {@code (mouseX, mouseY)} is over this marker. */
    static boolean drawMarker(GuiGraphicsExtractor graphics, Font font, InteractiveMapFeature.MapPlayer mp,
                              LiveMapConfig cfg, float ox, float oy, float ppu, float markerScale,
                              boolean classColours, boolean showName, double mouseX, double mouseY) {
        float x = ox + (float) worldToUnits(mp.worldX()) * ppu;
        float y = oy + (float) worldToUnits(mp.worldZ()) * ppu;
        int size = Math.max(5, Math.round(8 * cfg.getIconScale() * markerScale));
        DungeonClass cls = mp.dungeonClass();
        int fillColor = mp.self() ? SELF_MARKER_COLOR : (classColours && cls != null ? cls.color() : 0xFFFFFFFF);

        net.minecraft.world.entity.player.PlayerSkin skin = cfg.isPlayerHeads() ? MapHeads.skinFor(mp) : null;
        if (skin != null) {
            // The head is 12 map pixels with a 1px black frame (MapRenderer.drawPlayerHead, lines 289-290),
            // half again the arrow's 8: the face has to be big enough to tell who it is.
            size = Math.max(5, Math.round(HEAD_UNITS * cfg.getIconScale() * markerScale));
            // killer560, 2026-10-15: "have recolor by class ... also have a faint outline around their player head on
            // the map" - a teammate's head gets a translucent ring in his class color outside its black edge.
            int ring = !mp.self() && classColours && cls != null ? (CLASS_RING_ALPHA << 24) | (cls.color() & 0xFFFFFF) : 0;
            drawHead(graphics, skin, x, y, size, mp.yaw(), ring);
        } else {
            graphics.pose().pushMatrix();
            graphics.pose().translate(x, y);
            graphics.pose().rotate((float) Math.toRadians(headRotationDegrees(mp.yaw())));
            drawArrow(graphics, Math.round(size * 0.9f), fillColor);
            graphics.pose().popMatrix();
        }

        if (showName) {
            // The "Player Name Scale" 0.5, under the marker (MapConfig.kt line 33, MapRenderer.kt line 300).
            float nameScale = 0.5f * cfg.getIconScale();
            graphics.pose().pushMatrix();
            graphics.pose().translate(x, y + size / 2f + 2);
            graphics.pose().scale(nameScale, nameScale);
            int nameColor = classColours && cls != null ? cls.color() : 0xFFFFFFFF;
            graphics.text(font, mp.name(), -font.width(mp.name()) / 2, 0, nameColor, true);
            graphics.pose().popMatrix();
        }
        return Math.abs(mouseX - x) <= size / 2f + 1 && Math.abs(mouseY - y) <= size / 2f + 1;
    }

    /** A {@code size}-unit face (skin face + hat layer) centered on {@code (x, y)}, framed by a one-unit black edge,
     *  turned by exactly the arrow's rotation ({@link #headRotationDegrees}), so the top of the head is where the arrow
     *  would point: facing north (yaw 180) the head is upright on the north-up map. No arrow or tick is drawn. */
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

    /** The turn, in degrees clockwise on screen, that points a marker's local -y (the arrow's tip, the head's top)
     *  where a player with this Minecraft yaw faces on the north-up map: yaw 180 (north) is 0, yaw 270 (east) 90. */
    public static float headRotationDegrees(float yaw) {
        return 180f + yaw;
    }

    /** Map marker pointing toward local -y (rotated to the player's heading by the caller).
     *  <p>
     *  killer560, 2026-09-20 (screenshot 14.52.05): "the player arrow should read as an arrow at small scale" - a
     *  plain triangle, width non-decreasing from the tip (the heading) to a flat back edge, at any size.
     *  <p>
     *  killer560, 2026-10-07: "don't make the green blend in so well with green room for the arrow pointer". The old
     *  arrow's dark edge was one-unit side strips drawn row by row: the tip rows were all edge, the back edge had none,
     *  and under the heading rotation the thin strips break up, so on the Entrance's #00FF00 his #55FF55 arrow had
     *  next to nothing around it. It is now two solid triangles: an outline triangle {@link #MARKER_OUTLINE} unit
     *  bigger on every side, then the fill. Same point, same back edge, same size setting. */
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

    /** Rows of a point-up triangle at {@link #TRI_RES} sub-rows per unit, rows of equal width merged into one fill
     *  (every GUI fill costs a render-state element; docs/LESSONS.md "Every GUI fill"). Full-width rows abut
     *  exactly, so the shape has no gaps under any rotation. */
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

    /** Black around a light fill, white around a dark one. Either way the outline is far from the fill, so whatever
     *  color a room is (and every room color is a picker), it cannot match both: the marker always has an edge. */
    static int outlineFor(int fill) {
        int r = (fill >> 16) & 0xFF;
        int g = (fill >> 8) & 0xFF;
        int b = fill & 0xFF;
        float luma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f;
        return luma < 0.4f ? 0xFFFFFFFF : 0xFF000000;
    }

    /** killer560, 2026-09-27: "if i click on a room to etherwarp to it ... it shows a small circle at each
     *  etherwarp spot that it is going to take to get to the next room, and a line from one spot to another.
     *  Make it a toggleable section." A small circle at each queued hop
     *  ({@link com.killer560.hub.livemap.autoclear.ClearExecutor#plannedHopPositions()}), in order, with a line
     *  joining consecutive hops - same orange {@link com.killer560.hub.livemap.autoclear.ClearNode#toEther}
     *  already colors the in-world hop markers, just drawn flat on the map instead. Gated on
     *  {@link LiveMapConfig#isShowEtherwarpPath()}, so it costs nothing when the section is off. */
    static void drawEtherwarpPath(GuiGraphicsExtractor graphics, LiveMapConfig cfg, float ox, float oy, float ppu) {
        if (!cfg.isShowEtherwarpPath()) {
            return;
        }
        List<Vec3> hops = com.killer560.hub.livemap.autoclear.ClearExecutor.plannedHopPositions();
        if (hops.isEmpty()) {
            return;
        }
        final int lineColor = 0xB4FFA500;
        final int dotColor = 0xFFFFA500;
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

    /** A small filled circle (scanline fill via {@code fill()} rects - {@code GuiGraphicsExtractor} has no
     *  round-shape primitive) with a 1px darker ring so it reads against any room color underneath it. */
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

    /** A 1px line between two arbitrary screen points, stepped in ~2px dabs (no arbitrary-angle line primitive
     *  on {@code GuiGraphicsExtractor} either - {@code horizontalLine}/{@code verticalLine} are axis-only). */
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
