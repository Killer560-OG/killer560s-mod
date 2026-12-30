package com.killer560.hub.livemap;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.chunkcache.ChunkCacheManager;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.DungeonRun;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerLag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import com.killer560.hub.compat.McBlocks;

/**
 * A live, self-drawn dungeon room/door map - killer560's "reference the reference for the map, essentially
 * duplicate their map" request.
 * <p>
 * Real, confirmed data reused from the {@code DungeonScanner.kt}/{@code ScanUtils.kt}/
 * {@code DoorType.kt}, not guessed:
 * <ul>
 * <li>The dungeon's room grid is a FIXED 11x11 coordinate system starting at world (-185, -185) with
 * each room cell 32 blocks wide - the same for every single dungeon run.
 * <li>Room vs. doorway (and door TYPE) can be told apart purely from real block data (roof height
 * 73/74/81/82 for doors; Blood/Wither/Entrance doors are real terracotta/coal/infested-brick blocks).
 * <li><b>Room identity (2026-09-13 update):</b> now uses the real room database (see
 * {@link RoomDatabase}) to identify each room's actual NAME by hashing its blocks and matching against
 * ~140 known rooms, and its real ROTATION/corner by finding the real blue-terracotta roof marker - the
 * same technique {@link com.killer560.hub.roomdatabase} own code.
 * <li><b>Multi-tile rooms (2026-09-15 update):</b> 1x2/1x3/1x4/2x2/L rooms are grouped into ONE room
 * the way the {@code UniqueRoom}/{@code RoomTile.addToUnique} does - tiles sharing a database
 * name join one room, and "connector" cells (the filled gap between two tiles of the same room, from the
 * world scan or from the vanilla dungeon map item via {@link DungeonMapScanner}) join the tiles on either
 * side. A room's name, rotation/corner, map state and label are shared by every tile of it. Merges that
 * would contradict the database (two different names, or more tiles than the room's shape has) are
 * refused, so missing/odd data just falls back to single tiles.
 * </ul>
 * So this draws real room shapes, real names, real door types, and real live player dots. Room name
 * identification needs the database to finish its (small, ~30KB) download on first use - until then
 * rooms render as identified shapes without names, same as before this update.
 */
public final class LiveMapFeature {

    /** Whether the last map frame drew teammates' names (Names Holding Leap; testkit). */
    static volatile boolean namesShown = false;

    public static boolean namesShown() {
        return namesShown;
    }

    static final int GRID = 11;
    public static final int START_X = -185;
    public static final int START_Z = -185;
    static final int HALF_ROOM = 16;
    /** Bumped on every grid reset so the interactive map can drop per-run state (cleared-by, selections). */
    static int resetGeneration = 0;
    /** Bumped every client tick. Renderers key their per-frame caches off this (fps report 2026-09-20: the map
     *  rebuilt the party list, the layout snapshot and every room label on every single frame). */
    private static int tickCounter = 0;
    /** Bumped whenever anything the map paints from in this class changes: the room grouping (rebuilt on every grid,
     *  tile-identity or map-item change), a grid reset, or a room's found-secrets count. {@link MapDrawCache}'s key. */
    static int mapVersion = 0;

    public enum Tile {
        UNKNOWN, ROOM, DOOR_NORMAL, DOOR_WITHER, DOOR_BLOOD, DOOR_ENTRANCE
    }

    static final Tile[] grid = new Tile[GRID * GRID];
    /** Cells the world scan read in a loaded chunk and found nothing in: a slot with no room, a gap with no door. */
    private static final boolean[] seenEmpty = new boolean[GRID * GRID];
    /** Cells whose chunk the server just sent ({@link #onChunkArrived}), read on the next tick without the 250 ms wait. */
    private static final boolean[] arrivedCell = new boolean[GRID * GRID];
    private static boolean anyArrived;
    /** Per-tile core-hash match (even cells only). Room-level identity lives on {@link RoomGroup#entry}. */
    private static final RoomEntry[] roomEntryGrid = new RoomEntry[GRID * GRID];
    /** The core a tile was identified by, 0 when its name came another way (the sim). */
    private static final int[] coreGrid = new int[GRID * GRID];
    /** {clayX, clayZ, rotation} the tile's own blocks gave ({@link RoomPieces#read}), or null. Used only for which tiles the
     *  room covers and its doors; the marker's own answer stays the one rotation everything else reads. */
    private static final int[][] pieceClay = new int[GRID * GRID][];
    /** Tiles identified but not yet read for {@link #pieceClay}. */
    private static final java.util.BitSet pieceUnread = new java.util.BitSet();
    /** Cells in a group only because the room's shape is known ({@link #addKnownShapes}); nothing was scanned there. */
    private static final boolean[] shapeOnly = new boolean[GRID * GRID];
    /** Rotation/corner, stored on the tile whose corner (or, for bounding-box hits, the group's main tile)
     *  carried the marker; resolved per room by {@link #rotationSourceIdx(RoomGroup)}. */
    private static final int[] rotationGrid = new int[GRID * GRID];
    private static final int[] clayXGrid = new int[GRID * GRID];
    private static final int[] clayZGrid = new int[GRID * GRID];
    private static final long[] rotationRetryAtMs = new long[GRID * GRID];
    /** {@link #markerSight} at a room's last look for its rotation marker. */
    private static final int[] rotationSight = new int[GRID * GRID];
    private static long lastScanAtMs = 0;
    private static boolean wasInDungeon = false;
    private static Object lastLevel = null;
    private static int runGeneration = DungeonRun.generation();
    /** Latched once the player is seen inside the current floor's boss room; cleared on grid reset. */
    private static boolean bossLatched = false;
    /** Real bug found and fixed (2026-09-14 review pass): right after a world change the player sits at the
     *  (0,100,0) placeholder until the server teleports them - inside the F3-F7 boss boxes and outside the
     *  room grid - so bossLatched could latch on for the whole run (all solvers off), especially under
     *  /killer560 sim (floor forced F7) or a dungeon -> dungeon warp. No position latching for this many
     *  ticks after a level change, nor while still exactly at the placeholder. */
    private static final int BOSS_LATCH_GRACE_TICKS = 20;
    private static int bossLatchGraceTicks = 0;

    // ---- multi-tile room grouping (rebuilt only when the grid, a tile identity, or the map changes) ----
    private static final int[] groupOfCell = new int[GRID * GRID];
    static final List<RoomGroup> groups = new ArrayList<>();
    private static boolean groupsDirty = true;
    /** Per-room secrets found, from the action bar's "x/y Secrets" (the ActionBarParser). */
    private static final Map<String, Integer> foundSecretsByRoom = new HashMap<>();
    /** Per room, his secrets the bar may not have heard of yet ({@link #noteSecretTakenAt}): {wall-clock ms, {@link ServerLag#mark()}, 1 when the count rose}. */
    private static final Map<String, List<long[]>> unheardSecrets = new HashMap<>();
    /** Per room, its last bar line: {found, how many of them the client had not heard of, wall-clock ms}. */
    private static final Map<String, long[]> barLines = new HashMap<>();
    private static final Pattern ACTION_BAR_SECRETS = Pattern.compile("(\\d{1,4})/(\\d{1,4}) Secrets");
    private static final Pattern COLOUR_CODE = Pattern.compile("§.");

    // Boss room bounds per floor 1..7 - own (26.1.2 upstream)
    // LocationUtils.bossRoomBounds; {x1, y1, z1, x2, y2, z2}, min/max normalized by AABB's constructor.
    private static final net.minecraft.world.phys.AABB[] BOSS_ROOM_BOUNDS = {
            new net.minecraft.world.phys.AABB(-14, 55, 49, -72, 146, -40),
            new net.minecraft.world.phys.AABB(-40, 99, -40, 24, 54, 59),
            new net.minecraft.world.phys.AABB(-40, 118, -40, 42, 64, 37),
            new net.minecraft.world.phys.AABB(-40, 112, -40, 50, 53, 47),
            new net.minecraft.world.phys.AABB(-40, 112, -8, 50, 53, 118),
            new net.minecraft.world.phys.AABB(-40, 51, -8, 22, 110, 134),
            new net.minecraft.world.phys.AABB(-8, 0, -8, 134, 254, 147)
    };

    // [LiveMap] diagnostics - logging only, never affects scanning.
    private static final Logger LOGGER = ModLog.get("killer560smod-livemap");
    private static final boolean[] loggedNoRotation = new boolean[GRID * GRID];
    /** Logging only: the core hash last logged as unmatched per tile, so a failed lookup logs once per new core. */
    private static final int[] loggedUnmatchedCore = new int[GRID * GRID];
    /** Logging only: the join decision last logged per connector cell. */
    private static final String[] loggedConnector = new String[GRID * GRID];
    /** Logging only: refused unions already logged this run ("a-b reason"). */
    private static final java.util.Set<String> loggedRefusals = new java.util.HashSet<>();
    /** Logging only: each room group as last logged, by main tile ("name tiles/cells"). */
    private static final Map<Integer, String> loggedGroups = new HashMap<>();
    /** Logging only: whether the scan was running at the last change, and why not. */
    private static String loggedScanState;
    /** Logging only: the action bar secret mismatch last logged ("room|max"). */
    private static String loggedSecretMismatch;

    static {
        java.util.Arrays.fill(grid, Tile.UNKNOWN);
        java.util.Arrays.fill(rotationGrid, -1);
        java.util.Arrays.fill(groupOfCell, -1);
    }

    private LiveMapFeature() {
    }

    /** One real dungeon room - one or more grid tiles plus the connector cells between them. */
    static final class RoomGroup {
        /** Top-left tile (smallest grid x, then z) - the {@code UniqueRoom.mainRoom}. */
        final int mainIdx;
        /** Even (room) cells. */
        final int[] tiles;
        /** Every cell of the room, tiles and connectors. */
        final int[] cells;
        final RoomEntry entry;
        final int minGX;
        final int maxGX;
        final int minGZ;
        final int maxGZ;
        /** Label center in grid units. */
        final float labelGX;
        final float labelGZ;
        final boolean lShape;
        final String[] nameLines;

        RoomGroup(int mainIdx, int[] tiles, int[] cells, RoomEntry entry) {
            this.mainIdx = mainIdx;
            this.tiles = tiles;
            this.cells = cells;
            this.entry = entry;
            int mnX = GRID;
            int mxX = -1;
            int mnZ = GRID;
            int mxZ = -1;
            for (int t : tiles) {
                mnX = Math.min(mnX, t % GRID);
                mxX = Math.max(mxX, t % GRID);
                mnZ = Math.min(mnZ, t / GRID);
                mxZ = Math.max(mxZ, t / GRID);
            }
            minGX = mnX;
            maxGX = mxX;
            minGZ = mnZ;
            maxGZ = mxZ;
            // A connector between this room's tiles and a tile not seen yet (Museum's left column) shows the room
            // reaches it: the label goes by the whole shape, the seen tiles plus the tiles every connector leads to.
            java.util.TreeSet<Integer> shape = new java.util.TreeSet<>();
            for (int t : tiles) {
                shape.add(t);
            }
            for (int c : cells) {
                int cx = c % GRID;
                int cz = c / GRID;
                for (int dx = cx % 2 == 1 ? -1 : 0; dx <= (cx % 2 == 1 ? 1 : 0); dx += 2) {
                    for (int dz = cz % 2 == 1 ? -1 : 0; dz <= (cz % 2 == 1 ? 1 : 0); dz += 2) {
                        if (cx + dx >= 0 && cz + dz >= 0 && cx + dx < GRID && cz + dz < GRID) {
                            shape.add(cx + dx + (cz + dz) * GRID);
                        }
                    }
                }
            }
            int[] all = shape.stream().mapToInt(Integer::intValue).toArray();
            int eMnX = GRID;
            int eMxX = -1;
            int eMnZ = GRID;
            int eMxZ = -1;
            for (int t : all) {
                eMnX = Math.min(eMnX, t % GRID);
                eMxX = Math.max(eMxX, t % GRID);
                eMnZ = Math.min(eMnZ, t / GRID);
                eMxZ = Math.max(eMxZ, t / GRID);
            }
            float lx = (eMnX + eMxX) / 2f;
            float lz = (eMnZ + eMxZ) / 2f;
            // Three tiles of a 2x2 room are not an L: its other tile is just unseen, so it centers on the whole box.
            lShape = all.length == 3 && eMxX - eMnX == 2 && eMxZ - eMnZ == 2 && (entry == null || !"2x2".equals(entry.shape));
            if (lShape) {
                // L-shape: center on the horizontal pair (the reference textPlacement).
                for (int a = 0; a < 3; a++) {
                    for (int b = a + 1; b < 3; b++) {
                        if (all[a] / GRID == all[b] / GRID) {
                            lx = (all[a] % GRID + all[b] % GRID) / 2f;
                            lz = all[a] / GRID;
                        }
                    }
                }
            }
            labelGX = lx;
            labelGZ = lz;
            nameLines = entry != null && entry.name != null ? entry.name.split(" ") : new String[0];
        }
    }

    // Hooks the features set (FeatureDungeonHooks): this grid lives in the dungeon library and names no feature.
    /** Runs on every grid reset (the map's mimic marks, Party Data's run). */
    public static Runnable onReset = () -> { };
    /** Runs first on every grid reset, while the finished map is still held (Share Extra Data's map copy). */
    public static Runnable beforeReset = () -> { };
    /** Runs each dungeon tick outside boss, before the scan (the map's mimic kill latch). */
    public static Consumer<Minecraft> dungeonTick = c -> { };
    /** Runs first on every tick, with the tick counter (the Mini Boss map marker). */
    public static java.util.function.ObjIntConsumer<Minecraft> everyTick = (c, t) -> { };
    /** The sim built a floor: where Hypixel would have put its wither doors. */
    public static SimFloorListener simFloor = (roomCells, doorCells, names) -> { };
    /** The sim's own state of a room by name (a {@code DungeonMapScanner.STATE_*}), -1 when it has none. */
    public static ToIntFunction<String> simRoomState = name -> -1;
    /** A block as the world really has it (Clear Wither Doors shows some as glass). */
    public static BiFunction<net.minecraft.world.level.Level, BlockPos, BlockState> realBlock = (level, pos) -> level.getBlockState(pos);

    public interface SimFloorListener {
        void published(int[] roomCells, int[] doorCells, String[] names);
    }

    private record ScanConsumer(String name, BooleanSupplier on) { }

    private static final List<ScanConsumer> CONSUMERS = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** A feature that reads the scanned rooms: the world scan runs while any is on. Every reader adds its own from its
     *  register(), or it finds no rooms on Hypixel unless another feature happens to scan (the sim always has them). */
    public static void addScanConsumer(String name, BooleanSupplier on) {
        CONSUMERS.add(new ScanConsumer(name, on));
    }

    /** The tick of a "Sending to server" line seen in the current world, or -1 (mapgrid-transfer-1202). */
    private static int transferTick = -1;
    private static final int TRANSFER_HOLD_TICKS = 200;
    private static final java.util.regex.Pattern TRANSFER = java.util.regex.Pattern.compile("^\\s*Sending to server (mini|mega)\\w{1,8}\\.\\.\\.\\s*$");

    public static void register() {
        // Hypixel says this up to a second before the world changes; until then the old world's map must not take cells
        // of the next dungeon (3 of 289 recorded floors), so the scan waits for the world change (or 10 s).
        com.killer560.hub.util.ChatObserver.subscribe(m -> {
            String plain = com.killer560.hub.util.ChatObserver.strip(m);
            if (plain != null && TRANSFER.matcher(plain).matches()) {
                transferTick = tickCounter;
            }
        });
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("LiveMapFeature", client -> tick()));
    }

    /** A published sim floor's room-slot bounding box {@code {minCol, minRow, maxCol, maxRow}}, or null. */
    private static int[] simRoomExtent;

    /** See {@link #simRoomExtent}; what {@link MapPainter#gridExtent} fits a sim floor to. */
    static int[] simRoomExtent() {
        return simRoomExtent;
    }

    private static void resetGrid(String reason) {
        beforeReset.run();
        simRoomExtent = null;
        java.util.Arrays.fill(grid, Tile.UNKNOWN);
        java.util.Arrays.fill(seenEmpty, false);
        java.util.Arrays.fill(arrivedCell, false);
        anyArrived = false;
        java.util.Arrays.fill(roomEntryGrid, null);
        java.util.Arrays.fill(coreGrid, 0);
        java.util.Arrays.fill(pieceClay, null);
        pieceUnread.clear();
        java.util.Arrays.fill(shapeOnly, false);
        loggedShapes.clear();
        java.util.Arrays.fill(rotationGrid, -1);
        java.util.Arrays.fill(loggedNoRotation, false);
        java.util.Arrays.fill(loggedUnmatchedCore, 0);
        java.util.Arrays.fill(loggedConnector, null);
        loggedRefusals.clear();
        loggedGroups.clear();
        loggedSecretMismatch = null;
        java.util.Arrays.fill(rotationRetryAtMs, 0L);
        java.util.Arrays.fill(groupOfCell, -1);
        groups.clear();
        groupsDirty = true;
        resetGeneration++;
        mapVersion++;
        foundSecretsByRoom.clear();
        unheardSecrets.clear();
        barLines.clear();
        barRoom = null;
        DungeonMapScanner.reset();
        PartyMapIntel.reset();
        onReset.run();
        bossLatched = false;
        LOGGER.info("[LiveMap] {} - grid reset (floor={})", reason, DungeonState.getFloor());
    }

    /** True when any consumer needs the scan: stops at the first and builds nothing (runs every tick in a dungeon). */
    private static boolean anyScanConsumer() {
        for (ScanConsumer c : CONSUMERS) {
            if (c.on().getAsBoolean()) return true;
        }
        return false;
    }

    /** The consumers now on, comma-joined ("" = none: no scan). */
    private static String scanConsumers() {
        StringBuilder sb = new StringBuilder();
        for (ScanConsumer c : CONSUMERS) {
            if (c.on().getAsBoolean()) sb.append(c.name()).append(',');
        }
        return sb.length() == 0 ? "" : sb.substring(0, sb.length() - 1);
    }

    private static void tick() {
        tickCounter++;
        Minecraft client = Minecraft.getInstance();
        everyTick.accept(client, tickCounter);
        boolean inDungeon = DungeonState.isInDungeon();
        // A rejoin of the same run keeps the map: same layout, same coordinates, and the per-run memories keyed on
        // resetGeneration (secrets taken, route memory, key rooms) with it (DungeonRun, rejoin-1111).
        boolean keep = DungeonRun.holding() || DungeonRun.resumed();
        if (client.level != lastLevel) {
            // Real bug found and fixed (2026-09-14): dungeon -> dungeon warps can keep isInDungeon()
            // true across the server switch, leaving the previous run's rooms/rotations in the grid.
            lastLevel = client.level;
            transferTick = -1;
            bossLatchGraceTicks = BOSS_LATCH_GRACE_TICKS;
            if ((inDungeon || wasInDungeon) && !keep) {
                resetGrid("World changed");
            }
        }
        if (inDungeon && !wasInDungeon && !keep) {
            resetGrid("Dungeon entered");
        }
        if (runGeneration != DungeonRun.generation()) {
            runGeneration = DungeonRun.generation();
            resetGrid("Held run dropped");
        }
        wasInDungeon = inDungeon;
        updateBossState(client, inDungeon);
        if (inDungeon && !isInBoss()) {
            dropHeard();
            dungeonTick.accept(client);
        }

        // In the SIM the floor is PUBLISHED, not scanned - see publishSimFloor.
        //
        // The world scan reads the vanilla dungeon map item and the clay markers Hypixel puts in each room,
        // and a singleplayer sim has neither. It therefore found nothing, every tick, and overwrote anything
        // else that tried to fill the grid: "[LiveMap] Room groups rebuilt: rooms=0" in every sim log. That is
        // why the map, the interactive map and every pathfinder that reads the layout were all blank in
        // there, and why the map feature could not be tested in the sim at all.
        boolean sim = DungeonState.simActive();
        // The consumer list (fifteen config reads and a string) is only built where a scan could happen at all: it
        // used to be built every tick in every world (FPS sweep, 2026-10-07). isInBoss is a plain read, so the order
        // of the tests changes nothing else.
        if (transferTick >= 0 && tickCounter - transferTick > TRANSFER_HOLD_TICKS) {
            transferTick = -1;
        }
        // A held run (left mid-run, this world not yet judged) keeps its grid: scanning the new world into it is what
        // mixed two dungeons' doors and rooms (mapstale-1203). The scan starts once it is a rejoin or the grid is reset.
        boolean scanning = inDungeon && !isInBoss() && !sim && transferTick < 0 && !DungeonRun.holding() && anyScanConsumer();
        // Logged on change only. The consumer list is read again only at a change (pure config reads).
        String scanState = scanning ? "scanning" : !inDungeon ? "not in a dungeon" : isInBoss() ? "in boss"
                : sim ? "sim (floor is published, not scanned)" : transferTick >= 0 ? "waiting for the server transfer" : DungeonRun.holding() ? "held run not yet judged" : "no feature needs the scan";
        if (!scanState.equals(loggedScanState)) {
            loggedScanState = scanState;
            LOGGER.info("[MapScan] world scan state: {}{}", scanState,
                    scanning ? " (consumers: " + scanConsumers() + ")" : "");
        }
        if (sim && inDungeon && !isInBoss()) {
            // The sim publishes its floor instead of being scanned, but a dungeon map it holds in slot 9 is still read
            // the way Hypixel's is (MapPainter.hideUnrevealed): the map then shows only what that item shows.
            long now = System.currentTimeMillis();
            if (now - lastScanAtMs >= 250) {
                lastScanAtMs = now;
                if (DungeonMapScanner.update(client)) {
                    groupsDirty = true;
                }
            }
        }
        if (!scanning) {
            anyArrived = false;
            return;
        }
        RoomDatabase.ensureLoading();
        long now = System.currentTimeMillis();
        if (now - lastScanAtMs < 250) {
            if (anyArrived) {
                scanArrived(client);
            }
            return;
        }
        lastScanAtMs = now;
        if (DungeonMapScanner.update(client)) {
            groupsDirty = true;
        }
        scan();
    }

    /**
     * Fills the grid from a floor the dungeon sim just built.
     *
     * <p>The sim knows exactly what it placed - name, cells, clay corner and rotation per room, and a door
     * type per connector - so it hands that over rather than leaving the map to look for markers that a
     * singleplayer world does not have. Everything downstream (the HUD map, the interactive map, the teleport
     * pathfinders, Secret Waypoints) reads the same arrays it always did and needs no sim-specific path.
     *
     * <p>Client thread only, like every other writer of these arrays.
     *
     * @param roomCells  for each of the 121 cells, the index into {@code names} of the room covering it, or -1
     * @param doorCells  for each cell, a {@link DungeonLayout} door constant, or DOOR_NONE
     * @param names      room names, indexed by {@code roomCells}
     * @param clay       per room name index, {@code {clayX, clayZ, rotation}}
     */
    public static void publishSimFloor(int[] roomCells, int[] doorCells, String[] names, int[][] clay) {
        publishSimFloor(roomCells, doorCells, names, clay, names.length > 1);
    }

    /**
     * As {@link #publishSimFloor(int[], int[], String[], int[][])}; {@code fitToRooms} says whether the maps fit their
     * grid to the published rooms' bounding box. Only a floor is fitted. killer560, 2026-10-07: "if it is only a
     * single room on the map for sim, then have it at the normal F7 scale size, not scaled up for just the one room."
     * A single room (Load a Room, All Rooms) or a one-room map code draws on the full 6x6 grid at F7's cell size,
     * where the world put it, exactly like a 6x6 floor would show that slot.
     */
    public static void publishSimFloor(int[] roomCells, int[] doorCells, String[] names, int[][] clay,
                                       boolean fitToRooms) {
        resetGrid("Sim floor built");
        com.killer560.hub.dungeon.SimHost.newMap.run();
        for (int idx = 0; idx < GRID * GRID; idx++) {
            int room = idx < roomCells.length ? roomCells[idx] : -1;
            if (room >= 0 && room < names.length) {
                // Tiles AND connectors are marked ROOM, which is what lets rebuildGroups union a multi-tile
                // room back together - the same convention a live capture uses.
                grid[idx] = Tile.ROOM;
                if ((idx % GRID) % 2 == 0 && (idx / GRID) % 2 == 0) {
                    roomEntryGrid[idx] = RoomDatabase.lookupByName(names[room]);
                    if (clay != null && room < clay.length && clay[room] != null) {
                        clayXGrid[idx] = clay[room][0];
                        clayZGrid[idx] = clay[room][1];
                        rotationGrid[idx] = clay[room][2];
                    }
                }
                continue;
            }
            int door = idx < doorCells.length ? doorCells[idx] : DungeonLayout.DOOR_NONE;
            grid[idx] = switch (door) {
                case DungeonLayout.DOOR_NORMAL -> Tile.DOOR_NORMAL;
                case DungeonLayout.DOOR_WITHER -> Tile.DOOR_WITHER;
                case DungeonLayout.DOOR_BLOOD -> Tile.DOOR_BLOOD;
                case DungeonLayout.DOOR_ENTRANCE -> Tile.DOOR_ENTRANCE;
                default -> Tile.UNKNOWN;
            };
        }
        groupsDirty = true;
        int[] extent = null;
        for (int idx = 0; idx < GRID * GRID; idx++) {
            int room = idx < roomCells.length ? roomCells[idx] : -1;
            if (room < 0 || room >= names.length) {
                continue;
            }
            int col = (idx % GRID) / 2;
            int row = (idx / GRID) / 2;
            if (extent == null) {
                extent = new int[]{col, row, col, row};
            } else {
                extent[0] = Math.min(extent[0], col);
                extent[1] = Math.min(extent[1], row);
                extent[2] = Math.max(extent[2], col);
                extent[3] = Math.max(extent[3], row);
            }
        }
        simRoomExtent = extent == null || fitToRooms ? extent : new int[]{0, 0, 5, 5};
        // Where Hypixel would have put wither doors on this floor - the sim builds none. Drawn only in the sim.
        simFloor.published(roomCells, doorCells, names);
        int doorCount = 0;
        int rotations = 0;
        for (int idx = 0; idx < GRID * GRID; idx++) {
            if (grid[idx] != Tile.ROOM && grid[idx] != Tile.UNKNOWN) {
                doorCount++;
            }
            if (rotationGrid[idx] >= 0) {
                rotations++;
            }
        }
        LOGGER.info("[LiveMap] Sim floor published: {} room(s), {} door cell(s), {} tile(s) with clay+rotation, extent={} fit={}",
                names.length, doorCount, rotations, java.util.Arrays.toString(simRoomExtent), fitToRooms);
    }

    private static void scan() {
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) {
            return;
        }
        // Only the floor's own grid (killer560, 2026-10-07: "the map doesn't rescale very well for other floors").
        // A small floor's boss arena stands inside the 6x6 footprint - F1's in room slots (4..5, 5) - and its roof
        // read as ROOM tiles, which widened the map to 6x6 and drew two brown rooms below the floor. See
        // MapPainter.gridExtent. Unknown floor: the whole grid, as before.
        int[] rooms = currentFloorRooms();
        int maxX = rooms[0] * 2 - 1;
        int maxZ = rooms[1] * 2 - 1;
        if (anyArrived) {
            anyArrived = false;
            java.util.Arrays.fill(arrivedCell, false);   // this pass reads every cell anyway
        }
        // Logging only: every cell this pass classified for the first time, one line per pass.
        StringBuilder classified = null;
        for (int x = 0; x < maxX; x++) {
            for (int z = 0; z < maxZ; z++) {
                classified = scanCell(client, x, z, classified);
            }
        }
        finishScan(client, classified);
    }

    /**
     * The server just sent chunk {@code cx, cz} (from {@code ChunkCacheManager.onChunkReceived}, client thread, every
     * world). Each chunk holds at most one grid cell's probe column (cells are 16 blocks apart), so this marks that cell
     * and the next tick reads it alone instead of waiting up to 250 ms for the full pass (mapscan-trap-1129: Hypixel
     * sends some chunks late, and the room then waits for the scan on top of the chunk).
     */
    public static void onChunkArrived(int cx, int cz) {
        int x = cx - (START_X >> 4);
        int z = cz - (START_Z >> 4);
        if (x >= 0 && x < GRID && z >= 0 && z < GRID) {
            arrivedCell[x + z * GRID] = true;
            anyArrived = true;
        } else if (x >= -1 && x <= GRID && z >= -1 && z <= GRID) {
            anyArrived = true;   // no cell of its own, but the outer corners of the rooms at the map's edge lie in it
        }
    }

    /** Reads only the cells whose chunk just arrived (see {@link #onChunkArrived}). */
    private static void scanArrived(Minecraft client) {
        anyArrived = false;
        if (client.level == null) {
            return;
        }
        int[] rooms = currentFloorRooms();
        int maxX = rooms[0] * 2 - 1;
        int maxZ = rooms[1] * 2 - 1;
        StringBuilder classified = null;
        for (int idx = 0; idx < arrivedCell.length; idx++) {
            if (arrivedCell[idx]) {
                arrivedCell[idx] = false;
                if (idx % GRID < maxX && idx / GRID < maxZ) {
                    classified = scanCell(client, idx % GRID, idx / GRID, classified);
                }
            }
        }
        finishScan(client, classified);
    }

    /** Classifies (and, for a room tile, identifies) one grid cell; returns the log line so far. */
    private static StringBuilder scanCell(Minecraft client, int x, int z, StringBuilder classified) {
        int idx = x + z * GRID;
        int wx = START_X + x * HALF_ROOM;
        int wz = START_Z + z * HALF_ROOM;

        boolean rowEven = z % 2 == 0;
        boolean colEven = x % 2 == 0;

        // Room identity can still be filled in after the tile itself was already marked (e.g. the
        // database finished loading after this cell was first scanned), so this re-checks even on
        // an already-known ROOM tile - unless another tile of the same room already identified it.
        if (grid[idx] == Tile.ROOM && rowEven && colEven && roomEntryGrid[idx] == null
                && RoomDatabase.isReady() && !cachedGroupHasEntry(idx)
                && ChunkCacheManager.isLoadedOrCached(client.level, new BlockPos(wx, 70, wz))) {
            identifyTile(client, idx, wx, wz);
        }
        if (grid[idx] != Tile.UNKNOWN) {
            return classified;
        }

        BlockPos probe = new BlockPos(wx, 70, wz);
        if (!ChunkCacheManager.isLoadedOrCached(client.level, probe)) {
            return classified;
        }
        int roofHeight = getHighestY(client, wx, wz);
        if (roofHeight <= 0) {
            if (!seenEmpty[idx]) {
                seenEmpty[idx] = true; // a loaded column with nothing in it: no room, or a wall gap (MapInference)
                mapVersion++;
            }
            return classified;
        }

        groupsDirty = true;
        if (rowEven && colEven) {
            grid[idx] = Tile.ROOM;
            identifyTile(client, idx, wx, wz);
        } else if (doorGap(roofHeight, entranceGate(client, wx, wz))) {
            // acclears-1126: some Entrances' roof overhangs their doorway (roof 98 at 01:08 and 01:18 on 11-26),
            // and the gap read as a connector, so before the map the Entrance had no door and Dungeons Autopilot
            // decided "nothing left it can reach" at the start. The gate's own blocks say it is the door.
            grid[idx] = classifyDoor(client, wx, wz);
        } else {
            // Connector between two tiles of one larger room (or a 2x2 room's center) - the filled
            // wall gap. Joins the neighboring tiles into one room in rebuildGroups().
            grid[idx] = Tile.ROOM;
        }
        if (classified == null) {
            classified = new StringBuilder();
        }
        return classified.append(' ').append(x).append(',').append(z).append('=')
                .append(rowEven && colEven ? "tile" : grid[idx] == Tile.ROOM ? "connector" : grid[idx].name())
                .append("(roof ").append(roofHeight).append(')');
    }

    private static void finishScan(Minecraft client, StringBuilder classified) {
        if (classified != null) {
            LOGGER.info("[MapScan] world scan classified:{}", classified);
        }

        readPieces(client);
        ensureGroups();
        long nowMs = System.currentTimeMillis();
        for (RoomGroup group : groups) {
            if (rotationSourceIdx(group) >= 0) {
                continue;
            }
            // Again at once when there is more to go on, else throttled to 1s per room: each attempt is a full 255-block
            // roof column scan per tile.
            int sight = markerSight(client, group);
            if (sight == rotationSight[group.mainIdx] && nowMs < rotationRetryAtMs[group.mainIdx]) {
                continue;
            }
            rotationSight[group.mainIdx] = sight;
            rotationRetryAtMs[group.mainIdx] = nowMs + 1000;
            findRoomRotation(client, group);
        }
    }

    /** What a look for the room's rotation marker has to go on: its identity, its tiles and their corners' loaded chunks
     *  (a tile's four corners each lie in the next chunk over, which the server may send later than the tile's own). */
    private static int markerSight(Minecraft client, RoomGroup group) {
        int sight = group.entry == null ? 0 : 1;
        for (int t : group.tiles) {
            if (grid[t] != Tile.ROOM) {
                continue;
            }
            sight += 2;
            int wx = START_X + (t % GRID) * HALF_ROOM;
            int wz = START_Z + (t / GRID) * HALF_ROOM;
            for (int c = 0; c < 4; c++) {
                BlockPos corner = new BlockPos(wx + ((c & 1) == 0 ? -15 : 15), 70, wz + ((c & 2) == 0 ? -15 : 15));
                sight += ChunkCacheManager.isLoadedOrCached(client.level, corner) ? 16 : 0;
            }
        }
        return sight;
    }

    private static void identifyTile(Minecraft client, int idx, int wx, int wz) {
        if (roomEntryGrid[idx] != null || !RoomDatabase.isReady()) {
            return;
        }
        int core = RoomDatabase.getCore(client.level, wx, wz);
        RoomEntry entry = RoomDatabase.lookup(core);
        String how = "";
        if (entry == null) {
            if (loggedUnmatchedCore[idx] == core) {
                return;   // this core was already tried (an exact miss, then one block away)
            }
            loggedUnmatchedCore[idx] = core;
            entry = RoomDatabase.lookupNear(client.level, wx, wz, core);   // a puzzle layout the database never saw
            how = " one block from a known core,";
            if (entry == null) {
                LOGGER.info("[MapScan] tile {},{} not identified: core {} at {},{} has no room database match", idx % GRID,
                        idx / GRID, core, wx, wz);
                return;
            }
        }
        roomEntryGrid[idx] = entry;
        coreGrid[idx] = core;
        if (RoomDatabase.shapeTileCount(entry.shape) > 1) {
            pieceUnread.set(idx);
        }
        groupsDirty = true;
        LOGGER.info("[MapScan] tile {},{} identified:{} {} (core {} at {},{}, type={} shape={})", idx % GRID, idx / GRID, how,
                entry.name, core, wx, wz, entry.type, entry.shape);
    }

    /** Reads which way each newly identified tile of a larger room is turned, once a tile. */
    private static void readPieces(Minecraft client) {
        if (pieceUnread.isEmpty() || !RoomPieces.ready()) {
            return;
        }
        int dy = com.killer560.hub.secrets.DungeonState.simYOffset();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int idx = pieceUnread.nextSetBit(0); idx >= 0; idx = pieceUnread.nextSetBit(idx + 1)) {
            int wx = START_X + (idx % GRID) * HALF_ROOM;
            int wz = START_Z + (idx / GRID) * HALF_ROOM;
            if (!ChunkCacheManager.isLoadedOrCached(client.level, pos.set(wx, 70, wz))) {
                continue;
            }
            pieceUnread.clear(idx);
            pieceClay[idx] = RoomPieces.read(roomEntryGrid[idx].name, coreGrid[idx], wx, wz, (x, y, z) ->
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(
                            client.level.getBlockState(pos.set(x, y + dy, z)).getBlock()).toString());
            groupsDirty = true;
            LOGGER.info("[MapScan] tile {},{}: {} {}", idx % GRID, idx / GRID, roomEntryGrid[idx].name, pieceClay[idx] == null
                    ? "is turned a way its blocks do not say" : "is turned " + pieceClay[idx][2] + " with its corner at "
                    + pieceClay[idx][0] + "," + pieceClay[idx][1]);
        }
    }

    /** Port of the {@code UniqueRoom.findRotation}: Fairy has no marker (fixed corner, rotation 0);
     *  a complete non-L room checks the 4 corners of the bounding box around all its tiles; L-shaped rooms,
     *  incomplete rooms and rooms with no database match fall back to each tile's own 4 corners (the
     *  pre-grouping behavior). */
    private static void findRoomRotation(Minecraft client, RoomGroup group) {
        List<Integer> worldTiles = new ArrayList<>();
        for (int t : group.tiles) {
            if (grid[t] == Tile.ROOM) {
                worldTiles.add(t);
            }
        }
        if (worldTiles.isEmpty()) {
            return;
        }
        RoomEntry entry = group.entry;
        int mainIdx = worldTiles.contains(group.mainIdx) ? group.mainIdx : worldTiles.get(0);
        int mainX = START_X + (mainIdx % GRID) * HALF_ROOM;
        int mainZ = START_Z + (mainIdx / GRID) * HALF_ROOM;
        if (entry != null && "FAIRY".equals(entry.type) && group.tiles.length == 1) {
            setRotation(mainIdx, mainX - 15, mainZ - 15, 0, -1, group, "fairy");
            return;
        }
        if (entry != null && !"L".equals(entry.shape) && worldTiles.size() > 1
                && worldTiles.size() >= RoomDatabase.shapeTileCount(entry.shape)
                && ChunkCacheManager.isLoadedOrCached(client.level, new BlockPos(mainX, 70, mainZ))) {
            int minX = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (int t : worldTiles) {
                int tx = START_X + (t % GRID) * HALF_ROOM;
                int tz = START_Z + (t / GRID) * HALF_ROOM;
                minX = Math.min(minX, tx);
                maxX = Math.max(maxX, tx);
                minZ = Math.min(minZ, tz);
                maxZ = Math.max(maxZ, tz);
            }
            int roofHeight = getHighestY(client, mainX, mainZ);
            if (roofHeight > 0) {
                int[] rot = RoomDatabase.findRotationAndCorner(client.level, minX, minZ, maxX, maxZ, roofHeight);
                if (rot != null) {
                    setRotation(mainIdx, rot[0], rot[1], rot[2], roofHeight, group, "bounds");
                    return;
                }
            }
        }
        for (int t : worldTiles) {
            int wx = START_X + (t % GRID) * HALF_ROOM;
            int wz = START_Z + (t / GRID) * HALF_ROOM;
            if (!ChunkCacheManager.isLoadedOrCached(client.level, new BlockPos(wx, 70, wz))) {
                continue;
            }
            int roofHeight = getHighestY(client, wx, wz);
            int[] rot = RoomDatabase.findRotationAndCorner(client.level, wx, wz, roofHeight);
            if (rot != null) {
                setRotation(t, rot[0], rot[1], rot[2], roofHeight, group, "tile");
                return;
            }
        }
        if (!loggedNoRotation[group.mainIdx]) {
            loggedNoRotation[group.mainIdx] = true;
            LOGGER.info("[LiveMap] No blue-terracotta corner marker for room at cell ({},{}) tiles={} worldTiles={} (roomIdentified={} name={} shape={} needsTiles={}) - retried each second",
                    group.mainIdx % GRID, group.mainIdx / GRID, group.tiles.length, worldTiles.size(), entry != null,
                    entry != null ? entry.name : "-", entry != null ? entry.shape : "-",
                    entry != null ? RoomDatabase.shapeTileCount(entry.shape) : -1);
        }
    }

    private static void setRotation(int idx, int clayX, int clayZ, int rotation, int roofHeight, RoomGroup group, String how) {
        clayXGrid[idx] = clayX;
        clayZGrid[idx] = clayZ;
        rotationGrid[idx] = rotation;
        rotationVersion++;
        LOGGER.info("[MapScan] rotation found: {} main {},{} stored on tile {},{} - rotation {} clay {},{} roof {} from {} ({} tile(s))",
                group.entry != null ? group.entry.name : "unidentified", group.mainIdx % GRID, group.mainIdx / GRID,
                idx % GRID, idx / GRID, rotation, clayX, clayZ, roofHeight,
                switch (how) {
                    case "fairy" -> "fairy (fixed corner, no marker)";
                    case "bounds" -> "the blue terracotta marker on the room's bounding box corners";
                    default -> "the blue terracotta marker on this tile's own corners";
                }, group.tiles.length);
    }

    /** Bumped whenever a room's clay corner or rotation is found ({@link DungeonLayout#current} keys on it). */
    private static int rotationVersion = 0;

    static int rotationVersion() {
        return rotationVersion;
    }

    /** @return the tile index holding this room's rotation/corner (main tile first), or -1. */
    private static int rotationSourceIdx(RoomGroup group) {
        if (rotationGrid[group.mainIdx] >= 0) {
            return group.mainIdx;
        }
        for (int t : group.tiles) {
            if (rotationGrid[t] >= 0) {
                return t;
            }
        }
        return -1;
    }

    // Grouping

    static void ensureGroups() {
        if (groupsDirty) {
            groupsDirty = false;
            rebuildGroups();
        }
    }

    /** Union-find over the 121 cells. Real sources, in order: (1) connector cells join their neighbors -
     *  the {@code DungeonScanner.scanTile} "connection between large rooms"/"2x2 center" branches,
     *  plus {@code HotbarMapScanner.getConnected} for map-only cells; (2) tiles with the same database name
     *  join - {@code DungeonScanner.uniqueRooms} keyed by name. A union is refused when both sides have
     *  different names or the result would exceed the room's shape tile count, so bad data degrades to
     *  single tiles instead of wrong merges. */
    private static void rebuildGroups() {
        mapVersion++;
        int n = GRID * GRID;
        int[] parent = new int[n];
        int[] tileCount = new int[n];
        RoomEntry[] rootEntry = new RoomEntry[n];
        boolean[] roomish = new boolean[n];
        boolean[] isTile = new boolean[n];
        for (int idx = 0; idx < n; idx++) {
            int gx = idx % GRID;
            int gz = idx / GRID;
            boolean even = gx % 2 == 0 && gz % 2 == 0;
            int mapKind = DungeonMapScanner.kindAt(idx);
            boolean worldRoom = grid[idx] == Tile.ROOM;
            boolean worldUnknown = grid[idx] == Tile.UNKNOWN;
            if (even) {
                isTile[idx] = worldRoom || (worldUnknown && mapKind == DungeonMapScanner.KIND_ROOM);
                roomish[idx] = isTile[idx];
            } else {
                roomish[idx] = worldRoom || (worldUnknown && mapKind == DungeonMapScanner.KIND_SEPARATOR);
            }
            parent[idx] = idx;
            tileCount[idx] = isTile[idx] ? 1 : 0;
            rootEntry[idx] = isTile[idx] ? roomEntryGrid[idx] : null;
        }
        addKnownShapes(parent, tileCount, rootEntry, roomish, isTile);

        int refused = 0;
        for (int idx = 0; idx < n; idx++) {
            int gx = idx % GRID;
            int gz = idx / GRID;
            if (!roomish[idx] || (gx % 2 == 0 && gz % 2 == 0)) {
                continue;
            }
            int mapKind = DungeonMapScanner.kindAt(idx);
            if (mapKind == DungeonMapScanner.KIND_DOOR) {
                logConnector(idx, "no join: the map shows a door here");
                continue; // the dungeon map shows a door in this gap, not a room connector
            }
            if (!connectorMayJoin(idx)) {
                logConnector(idx, "no join: the map shows both rooms and nothing in the gap (a wall)");
                continue; // the map shows both rooms and nothing in this gap: two rooms with no link between them
            }
            // A world-scanned connector only merges when something confirms it: the dungeon map shows a
            // room separator here, or an adjacent tile is identified (so the shape cap/name check apply).
            // No map + no database = no merge = single tiles, exactly the pre-grouping behavior. Never next
            // to the Entrance - the reference turns that gap into an entrance door.
            boolean anchored = mapKind == DungeonMapScanner.KIND_SEPARATOR;
            boolean nearEntrance = false;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int nx = gx + dx;
                    int nz = gz + dz;
                    if (nx < 0 || nz < 0 || nx >= GRID || nz >= GRID) {
                        continue;
                    }
                    RoomEntry neighbour = isTile[nx + nz * GRID] ? roomEntryGrid[nx + nz * GRID] : null;
                    if (neighbour != null) {
                        anchored = true;
                        nearEntrance |= "ENTRANCE".equals(neighbour.type);
                    }
                }
            }
            if (!anchored || nearEntrance) {
                logConnector(idx, nearEntrance ? "no join: next to the Entrance (an entrance door)"
                        : "no join: unconfirmed (no map separator, no identified neighbor tile)");
                continue;
            }
            logConnector(idx, mapKind == DungeonMapScanner.KIND_SEPARATOR ? "joins: the map shows a separator"
                    : "joins: an identified neighbor tile confirms it (world=" + grid[idx] + ")");
            if (gx > 0 && roomish[idx - 1] && !union(parent, tileCount, rootEntry, idx, idx - 1)) refused++;
            if (gx < GRID - 1 && roomish[idx + 1] && !union(parent, tileCount, rootEntry, idx, idx + 1)) refused++;
            if (gz > 0 && roomish[idx - GRID] && !union(parent, tileCount, rootEntry, idx, idx - GRID)) refused++;
            if (gz < GRID - 1 && roomish[idx + GRID] && !union(parent, tileCount, rootEntry, idx, idx + GRID)) refused++;
        }
        // Same name, joined through a connector the map allows: the room is one room even where the world scan
        // missed the gap. Only neighbors count - two rooms of one name on opposite sides of the floor are two rooms.
        for (int idx = 0; idx < n; idx++) {
            if (!isTile[idx] || roomEntryGrid[idx] == null || roomEntryGrid[idx].name == null) {
                continue;
            }
            int gx = idx % GRID;
            int gz = idx / GRID;
            String name = roomEntryGrid[idx].name;
            if (gx + 2 < GRID) {
                refused += sameNameJoin(parent, tileCount, rootEntry, roomish, isTile, idx, idx + 1, idx + 2, name);
            }
            if (gz + 2 < GRID) {
                refused += sameNameJoin(parent, tileCount, rootEntry, roomish, isTile, idx, idx + GRID, idx + 2 * GRID, name);
            }
        }

        java.util.Arrays.fill(groupOfCell, -1);
        groups.clear();
        Map<Integer, List<Integer>> tilesByRoot = new HashMap<>();
        Map<Integer, List<Integer>> cellsByRoot = new HashMap<>();
        for (int idx = 0; idx < n; idx++) {
            if (!roomish[idx]) {
                continue;
            }
            int root = find(parent, idx);
            if (tileCount[root] == 0) {
                continue; // connector with no tile attached (yet) - drawn as a plain cell
            }
            cellsByRoot.computeIfAbsent(root, k -> new ArrayList<>()).add(idx);
            if (isTile[idx]) {
                tilesByRoot.computeIfAbsent(root, k -> new ArrayList<>()).add(idx);
            }
        }
        for (Map.Entry<Integer, List<Integer>> e : cellsByRoot.entrySet()) {
            List<Integer> tileList = tilesByRoot.get(e.getKey());
            if (tileList == null || tileList.isEmpty()) {
                continue;
            }
            // Tiles nothing was scanned on come last and are never the main tile: that one is warped to.
            tileList.sort((a, b) -> Boolean.compare(shapeOnly[a], shapeOnly[b]));
            int main = tileList.get(0);
            for (int t : tileList) {
                if (shapeOnly[t]) {
                    break;
                }
                int tx = t % GRID;
                int mx = main % GRID;
                if (tx < mx || (tx == mx && t / GRID < main / GRID)) {
                    main = t;
                }
            }
            int[] tiles = tileList.stream().mapToInt(Integer::intValue).toArray();
            int[] cells = e.getValue().stream().mapToInt(Integer::intValue).toArray();
            RoomGroup group = new RoomGroup(main, tiles, cells, rootEntry[e.getKey()]);
            int gid = groups.size();
            groups.add(group);
            for (int c : cells) {
                groupOfCell[c] = gid;
            }
        }
        logGroupChanges(refused);
    }

    private static final java.util.Set<String> loggedShapes = new java.util.HashSet<>();

    /**
     * Gives a room of several tiles the ones not scanned yet, once the scanned ones leave a single set of tiles it can cover
     * ({@link RoomPieces}). Nothing is added where anything seen speaks against it: an empty slot, a door or a wall inside the
     * shape, the map joining one of its tiles to another room, or a second room claiming the same tile.
     */
    private static void addKnownShapes(int[] parent, int[] tileCount, RoomEntry[] rootEntry, boolean[] roomish,
                                       boolean[] isTile) {
        java.util.Arrays.fill(shapeOnly, false);
        Map<String, List<Integer>> scanned = new HashMap<>();
        String[] names = new String[GRID * GRID];
        int[][] clay = new int[GRID * GRID][];
        for (int idx = 0; idx < names.length; idx++) {
            RoomEntry e = roomEntryGrid[idx];
            if (e == null || e.name == null || coreGrid[idx] == 0) {
                continue;
            }
            names[idx] = e.name;
            clay[idx] = rotationGrid[idx] >= 0 ? new int[]{clayXGrid[idx], clayZGrid[idx], rotationGrid[idx]} : pieceClay[idx];
            if (RoomDatabase.shapeTileCount(e.shape) > 1) {
                scanned.computeIfAbsent(e.name, k -> new ArrayList<>()).add(idx);
            }
        }
        scanned.values().removeIf(t -> t.size() >= RoomDatabase.shapeTileCount(roomEntryGrid[t.get(0)].shape));
        if (scanned.isEmpty() || !RoomPieces.ready()) {
            return;
        }
        int[] size = currentFloorRooms();
        Map<String, java.util.Set<Integer>> shapes = new HashMap<>();
        int[] claims = new int[GRID * GRID];
        scanned.forEach((name, tiles) -> {
            java.util.Set<Integer> foot = RoomPieces.footprint(RoomPieces.fits(name, tiles, names, coreGrid, clay, size[0], size[1]));
            if (foot != null && foot.size() == RoomDatabase.shapeTileCount(roomEntryGrid[tiles.get(0)].shape)
                    && nothingAgainst(foot)) {
                shapes.put(name, foot);
                foot.forEach(t -> claims[t]++);
            }
        });
        shapes.forEach((name, foot) -> {
            if (foot.stream().anyMatch(t -> claims[t] > 1)) {
                return;
            }
            int first = scanned.get(name).get(0);
            for (int t : foot) {
                if (!isTile[t]) {
                    isTile[t] = roomish[t] = shapeOnly[t] = true;
                    tileCount[t] = 1;
                }
            }
            for (int t : foot) {
                for (int step : new int[]{1, GRID, GRID + 1}) {
                    // The gap to the next tile, or a square's center.
                    if (!foot.contains(t + 2 * step) || step == GRID + 1 && foot.size() != 4) {
                        continue;
                    }
                    if (!roomish[t + step] && grid[t + step] == Tile.UNKNOWN) {
                        roomish[t + step] = shapeOnly[t + step] = true;
                    }
                    union(parent, tileCount, rootEntry, first, t);
                    union(parent, tileCount, rootEntry, first, t + step);
                    union(parent, tileCount, rootEntry, first, t + 2 * step);
                }
            }
            if (loggedShapes.add(name)) {
                LOGGER.info("[MapLayout] {} settled from {} of its {} tiles: it covers{}", name, scanned.get(name).size(),
                        foot.size(), foot.stream().sorted().map(t -> " " + t % GRID + "," + t / GRID).reduce("", String::concat));
            }
        });
    }

    /** Whether nothing the scan or the dungeon map has shown contradicts one room lying on the tiles {@code foot}. */
    private static boolean nothingAgainst(java.util.Set<Integer> foot) {
        for (int t : foot) {
            if (grid[t] == Tile.UNKNOWN && seenEmpty[t]) {
                return false;
            }
            for (int step : new int[]{1, -1, GRID, -GRID}) {
                int gx = t % GRID + (step == 1 || step == -1 ? step : 0);
                int gap = t + step;
                if (gx < 0 || gx >= GRID || gap < 0 || gap >= GRID * GRID) {
                    continue;
                }
                int kind = DungeonMapScanner.kindAt(gap);
                if (!foot.contains(gap + step)) {
                    if (kind == DungeonMapScanner.KIND_SEPARATOR) {
                        return false;
                    }
                } else if ((grid[gap] == Tile.UNKNOWN ? seenEmpty[gap] : grid[gap] != Tile.ROOM)
                        || kind == DungeonMapScanner.KIND_DOOR || !connectorMayJoin(gap)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether cell {@code idx} is in its room only because the room's shape is known: nothing was scanned there. */
    static boolean isShapeOnly(int idx) {
        return shapeOnly[idx];
    }

    /** Logging only: a connector's join decision, when it differs from the last one logged for that cell. */
    private static void logConnector(int idx, String decision) {
        if (decision.equals(loggedConnector[idx])) {
            return;
        }
        String before = loggedConnector[idx];
        loggedConnector[idx] = decision;
        LOGGER.info("[MapLayout] connector {},{}: {}{} (mapKind={} calibrated={})", idx % GRID, idx / GRID, decision,
                before == null ? "" : " (was: " + before + ")", DungeonMapScanner.kindAt(idx), DungeonMapScanner.isCalibrated());
    }

    /** Logging only: each room group added, removed, renamed or regrouped since the last rebuild, by main tile. */
    private static void logGroupChanges(int refused) {
        Map<Integer, String> now = new HashMap<>();
        for (RoomGroup g : groups) {
            now.put(g.mainIdx, (g.entry != null && g.entry.name != null ? g.entry.name : "?") + " tiles="
                    + g.tiles.length + " cells=" + g.cells.length);
        }
        if (now.equals(loggedGroups)) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<Integer, String> e : now.entrySet()) {
            String before = loggedGroups.get(e.getKey());
            if (!e.getValue().equals(before)) {
                sb.append(" | ").append(e.getKey() % GRID).append(',').append(e.getKey() / GRID).append(' ')
                        .append(before == null ? "new " + e.getValue() : before + " -> " + e.getValue());
            }
        }
        for (Map.Entry<Integer, String> e : loggedGroups.entrySet()) {
            if (!now.containsKey(e.getKey())) {
                sb.append(" | ").append(e.getKey() % GRID).append(',').append(e.getKey() / GRID).append(" gone (was ")
                        .append(e.getValue()).append(')');
            }
        }
        loggedGroups.clear();
        loggedGroups.putAll(now);
        LOGGER.info("[MapLayout] room groups changed: {} room(s), {} union(s) refused{}", groups.size(), refused, sb);
    }

    /** Logging only: a refused union, once per pair and reason this run. */
    private static void logRefusal(int a, int b, String reason) {
        if (loggedRefusals.size() > 512 || !loggedRefusals.add(a + "-" + b + " " + reason)) {
            return;
        }
        LOGGER.info("[MapLayout] join refused: cell {},{} with {},{} - {}", a % GRID, a / GRID, b % GRID, b / GRID, reason);
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    /**
     * Whether a world-scanned connector may join the rooms either side of it. The dungeon map vetoes the join only
     * where it has something to say: it shows the rooms on both sides of the gap and nothing in the gap itself. That
     * gap is a wall, and two rooms either side of a wall are two rooms - that is how Well, Fairy and Puzzle were drawn
     * as one (2026-10-18).
     * <p>killer560, 2026-10-19: "it isn't linking rooms like it should be" and "the map is perfect until the gate drops
     * then it overwrites it looking bad". Until then ANY calibrated map vetoed every gap it did not show as a separator,
     * and the map shows nothing at all of a room nobody has reached yet. So the moment the map item arrived and
     * calibrated (the start gate), every multi-tile room the map had not revealed fell apart into single tiles, and
     * each of its connectors, now in no room, was drawn as nothing - a row of squares with empty gaps where the world
     * scan had drawn the whole room. A gap whose rooms the map does not show yet keeps the world scan's answer.
     */
    private static boolean connectorMayJoin(int idx) {
        if (!DungeonMapScanner.isCalibrated()) {
            return true;
        }
        int mapKind = DungeonMapScanner.kindAt(idx);
        if (mapKind == DungeonMapScanner.KIND_SEPARATOR) {
            return true;
        }
        return mapKind != DungeonMapScanner.KIND_DOOR && !mapShowsRoomsAround(idx);
    }

    /** Whether the dungeon map shows an OPENED room on every tile the gap {@code idx} lies between: left and right of a
     *  gap between columns, above and below one between rows, all four diagonal tiles of a 2x2 room's center.
     *  <p>atlasmap-1121 (killer560, 2026-11-21: "THE MAP JUST BROKE FOR ATLAS"): the map draws an unopened room (gray, the
     *  question mark) as a bare square per tile with nothing in the gaps between them, so an empty gap next to an
     *  unopened tile says nothing about a wall. Counting it as one split Atlas's 2x2 into two rooms the moment a second
     *  of its tiles showed gray. */
    static boolean mapShowsRoomsAround(int idx) {
        int gx = idx % GRID;
        int gz = idx / GRID;
        boolean oddX = gx % 2 == 1;
        boolean oddZ = gz % 2 == 1;
        int[][] tiles = oddX && oddZ
                ? new int[][]{{gx - 1, gz - 1}, {gx + 1, gz - 1}, {gx - 1, gz + 1}, {gx + 1, gz + 1}}
                : oddX ? new int[][]{{gx - 1, gz}, {gx + 1, gz}} : new int[][]{{gx, gz - 1}, {gx, gz + 1}};
        for (int[] t : tiles) {
            if (t[0] < 0 || t[1] < 0 || t[0] >= GRID || t[1] >= GRID
                    || DungeonMapScanner.kindAt(t[0] + t[1] * GRID) != DungeonMapScanner.KIND_ROOM
                    || DungeonMapScanner.stateAt(t[0] + t[1] * GRID) >= DungeonMapScanner.STATE_UNOPENED) {
                return false;
            }
        }
        return true;
    }

    /** Joins the tile {@code a} to the tile {@code b} two cells away when they carry the same name and the connector
     *  between them may join. @return 1 when the join was refused, else 0. */
    private static int sameNameJoin(int[] parent, int[] tileCount, RoomEntry[] rootEntry, boolean[] roomish,
                                    boolean[] isTile, int a, int connector, int b, String name) {
        if (!isTile[b] || roomEntryGrid[b] == null || !name.equals(roomEntryGrid[b].name)) {
            return 0;
        }
        return !roomish[connector] || !connectorMayJoin(connector) ? 0 : union(parent, tileCount, rootEntry, a, b) ? 0 : 1;
    }

    private static boolean union(int[] parent, int[] tileCount, RoomEntry[] rootEntry, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra == rb) {
            return true;
        }
        RoomEntry ea = rootEntry[ra];
        RoomEntry eb = rootEntry[rb];
        if (ea != null && eb != null && ea.name != null && !ea.name.equals(eb.name)) {
            logRefusal(a, b, "different rooms (" + ea.name + " vs " + eb.name + ")");
            return false;
        }
        RoomEntry merged = ea != null ? ea : eb;
        int count = tileCount[ra] + tileCount[rb];
        if (count > RoomDatabase.shapeTileCount(merged != null ? merged.shape : null)) {
            logRefusal(a, b, count + " tiles would exceed " + (merged != null ? merged.name + "'s shape " + merged.shape
                    : "an unidentified room's cap") + " (" + RoomDatabase.shapeTileCount(merged != null ? merged.shape : null) + ")");
            return false;
        }
        parent[rb] = ra;
        tileCount[ra] = count;
        rootEntry[ra] = merged;
        return true;
    }

    /** Reads the last built grouping without rebuilding - for the scan loop, which dirties it repeatedly. */
    private static boolean cachedGroupHasEntry(int idx) {
        int gid = groupOfCell[idx];
        return gid >= 0 && gid < groups.size() && groups.get(gid).entry != null;
    }

    static RoomGroup groupAt(int idx) {
        ensureGroups();
        int gid = idx >= 0 && idx < GRID * GRID ? groupOfCell[idx] : -1;
        return gid >= 0 ? groups.get(gid) : null;
    }

    /** The reference {@code ActionBarParser}: the action bar's "x/y Secrets" is the current room's count;
     *  only trusted when y matches the room's database secret total. */
    /** The room the last action bar line was read in, and since when: a line in its first second can still be the last room's. */
    private static String barRoom;
    private static long barRoomSinceMs;
    private static final long BAR_ROOM_SETTLE_MS = 1000L;
    /** The bar shows a secret 0 to 12 ticks after it was taken. */
    private static final long BAR_LAG_MS = 600L;
    /** The bar can count a bat or a pickup just before the client hears of it (the same server tick; up to 49 ms seen). */
    private static final long BAR_FIRST_MS = 250L;

    /** Secrets the bar has had the time to show are not ahead of it any more. */
    private static void dropHeard() {
        for (List<long[]> unheard : unheardSecrets.values()) {
            if (!unheard.isEmpty() && unheard.removeIf(t -> ServerLag.serverMsSince(t[0], t[1]) >= BAR_LAG_MS)) {
                mapVersion++;
            }
        }
    }

    public static void onActionBar(String text) {
        if (text == null || !DungeonState.isInDungeon() || isInBoss() || !text.contains("Secrets")) {
            return;
        }
        // Legacy "§76/10 Secrets" would otherwise read as 76 found.
        Matcher m = ACTION_BAR_SECRETS.matcher(COLOUR_CODE.matcher(text).replaceAll(""));
        if (!m.find()) {
            return;
        }
        int idx = currentRoomIndex();
        RoomGroup group = idx < 0 ? null : groupAt(idx);
        if (group == null || group.entry == null || group.entry.name == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!group.entry.name.equals(barRoom)) {
            barRoom = group.entry.name;
            barRoomSinceMs = now;
        }
        if (now - barRoomSinceMs < BAR_ROOM_SETTLE_MS) {
            return;
        }
        try {
            int found = Integer.parseInt(m.group(1));
            int max = Integer.parseInt(m.group(2));
            if (max == group.entry.secrets) {
                List<long[]> unheard = unheardSecrets.computeIfAbsent(group.entry.name, k -> new ArrayList<>());
                dropHeard();
                Integer before = foundSecretsByRoom.get(group.entry.name);
                barLines.put(group.entry.name, new long[]{found, found - (before == null ? 0 : before), now});
                if (before != null && found >= before && !unheard.isEmpty()) {
                    unheard.clear();
                    mapVersion++;
                }
                // Its number is right, but for the secrets it has not heard of yet.
                int count = before == null ? found : Math.max(found, Math.min(before, found + unheard.size()));
                foundSecretsByRoom.put(group.entry.name, count);
                if (before == null || before != count) {
                    LOGGER.info("[MapScan] {} secrets {} -> {}/{} (action bar)", group.entry.name, before, count, max);
                    mapVersion++;
                }
            } else {
                String key = group.entry.name + "|" + max;
                if (!key.equals(loggedSecretMismatch)) {
                    loggedSecretMismatch = key;
                    LOGGER.info("[MapScan] action bar secrets ignored: {}/{} but {} has {} in the database (room misidentified?)",
                            found, max, group.entry.name, group.entry.secrets);
                }
            }
        } catch (NumberFormatException ignored) {
        }
    }

    /**
     * The highest non-air block in this column at y 0..255, or 0 when there is none.
     *
     * <p>Section-first, the way {@code doorhelpers.DoorScanner.topLayer} reads a column: the chunk is looked up once
     * (the level-level getBlockState redid it for every y), and a section whose palette is only air - {@code hasOnlyAir()},
     * which counts exactly the states {@code isAir()} is true for - is skipped in one test. {@link #scan} asks this every
     * 250 ms for every still-unknown loaded cell, and a gap cell over void stays unknown all run, so each of those
     * used to read all 256 blocks four times a second. Same answer: a missing chunk is the empty chunk, whose sections
     * are all air, so it still reads 0.
     */
    private static int getHighestY(Minecraft client, int x, int z) {
        net.minecraft.world.level.chunk.LevelChunk chunk = client.level.getChunk(x >> 4, z >> 4);
        net.minecraft.world.level.chunk.LevelChunkSection[] sections = chunk.getSections();
        int top = Math.min(chunk.getHighestFilledSectionIndex(), sections.length - 1);
        for (int i = top; i >= 0; i--) {
            net.minecraft.world.level.chunk.LevelChunkSection section = sections[i];
            if (section == null || section.hasOnlyAir()) {
                continue;
            }
            int base = client.level.getSectionYFromSectionIndex(i) << 4;
            for (int y = Math.min(base + 15, 255); y >= Math.max(base, 0); y--) {
                if (!section.getBlockState(x & 15, y & 15, z & 15).isAir()) {
                    return y;
                }
            }
        }
        return 0;
    }

    /** A gap cell is a door by its roof (a doorway's frame), or by the green room's gate standing in it. */
    public static boolean doorGap(int roofHeight, boolean gateBricks) {
        return roofHeight == 73 || roofHeight == 74 || roofHeight == 81 || roofHeight == 82 || gateBricks;
    }

    /** The green room's gate (its infested bricks, before the start) stands in this gap. */
    private static boolean entranceGate(Minecraft client, int x, int z) {
        return realBlock.apply(client.level, new BlockPos(x, 69, z)).is(Blocks.INFESTED_CHISELED_STONE_BRICKS);
    }

    private static Tile classifyDoor(Minecraft client, int x, int z) {
        BlockState state = realBlock.apply(client.level, new BlockPos(x, 69, z));
        if (state.is(McBlocks.RED_TERRACOTTA)) {
            return Tile.DOOR_BLOOD;
        }
        if (state.is(Blocks.COAL_BLOCK)) {
            return Tile.DOOR_WITHER;
        }
        return state.is(Blocks.INFESTED_CHISELED_STONE_BRICKS) ? Tile.DOOR_ENTRANCE : Tile.DOOR_NORMAL;
    }

    /**
     * Room slots, {@code {across, down}}, of the grid each Catacombs floor is generated on. The scale comes from the floor
     * alone and is fixed from the run's start (it must not zoom to the rooms revealed so far).
     *
     * <p>{@link DungeonMapScanner#calibrate}'s per-floor start corners put the Entrance at 4x4, Floor 1 at 4 across by 5
     * down, Floors 2-3 at 5x5, and everything above at the 6-wide grid.
     * Master Mode floors match the same number. Hypixel lays a floor out from the north-west corner, so a small floor
     * occupies slots {@code 0..across-1, 0..down-1}.
     *
     * <p>The sim reports M7 and lays every floor out anywhere on the full 6x6 ({@code SimFloorGen.ROOM_GRID}), so the map
     * fits a sim floor to its published extent ({@link MapPainter#gridExtent}). Unknown floor: 6x6, so nothing falls outside.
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

    /** Room slots {@code {across, down}} of the floor being played - {@link #floorRooms} of the current floor. */
    static int[] currentFloorRooms() {
        return floorRooms(com.killer560.hub.secrets.DungeonState.getFloor());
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

    /** @return the player's current grid cell, clamped to the real 11x11 bounds - same transform as
     *  the {@code ScanUtils.getRoomGraf}. */
    static int[] gridCellFor(Vec3 pos) {
        // From the tile's center BLOCK's middle (START + 0.5): a position in the one-block gap between two tiles goes
        // to the tile it is nearer, not always the +x / +z one (DungeonLayout.roomAtWorld, 2026-10-12).
        return new int[]{Math.max(0, Math.min(10, (int) Math.round((pos.x - 0.5 - START_X) / 32.0) * 2)),
                Math.max(0, Math.min(10, (int) Math.round((pos.z - 0.5 - START_Z) / 32.0) * 2))};
    }

    /** For {@link com.killer560.hub.secretwaypoints.SecretWaypointsFeature} - one entry per identified
     *  ROOM (not per tile) that has both a known identity AND a known rotation/corner (needed to translate
     *  that room's stored relative secret coordinates into real world positions for THIS run):
     *  {@code [mainTileIdx, clayX, clayZ, rotationDegrees]}. */
    public static List<int[]> identifiedRoomsWithRotation() {
        ensureGroups();
        List<int[]> result = new ArrayList<>();
        for (RoomGroup group : groups) {
            if (group.entry == null) {
                continue;
            }
            int r = rotationSourceIdx(group);
            if (r >= 0) {
                result.add(new int[]{group.mainIdx, clayXGrid[r], clayZGrid[r], rotationGrid[r]});
            }
        }
        return result;
    }

    /** A puzzle room was found done or taken back ({@link com.killer560.hub.dungeon.PuzzleDone}): read and draw the map again. */
    public static void puzzleMarked() {
        DungeonMapScanner.touch();
        groupsDirty = true;
    }

    /** For {@link com.killer560.hub.dungeonalerts.RoomAlerts}' Room Cleared alert: true once the room at
     *  this identified-room index has been cleared - Hypixel's own dungeon map turns the tile green
     *  (cleared AND every secret found) or shows its plain cleared checkmark (objective done, secrets
     *  still missing); either counts here. Anything else (discovered/failed/unopened/undiscovered)
     *  does not. Package-private {@link DungeonMapScanner#stateAt} is the same source the map's own
     *  checkmark rendering already reads (see that class's doc), just exposed for another package. */
    public static boolean isRoomCleared(int idx) {
        // The sim has no map item; it says which rooms it cleared itself (SimMobs -> SimRoomState), the same source
        // MapPainter.visibleState already paints from.
        if (DungeonState.simActive()) {
            RoomEntry entry = roomEntryAt(idx);
            // stateFor, not isCleared: a solved sim puzzle is painted green there (as Hypixel's map shows it), and the
            // Water Board chest waits on this (acslow3-1115).
            int sim = entry == null ? -1 : simRoomState.applyAsInt(entry.name);
            if (sim == DungeonMapScanner.STATE_GREEN || sim == DungeonMapScanner.STATE_CLEARED) {
                return true;
            }
        }
        int state = DungeonMapScanner.stateAt(idx);
        return state == DungeonMapScanner.STATE_GREEN || state == DungeonMapScanner.STATE_CLEARED;
    }

    /** The sim turned this door cell into a wither door ({@code SimDoors.witherDoorsAround}); its map tile follows. */
    public static void setSimDoorWither(int idx) {
        if (!DungeonState.simActive() || idx < 0 || idx >= GRID * GRID) {
            return;
        }
        if (grid[idx] != Tile.DOOR_WITHER) {
            LOGGER.info("[MapLayout] sim door {},{} set to wither (was {})", idx % GRID, idx / GRID, grid[idx]);
        }
        grid[idx] = Tile.DOOR_WITHER;
        groupsDirty = true;
    }

    /** Whether anything can say a room is cleared: the dungeon map item is read, or the sim says so itself. Off both
     *  (a test server, a dungeon before the map item arrives) {@link #isRoomCleared} is false for every room. */
    public static boolean hasRoomStates() {
        return DungeonMapScanner.isCalibrated() || DungeonState.simActive();
    }

    /** Hypixel's dungeon-map state of a cell, for {@code autosecret.InstaClearTracker}: one of {@code MAP_*} below,
     *  or -1 while there is no calibrated map (the sim, p3sim, boss, before the run). The same
     *  {@link DungeonMapScanner#stateAt} the map's checkmarks read. */
    public static final int MAP_GREEN = DungeonMapScanner.STATE_GREEN;
    public static final int MAP_CLEARED = DungeonMapScanner.STATE_CLEARED;
    public static final int MAP_DISCOVERED = DungeonMapScanner.STATE_DISCOVERED;
    public static final int MAP_FAILED = DungeonMapScanner.STATE_FAILED;
    public static final int MAP_UNOPENED = DungeonMapScanner.STATE_UNOPENED;
    public static final int MAP_UNDISCOVERED = DungeonMapScanner.STATE_UNDISCOVERED;

    public static int mapStateAt(int idx) {
        return !DungeonMapScanner.isCalibrated() || idx < 0 || idx >= GRID * GRID ? -1 : DungeonMapScanner.stateAt(idx);
    }

    /** @return the room identity for any cell of a room (every tile/connector of a multi-tile room gives
     *  the same entry), or null. */
    public static RoomEntry roomEntryAt(int idx) {
        if (idx < 0 || idx >= GRID * GRID) {
            return null;
        }
        RoomGroup group = groupAt(idx);
        return group != null ? group.entry : roomEntryGrid[idx];
    }

    /** @return every grid cell index (tiles and connectors) of the room containing {@code idx}, or just
     *  {@code idx} when it isn't part of a known room. */
    public static int[] roomCellIndices(int idx) {
        RoomGroup group = groupAt(idx);
        return group != null ? group.cells.clone() : new int[]{idx};
    }

    /** @return {@code [minX, minZ, maxX, maxZ]} world bounds of the whole room containing {@code idx} (each
     *  tile's 32x32 footprint, same box {@code SecretWaypointsFeature}'s mimic check builds per tile). */
    public static int[] roomWorldBounds(int idx) {
        RoomGroup group = groupAt(idx);
        int minGX = group != null ? group.minGX : idx % GRID;
        int maxGX = group != null ? group.maxGX : idx % GRID;
        int minGZ = group != null ? group.minGZ : idx / GRID;
        int maxGZ = group != null ? group.maxGZ : idx / GRID;
        return new int[]{START_X + minGX * HALF_ROOM - 16, START_Z + minGZ * HALF_ROOM - 16,
                START_X + maxGX * HALF_ROOM + 16, START_Z + maxGZ * HALF_ROOM + 16};
    }

    /** Real bug found and fixed (2026-09-14, code review + the reference e42d3316 "reset when entering
     *  boss"): {@link #gridCellFor} clamps to the 11x11 grid, so standing in a boss room (outside the
     *  -201..-9 dungeon footprint) mapped to corner cell (10,10) and solvers could "match" whatever room
     *  was identified there. @return the player's current room cell index, or -1 when there's no
     *  player, the player is in boss, or the player is outside the dungeon grid footprint. */
    public static int currentRoomIndex() {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || isInBoss()) {
            return -1;
        }
        Vec3 pos = client.player.position();
        if (!insideGridFootprint(pos.x, pos.z)) {
            return -1;
        }
        int[] cell = gridCellFor(pos);
        return cell[0] + cell[1] * GRID;
    }

    /** Whether (x, z) is over a room slot of the CURRENT floor's grid. It used to test the full 6x6 for every floor,
     *  and on Floor 1 the boss arena's near half is inside that 6x6 (slots 4..5, row 5) - so entering Bonzo's room
     *  did not latch the boss state until he walked deep into it, and the map kept scanning the arena as rooms. */
    static boolean insideGridFootprint(double x, double z) {
        long roomIndexX = Math.round((x - START_X) / 32.0);
        long roomIndexZ = Math.round((z - START_Z) / 32.0);
        int[] rooms = currentFloorRooms();
        return roomIndexX >= 0 && roomIndexX < rooms[0] && roomIndexZ >= 0 && roomIndexZ < rooms[1];
    }

    /** @return true while the player is in (or has entered, this run) the current floor's boss room -
     *  real F7/M7 boss-phase detection ({@link DungeonState#isBossPhaseActive()}, which is also forced
     *  on by /killer560 sim) OR the per-floor boss-room bounds. The bounds check also
     *  requires being outside the room-grid footprint, since the F1-F4 boxes overlap the
     *  grid's corner cells. Latched until the next grid reset (dungeon entry / world change). */
    public static boolean isInBoss() {
        return bossLatched || DungeonState.isBossPhaseActive();
    }

    private static void updateBossState(Minecraft client, boolean inDungeon) {
        if (bossLatchGraceTicks > 0) {
            bossLatchGraceTicks--;
            return;
        }
        if (!inDungeon || bossLatched || client.player == null) {
            return;
        }
        String floor = DungeonState.getFloor();
        int floorNumber = floor != null && !floor.isEmpty() && Character.isDigit(floor.charAt(floor.length() - 1))
                ? floor.charAt(floor.length() - 1) - '0' : 0;
        if (floorNumber < 1 || floorNumber > 7) {
            return;
        }
        Vec3 pos = client.player.position();
        if (pos.x == 0.0 && pos.y == 100.0 && pos.z == 0.0) {
            return; // still at the post-world-change placeholder, not a real position yet
        }
        if (BOSS_ROOM_BOUNDS[floorNumber - 1].contains(pos.x, pos.y, pos.z) && !insideGridFootprint(pos.x, pos.z)) {
            bossLatched = true;
            LOGGER.info("[LiveMap] Boss room entered (floor={} pos={},{},{}) - room matching disabled, solvers reset",
                    floor, (int) pos.x, (int) pos.y, (int) pos.z);
        }
    }

    /**
     * The type of the room he is standing in, as the map draws it ("BLOOD", "NORMAL", "PUZZLE", ...: the room database's
     * type once identified, else the dungeon map item's color), or null when the map does not know: no player, boss,
     * outside the grid, not part of a known room, or neither identified nor colored on the map item. Unlike the
     * painter's {@code roomType} this never falls back to "NORMAL" as a guess. Blood Camp's room gate.
     */
    public static String currentRoomType() {
        return roomTypeOfIndex(currentRoomIndex());
    }

    /** The centre (y 75) of the room tile the map knows as the Blood Room, or null: Blood Camp's anchor before it ever saw the Watcher. */
    public static Vec3 bloodRoomCenter() {
        for (RoomGroup g : groupsView()) {
            if ("BLOOD".equals(roomTypeOfIndex(g.mainIdx))) {
                return new Vec3(START_X + 16.0 * (g.mainIdx % GRID), 75.0, START_Z + 16.0 * (g.mainIdx / GRID));
            }
        }
        return null;
    }

    /** {@link #currentRoomType} for the room over world (x, z) instead of the player's: null in boss, outside the grid
     *  or when the map does not know. The Dungeon Breaker's fairy guard asks it about the block, not the player. */
    public static String roomTypeAt(double x, double z) {
        if (Minecraft.getInstance().player == null || isInBoss() || !insideGridFootprint(x, z)) {
            return null;
        }
        int[] cell = gridCellFor(new Vec3(x, 0.0, z));
        return roomTypeOfIndex(cell[0] + cell[1] * GRID);
    }

    /** The identified room's name over world (x, z), or null (boss, outside the grid, not identified). Auto Routes'
     *  run memory names the room each secret was got in. */
    public static String roomNameAt(double x, double z) {
        if (Minecraft.getInstance().player == null || isInBoss() || !insideGridFootprint(x, z)) {
            return null;
        }
        int[] cell = gridCellFor(new Vec3(x, 0.0, z));
        RoomEntry e = roomEntryAt(cell[0] + cell[1] * GRID);
        return e == null ? null : e.name;
    }

    /** Fairy and Entrance rooms (the green one on the map) never get a Room Cleared alert: there is nothing to clear in
     *  them, so the map's cleared state is not a fight he finished (killer560, 2026-10-18). */
    public static boolean isNoClearAlertRoom(int idx) {
        String type = roomTypeOfIndex(idx);
        return "FAIRY".equals(type) || "ENTRANCE".equals(type);
    }

    /** The type of the room over a cell as {@link #currentRoomType} gives it, or null when the map does not know. */
    public static String roomTypeOfIndex(int idx) {
        if (idx < 0) {
            return null;
        }
        RoomGroup group = groupAt(idx);
        if (group == null) {
            return null;
        }
        if (group.entry != null && group.entry.type != null && !group.entry.type.isEmpty()) {
            return group.entry.type.toUpperCase(java.util.Locale.ROOT);
        }
        return mapColorType(group.mainIdx);
    }

    /** Names of the puzzle rooms identified on the map this run (Puzzle HUD under Funny Map). */
    public static List<String> identifiedPuzzleNames() {
        List<String> out = new ArrayList<>();
        for (RoomGroup g : groupsView()) {
            if (g.entry != null && "PUZZLE".equalsIgnoreCase(g.entry.type) && !out.contains(g.entry.name)) {
                out.add(g.entry.name);
            }
        }
        return out;
    }

    /** Whether a room with this database name has been identified on the map this run (Rare Room Alert). */
    public static boolean hasIdentifiedRoom(String name) {
        for (RoomGroup g : groupsView()) {
            if (g.entry != null && name.equals(g.entry.name)) {
                return true;
            }
        }
        return false;
    }

    public static RoomEntry currentRoomEntry() {
        int idx = currentRoomIndex();
        return idx < 0 ? null : roomEntryAt(idx);
    }

    /** For real puzzle solvers (e.g. {@code BoulderSolverFeature}) that need to translate a puzzle's own
     *  stored relative coordinates into real world positions for THIS run, the same way
     *  {@link #identifiedRoomsWithRotation()} already does for Secret Waypoints - just narrowed to
     *  whichever single room the player is currently standing in (any tile of it). @return
     *  {@code [clayX, clayZ, rotationDegrees]}, or null if the current room's identity/rotation aren't
     *  both known yet. */
    public static int[] currentRoomClayAndRotation() {
        int idx = currentRoomIndex();
        if (idx < 0) {
            return null;
        }
        RoomGroup group = groupAt(idx);
        if (group == null) {
            return roomEntryGrid[idx] == null || rotationGrid[idx] < 0 ? null
                    : new int[]{clayXGrid[idx], clayZGrid[idx], rotationGrid[idx]};
        }
        int r = rotationSourceIdx(group);
        return group.entry == null || r < 0 ? null : new int[]{clayXGrid[r], clayZGrid[r], rotationGrid[r]};
    }

    // Interactive map / pathing accessors (package-private, main thread)

    public static int resetGeneration() {
        return resetGeneration;
    }

    /** A new run inside the same world (the boss sim restarting its fight): everything keyed to the run generation starts over. */
    public static void newRun() {
        resetGeneration++;
    }

    /** See {@link #mapVersion}. Rebuilds the grouping first if it is due, as every reader of it does. */
    static int mapVersion() {
        ensureGroups();
        return mapVersion;
    }

    /** Client ticks since load - the invalidation key for every per-frame render cache in this package. */
    static int tickCount() {
        return tickCounter;
    }

    static List<RoomGroup> groupsView() {
        ensureGroups();
        return groups;
    }

    /** @return the room group id owning this cell, or -1. */
    static int groupIdAt(int idx) {
        ensureGroups();
        return idx >= 0 && idx < GRID * GRID ? groupOfCell[idx] : -1;
    }

    /** World-scanned tile, else what the dungeon map item shows (rooms from grouping, doors from the map). */
    static Tile effectiveTile(int idx) {
        Tile tile = grid[idx];
        if (tile != Tile.UNKNOWN) {
            return tile;
        }
        return groupIdAt(idx) >= 0 ? Tile.ROOM : DungeonMapScanner.doorTileAt(idx);
    }

    public static boolean isWorldScanned(int idx) {
        return grid[idx] != Tile.UNKNOWN;
    }

    /** The room the scan itself named tile {@code idx}, or null; {@link #scannedCore} is what it read there. */
    static RoomEntry scannedEntry(int idx) {
        return roomEntryGrid[idx];
    }

    /** {clayX, clayZ, rotation} read off tile {@code idx}'s own blocks, or null. */
    static int[] pieceClay(int idx) {
        return pieceClay[idx];
    }

    static int scannedCore(int idx) {
        return coreGrid[idx];
    }

    /** Whether the world scan read cell {@code idx} in a loaded chunk and found nothing there (see {@link #seenEmpty}). */
    public static boolean seenEmpty(int idx) {
        return seenEmpty[idx];
    }

    /**
     * Test hook (testkit 1105-logic-mapinfer-live): replaces the scanned floor with one written as text, as the world scan
     * would have left it, in {@link MapInference#testInfer}'s format with 'W', 'B' and 'E' for a wither, blood and entrance
     * door. Each room letter's tiles get the entry {@code rooms[letter]} = "Name|shape|TYPE". Then the grouping is rebuilt
     * from it like any scan.
     */
    public static void testLoadFloor(String[] rows, String[] rooms) {
        resetGrid("test floor");
        RoomEntry[] entries = new RoomEntry[rooms.length];
        for (int i = 0; i < rooms.length; i++) {
            String[] p = rooms[i].split("\\|");
            entries[i] = new RoomEntry();
            entries[i].name = p[0];
            entries[i].shape = p[1];
            entries[i].type = p[2];
            if (p.length > 3) {
                entries[i].secrets = Integer.parseInt(p[3]);
            }
        }
        for (int gz = 0; gz < rows.length; gz++) {
            for (int gx = 0; gx < rows[gz].length(); gx++) {
                char ch = rows[gz].charAt(gx);
                int idx = gx + gz * GRID;
                if (ch >= 'a' && ch <= 'z' && (ch != 'x' || entries.length > 'x' - 'a')) {
                    grid[idx] = Tile.ROOM;
                    roomEntryGrid[idx] = entries[ch - 'a'];
                } else if (ch == '=') {
                    grid[idx] = Tile.ROOM;
                } else if (ch == 'D') {
                    grid[idx] = Tile.DOOR_NORMAL;
                } else if (ch == 'W') {
                    grid[idx] = Tile.DOOR_WITHER;
                } else if (ch == 'B') {
                    grid[idx] = Tile.DOOR_BLOOD;
                } else if (ch == 'E') {
                    grid[idx] = Tile.DOOR_ENTRANCE;
                } else if (ch == '#' || ch == 'x') {
                    seenEmpty[idx] = true;
                }
            }
        }
        groupsDirty = true;
    }

    /** Test hook (testkit 1204-logic-map-corner): the start corner calibrating would pick, "x,z,size". */
    public static String testCorner(int floor, int mx, int mz, int len) {
        return DungeonMapScanner.testCorner(floor, mx, mz, len);
    }

    /** Test hook (testkit 1202-logic-br-minimap): gives every tile of the room named {@code name} on the test floor a found clay corner and rotation. */
    public static void testSetRotation(String name, int clayX, int clayZ, int rotation) {
        ensureGroups();
        for (RoomGroup g : groups) {
            if (g.entry != null && name.equals(g.entry.name)) {
                for (int t : g.tiles) {
                    clayXGrid[t] = clayX;
                    clayZGrid[t] = clayZ;
                    rotationGrid[t] = rotation;
                }
            }
        }
        mapVersion++;
    }

    /** Test hook (testkit 1121-logic-map-atlas-split): sets the map item's reading ({@link DungeonMapScanner#testSetCells}
     *  format) over the floor {@link #testLoadFloor} left, and returns the rebuilt grouping as "rooms|Name:tiles/cells ...". */
    public static String testLoadMap(String[] rows) {
        DungeonMapScanner.testSetCells(rows);
        groupsDirty = true;
        ensureGroups();
        StringBuilder sb = new StringBuilder().append(groups.size()).append('|');
        for (RoomGroup g : groups) {
            sb.append(g.entry != null ? g.entry.name : "?").append(':').append(g.tiles.length).append('/')
                    .append(g.cells.length).append(' ');
        }
        return sb.toString().trim();
    }

    /** Test hook (testkit 1222-logic-layout-guess-live): as {@link #testLoadMap} with the map item's room types and door
     *  kinds too, in {@link PredictedLayout#testGuess}'s format. */
    public static void testLoadMapColors(String[] rows) {
        DungeonMapScanner.testSetColors(rows);
        groupsDirty = true;
        ensureGroups();
    }

    /** Test hook (testkit 1117-logic-maplabel-shape): the label center {gx, gz} of the room named {@code name} after {@link #testLoadFloor}, or null. */
    public static float[] testLabel(String name) {
        ensureGroups();
        for (RoomGroup g : groups) {
            if (g.entry != null && name.equals(g.entry.name)) {
                return new float[]{g.labelGX, g.labelGZ};
            }
        }
        return null;
    }

    /**
     * The action bar's own per-room secret count, which is the number Hypixel shows HIM.
     *
     * <p>Public because {@code DungeonInfoFeature} needs it: that class was deriving a per-room count by
     * subtracting the tab list's run total, and the tab list's total is the WHOLE TEAM's - so every secret a
     * teammate found anywhere on the floor was credited to whichever room he happened to be standing in.
     * The action bar line is per room and is already parsed here.
     *
     * @return the count, or -1 when no action bar line has been seen for that room this run
     */
    public static int foundSecretsForRoom(String roomName) {
        return foundSecrets(roomName);
    }

    /** The room's secrets the action bar last showed as taken, 0 when it has shown none. */
    public static int barSecrets(String roomName) {
        long[] line = barLines.get(roomName);
        return line == null ? 0 : (int) line[0];
    }

    /**
     * A secret of his was just taken at (x, z) - a click or a pickup, counted on the packet. The map's count otherwise
     * waits for the action bar's next line, so a room left straight after a secret read one short until he came back in
     * (killer560, 2026-10-19: "it says 4/5 but if I go back in it updates"). The action bar still corrects it, once it has heard of this one.
     */
    /**
     * @param told the server said so (a bat's death, a pickup), so the bar may have counted it already; a click never is
     * @return whether the room's count holds it (not when it already showed its total)
     */
    public static boolean noteSecretTakenAt(double x, double z, boolean told) {
        DungeonLayout layout = DungeonLayout.capture();
        int id = layout.roomAtWorld(x, z);
        if (id < 0) {
            return false;
        }
        String name = layout.name(id);
        for (RoomGroup g : groupsView()) {
            if (g.entry != null && name != null && name.equals(g.entry.name) && g.entry.secrets > 0) {
                long[] line = barLines.get(name);
                if (told && line != null && line[1] > 0 && System.currentTimeMillis() - line[2] <= BAR_FIRST_MS) {
                    line[1]--;
                    return true;
                }
                int prev = Math.max(0, foundSecretsByRoom.getOrDefault(name, 0));
                unheardSecrets.computeIfAbsent(name, k -> new ArrayList<>())
                        .add(new long[]{System.currentTimeMillis(), ServerLag.mark(), prev < g.entry.secrets ? 1 : 0});
                if (prev >= g.entry.secrets) {
                    return false;
                }
                foundSecretsByRoom.put(name, prev + 1);
                mapVersion++;
                return true;
            }
        }
        return false;
    }

    /** A {@link #noteSecretTakenAt} that returned true, taken back: what was counted at (x, z) was no secret (a locked chest).
     *  Never below what the bar said: that one is out of the count already. */
    public static void noteSecretUndoneAt(double x, double z) {
        DungeonLayout layout = DungeonLayout.capture();
        int id = layout.roomAtWorld(x, z);
        String name = id < 0 ? null : layout.name(id);
        Integer prev = name == null ? null : foundSecretsByRoom.get(name);
        long[] line = name == null ? null : barLines.get(name);
        if (prev != null && prev > (line == null ? 0 : line[0])) {
            foundSecretsByRoom.put(name, prev - 1);
            mapVersion++;
        }
    }

    /** Every secret the map counts on this floor. */
    public static int foundSecretsTotal() {
        int sum = 0;
        for (int found : foundSecretsByRoom.values()) {
            sum += found;
        }
        return sum;
    }

    static int foundSecrets(String roomName) {
        Integer found = roomName == null ? null : foundSecretsByRoom.get(roomName);
        return found == null ? -1 : found;
    }

    /** {@link #foundSecrets} as the map's label shows it: without the ones Hypixel's own line has not had the time to show. */
    static int shownSecrets(String roomName) {
        int found = foundSecrets(roomName);
        List<long[]> unheard = unheardSecrets.get(roomName);
        for (int i = unheard == null ? 0 : unheard.size(); i-- > 0; ) {
            found -= (int) unheard.get(i)[2];
        }
        long[] line = barLines.get(roomName);
        return line == null ? found : Math.max(found, (int) line[0]);
    }

    /** @return {@code [clayX, clayZ, rotation]} of a room, or null while identity/rotation are unknown. */
    static int[] clayAndRotation(RoomGroup group) {
        int r = rotationSourceIdx(group);
        return group.entry == null || r < 0 ? null : new int[]{clayXGrid[r], clayZGrid[r], rotationGrid[r]};
    }
}
