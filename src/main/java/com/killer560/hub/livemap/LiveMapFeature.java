package com.killer560.hub.livemap;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.chunkcache.ChunkCacheManager;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.puzzlesolvers.BeamsSolverConfig;
import com.killer560.hub.puzzlesolvers.BlazeSolverConfig;
import com.killer560.hub.puzzlesolvers.BoulderSolverConfig;
import com.killer560.hub.puzzlesolvers.IceFillSolverConfig;
import com.killer560.hub.puzzlesolvers.QuizSolverConfig;
import com.killer560.hub.puzzlesolvers.WaterSolverConfig;
import com.killer560.hub.puzzlesolvers.WeirdosSolverConfig;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.DungeonRun;
import com.killer560.hub.secretwaypoints.SecretWaypointsConfig;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    private static volatile boolean namesShown = false;

    public static boolean namesShown() {
        return namesShown;
    }

    static final int GRID = 11;
    public static final int START_X = -185;
    public static final int START_Z = -185;
    static final int HALF_ROOM = 16;
    /** Bumped on every grid reset so the interactive map can drop per-run state (cleared-by, selections). */
    private static int resetGeneration = 0;
    /** Bumped every client tick. Renderers key their per-frame caches off this (fps report 2026-09-20: the map
     *  rebuilt the party list, the layout snapshot and every room label on every single frame). */
    private static int tickCounter = 0;
    /** Bumped whenever anything the map paints from in this class changes: the room grouping (rebuilt on every grid,
     *  tile-identity or map-item change), a grid reset, or a room's found-secrets count. {@link MapDrawCache}'s key. */
    private static int mapVersion = 0;

    public enum Tile {
        UNKNOWN, ROOM, DOOR_NORMAL, DOOR_WITHER, DOOR_BLOOD, DOOR_ENTRANCE
    }

    private static final Tile[] grid = new Tile[GRID * GRID];
    /** Cells the world scan read in a loaded chunk and found nothing in: a slot with no room, a gap with no door. */
    private static final boolean[] seenEmpty = new boolean[GRID * GRID];
    /** Cells whose chunk the server just sent ({@link #onChunkArrived}), read on the next tick without the 250 ms wait. */
    private static final boolean[] arrivedCell = new boolean[GRID * GRID];
    private static boolean anyArrived;
    /** Per-tile core-hash match (even cells only). Room-level identity lives on {@link RoomGroup#entry}. */
    private static final RoomEntry[] roomEntryGrid = new RoomEntry[GRID * GRID];
    /** The core a tile was identified by, 0 when its name came another way (the sim). */
    private static final int[] coreGrid = new int[GRID * GRID];
    /** Rotation/corner, stored on the tile whose corner (or, for bounding-box hits, the group's main tile)
     *  carried the marker; resolved per room by {@link #rotationSourceIdx(RoomGroup)}. */
    private static final int[] rotationGrid = new int[GRID * GRID];
    private static final int[] clayXGrid = new int[GRID * GRID];
    private static final int[] clayZGrid = new int[GRID * GRID];
    private static final long[] rotationRetryAtMs = new long[GRID * GRID];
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
    private static final List<RoomGroup> groups = new ArrayList<>();
    private static boolean groupsDirty = true;
    /** Per-room secrets found, from the action bar's "x/y Secrets" (the ActionBarParser). */
    private static final Map<String, Integer> foundSecretsByRoom = new HashMap<>();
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
        InteractiveMapFeature.register();
    }

    /** A published sim floor's room-slot bounding box {@code {minCol, minRow, maxCol, maxRow}}, or null. */
    private static int[] simRoomExtent;

    /** See {@link #simRoomExtent}; what {@link MapPainter#gridExtent} fits a sim floor to. */
    static int[] simRoomExtent() {
        return simRoomExtent;
    }

    private static void resetGrid(String reason) {
        simRoomExtent = null;
        java.util.Arrays.fill(grid, Tile.UNKNOWN);
        java.util.Arrays.fill(seenEmpty, false);
        java.util.Arrays.fill(arrivedCell, false);
        anyArrived = false;
        java.util.Arrays.fill(roomEntryGrid, null);
        java.util.Arrays.fill(coreGrid, 0);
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
        MapPainter.forgetMimics();
        DungeonMapScanner.reset();
        PartyMapIntel.reset();
        com.killer560.hub.partydata.PartyDataFeature.resetRun();
        bossLatched = false;
        LOGGER.info("[LiveMap] {} - grid reset (floor={})", reason, DungeonState.getFloor());
    }

    /** Real bug found and fixed (2026-09-14, code review): room scanning used to run ONLY while Live Map
     *  itself was enabled, so every puzzle solver and Secret Waypoints (all of which read
     *  {@link #currentRoomEntry()}/{@link #identifiedRoomsWithRotation()}) silently did nothing unless
     *  Live Map was also on. Scanning now runs whenever ANY consumer needs it; the HUD element still only
     *  draws when Live Map itself is enabled. */
    private static String scanConsumers() {
        StringBuilder sb = new StringBuilder();
        if (LiveMapConfig.getInstance().isEnabled()) sb.append("LiveMap,");
        // Wither Doors reads the held map (its doors, the Fairy door) and the layout whenever it is on (2026-10-15).
        if (com.killer560.hub.witherdoors.WitherDoorsConfig.getInstance().isEnabled()) sb.append("WitherDoors,");
        if (com.killer560.hub.livemap.predict.PredictiveRoomsConfig.getInstance().isAnyOn()) sb.append("PredictiveRooms,");
        if (SecretWaypointsConfig.getInstance().isEnabled()) sb.append("SecretWaypoints,");
        if (BoulderSolverConfig.getInstance().isEnabled()) sb.append("Boulder,");
        if (QuizSolverConfig.getInstance().isEnabled()) sb.append("Quiz,");
        if (IceFillSolverConfig.getInstance().isEnabled()) sb.append("IceFill,");
        if (com.killer560.hub.puzzlesolvers.TicTacToeSolverConfig.getInstance().isEnabled()) sb.append("TicTacToe,");
        if (com.killer560.hub.puzzlesolvers.TeleportMazeSolverConfig.getInstance().isEnabled()) sb.append("TeleportMaze,");
        if (com.killer560.hub.puzzlesolvers.IcePathSolverConfig.getInstance().isEnabled()) sb.append("IcePath,");
        if (WeirdosSolverConfig.getInstance().isEnabled()) sb.append("Weirdos,");
        if (WaterSolverConfig.getInstance().isEnabled()) sb.append("Water,");
        if (BeamsSolverConfig.getInstance().isEnabled()) sb.append("Beams,");
        if (BlazeSolverConfig.getInstance().isEnabled()) sb.append("Blaze,");
        // Teleport Pathing folded into Interactive Map itself (killer560: "the entire portion of interactive
        // map is the teleport pathing") - no separate flag left to report here.
        if (LiveMapConfig.getInstance().isInteractiveMapEnabled()) sb.append("InteractiveMap,");
        // The insta-clear recorder reads room states off the dungeon map, which is only sampled while scanning.
        if (com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED
                && com.killer560.hub.autosecret.InstaClearTracker.wantsMapScan()) sb.append("InstaClear,");
        return sb.length() == 0 ? "" : sb.substring(0, sb.length() - 1);
    }

    private static void tick() {
        tickCounter++;
        Minecraft client = Minecraft.getInstance();
        MiniBossMapMarker.tick(client, tickCounter);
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
            MapPainter.onMimicKillTick(client);   // his mimic kill latches its room red, both builds
        }

        // In the SIM the floor is PUBLISHED, not scanned - see publishSimFloor.
        //
        // The world scan reads the vanilla dungeon map item and the clay markers Hypixel puts in each room,
        // and a singleplayer sim has neither. It therefore found nothing, every tick, and overwrote anything
        // else that tried to fill the grid: "[LiveMap] Room groups rebuilt: rooms=0" in every sim log. That is
        // why the map, the interactive map and every pathfinder that reads the layout were all blank in
        // there, and why the map feature could not be tested in the sim at all.
        boolean sim = com.killer560.hub.roomsim.SimState.isActive();
        // The consumer list (fifteen config reads and a string) is only built where a scan could happen at all: it
        // used to be built every tick in every world (FPS sweep, 2026-10-07). isInBoss is a plain read, so the order
        // of the tests changes nothing else.
        if (transferTick >= 0 && tickCounter - transferTick > TRANSFER_HOLD_TICKS) {
            transferTick = -1;
        }
        // A held run (left mid-run, this world not yet judged) keeps its grid: scanning the new world into it is what
        // mixed two dungeons' doors and rooms (mapstale-1203). The scan starts once it is a rejoin or the grid is reset.
        boolean scanning = inDungeon && !isInBoss() && !sim && transferTick < 0 && !DungeonRun.holding() && !scanConsumers().isEmpty();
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
        com.killer560.hub.roomsim.SimWitherDoors.publish(roomCells, doorCells, names);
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
        int[] rooms = MapPainter.currentFloorRooms();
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
        }
    }

    /** Reads only the cells whose chunk just arrived (see {@link #onChunkArrived}). */
    private static void scanArrived(Minecraft client) {
        anyArrived = false;
        if (client.level == null) {
            return;
        }
        int[] rooms = MapPainter.currentFloorRooms();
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

        ensureGroups();
        long nowMs = System.currentTimeMillis();
        for (RoomGroup group : groups) {
            if (rotationSourceIdx(group) >= 0 || nowMs < rotationRetryAtMs[group.mainIdx]) {
                continue;
            }
            // Throttled to 1s per room: each attempt is a full 255-block roof column scan per tile.
            rotationRetryAtMs[group.mainIdx] = nowMs + 1000;
            findRoomRotation(client, group);
        }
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
        groupsDirty = true;
        LOGGER.info("[MapScan] tile {},{} identified:{} {} (core {} at {},{}, type={} shape={})", idx % GRID, idx / GRID, how,
                entry.name, core, wx, wz, entry.type, entry.shape);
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

    private static void ensureGroups() {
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
            int main = tileList.get(0);
            for (int t : tileList) {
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

    private static RoomGroup groupAt(int idx) {
        ensureGroups();
        int gid = idx >= 0 && idx < GRID * GRID ? groupOfCell[idx] : -1;
        return gid >= 0 ? groups.get(gid) : null;
    }

    /** The reference {@code ActionBarParser}: the action bar's "x/y Secrets" is the current room's count;
     *  only trusted when y matches the room's database secret total. */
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
        try {
            int found = Integer.parseInt(m.group(1));
            int max = Integer.parseInt(m.group(2));
            if (max == group.entry.secrets) {
                Integer before = foundSecretsByRoom.put(group.entry.name, found);
                if (before == null || before != found) {
                    LOGGER.info("[MapScan] {} secrets {} -> {}/{} (action bar)", group.entry.name, before, found, max);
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
    static boolean doorGap(int roofHeight, boolean gateBricks) {
        return roofHeight == 73 || roofHeight == 74 || roofHeight == 81 || roofHeight == 82 || gateBricks;
    }

    /** The green room's gate (its infested bricks, before the start) stands in this gap. */
    private static boolean entranceGate(Minecraft client, int x, int z) {
        return com.killer560.hub.doorhelpers.ClearWitherDoors.real(client.level, new BlockPos(x, 69, z)).is(Blocks.INFESTED_CHISELED_STONE_BRICKS);
    }

    private static Tile classifyDoor(Minecraft client, int x, int z) {
        BlockState state = com.killer560.hub.doorhelpers.ClearWitherDoors.real(client.level, new BlockPos(x, 69, z));
        if (state.is(McBlocks.RED_TERRACOTTA)) {
            return Tile.DOOR_BLOOD;
        }
        if (state.is(Blocks.COAL_BLOCK)) {
            return Tile.DOOR_WITHER;
        }
        return state.is(Blocks.INFESTED_CHISELED_STONE_BRICKS) ? Tile.DOOR_ENTRANCE : Tile.DOOR_NORMAL;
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

    /** For {@link com.killer560.hub.dungeonalerts.RoomAlerts}' Room Cleared alert: true once the room at
     *  this identified-room index has been cleared - Hypixel's own dungeon map turns the tile green
     *  (cleared AND every secret found) or shows its plain cleared checkmark (objective done, secrets
     *  still missing); either counts here. Anything else (discovered/failed/unopened/undiscovered)
     *  does not. Package-private {@link DungeonMapScanner#stateAt} is the same source the map's own
     *  checkmark rendering already reads (see that class's doc), just exposed for another package. */
    public static boolean isRoomCleared(int idx) {
        // The sim has no map item; it says which rooms it cleared itself (SimMobs -> SimRoomState), the same source
        // MapPainter.visibleState already paints from.
        if (com.killer560.hub.roomsim.SimState.isActive()) {
            RoomEntry entry = roomEntryAt(idx);
            // stateFor, not isCleared: a solved sim puzzle is painted green there (as Hypixel's map shows it), and the
            // Water Board chest waits on this (acslow3-1115).
            int sim = entry == null ? -1 : com.killer560.hub.roomsim.SimRoomState.stateFor(entry.name);
            if (sim == DungeonMapScanner.STATE_GREEN || sim == DungeonMapScanner.STATE_CLEARED) {
                return true;
            }
        }
        int state = DungeonMapScanner.stateAt(idx);
        return state == DungeonMapScanner.STATE_GREEN || state == DungeonMapScanner.STATE_CLEARED;
    }

    /** The sim turned this door cell into a wither door ({@code SimDoors.witherDoorsAround}); its map tile follows. */
    public static void setSimDoorWither(int idx) {
        if (!com.killer560.hub.roomsim.SimState.isActive() || idx < 0 || idx >= GRID * GRID) {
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
        return DungeonMapScanner.isCalibrated() || com.killer560.hub.roomsim.SimState.isActive();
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
    private static boolean insideGridFootprint(double x, double z) {
        long roomIndexX = Math.round((x - START_X) / 32.0);
        long roomIndexZ = Math.round((z - START_Z) / 32.0);
        int[] rooms = MapPainter.currentFloorRooms();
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

    private static String roomTypeOfIndex(int idx) {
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
        return MapPainter.mapColorType(group.mainIdx);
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

    /**
     * The grid cell a point of the drawn map (in map units, see {@link MapPainter#cellPos}) acts on. killer560
     * (2026-10-12): "There are these gaps in rooms between where interactive map thinks tiles are" - the strip
     * between two tiles of one room (a connector cell) used to resolve to the room's MAIN tile, so hovering or
     * pressing the join inside Waterfall lit up and went to its far-left tile. Now a connector cell of a room is the
     * room's tile nearest the point (center to point, in map units), so the strip splits down its middle between the
     * tiles either side. Door cells between rooms and empty cells are returned as they are (a door is a target of its
     * own). -1 off the grid.
     */
    /**
     * Whether a point of the drawn map is on the strip joining two tiles of one room (a connector cell of a room):
     * real floor of that room, which a press goes to as it is (killer560, 2026-10-12: "since there is a room there that
     * is actual tangible space"), not to a tile.
     */
    public static boolean onRoomStrip(double ux, double uz) {
        int gx = MapPainter.unitToGrid(ux);
        int gz = MapPainter.unitToGrid(uz);
        return gx >= 0 && gz >= 0 && (gx % 2 != 0 || gz % 2 != 0) && groupIdAt(gx + gz * GRID) >= 0;
    }

    public static int mapCellAt(double ux, double uz) {
        int gx = MapPainter.unitToGrid(ux);
        int gz = MapPainter.unitToGrid(uz);
        if (gx < 0 || gz < 0) {
            return -1;
        }
        int cell = gx + gz * GRID;
        boolean tile = gx % 2 == 0 && gz % 2 == 0;
        int gid = groupIdAt(cell);
        if (gid < 0) {
            // A drawn cell of a predicted room (tile or strip) with no scan under it acts as its scanned tile nearest
            // to it, the way a strip of a scanned room does.
            gid = predictedGroupId(gx, gz);
            if (gid < 0) {
                return cell;
            }
        } else if (tile) {
            return cell;
        }
        RoomGroup group = groupsView().get(gid);
        int best = group.mainIdx;
        double bestD = Double.MAX_VALUE;
        for (int t : group.tiles) {
            int tx = t % GRID;
            int tz = t / GRID;
            double cx = MapPainter.cellPos(tx) + MapPainter.cellSize(tx) / 2.0;
            double cz = MapPainter.cellPos(tz) + MapPainter.cellSize(tz) / 2.0;
            double d = (cx - ux) * (cx - ux) + (cz - uz) * (cz - uz);
            if (d < bestD) {
                bestD = d;
                best = t;
            }
        }
        return best;
    }

    /** The group of the scanned room a predicted room (Predictive Rooms, drawn on the map with no scan under it) belongs
     *  to, for a drawn cell of that prediction (a tile, or the strip between its tiles); -1 when the cell is not part of
     *  one or none of its tiles is scanned. The draw and the click read the same {@code certainTiles}. */
    private static int predictedGroupId(int gx, int gz) {
        if (!com.killer560.hub.livemap.predict.PredictiveRoomsConfig.getInstance().isEnabled()
                || !PredictedRoomsPainter.shown()) {
            return -1;
        }
        for (com.killer560.hub.livemap.predict.RoomPredictor.Prediction p
                : com.killer560.hub.livemap.predict.RoomPredictor.predictionsView()) {
            if (!certainCovers(p.certainTiles(), gx, gz)) {
                continue;
            }
            for (int t : p.certainTiles()) {
                int gid = groupIdAt(t);
                if (gid >= 0) {
                    return gid;
                }
            }
        }
        return -1;
    }

    private static boolean contains(int[] tiles, int t) {
        for (int v : tiles) {
            if (v == t) {
                return true;
            }
        }
        return false;
    }

    /** Whether the tile, or the strip cell, is drawn from these tiles: a strip needs the tile on each side of it. */
    private static boolean certainCovers(int[] tiles, int gx, int gz) {
        for (int x = gx - gx % 2; x <= gx + gx % 2; x += 2) {
            for (int z = gz - gz % 2; z <= gz + gz % 2; z += 2) {
                if (x < 0 || z < 0 || !contains(tiles, x + z * GRID)) {
                    return false;
                }
            }
        }
        return true;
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

    static int scannedCore(int idx) {
        return coreGrid[idx];
    }

    /** Whether the world scan read cell {@code idx} in a loaded chunk and found nothing there (see {@link #seenEmpty}). */
    public static boolean seenEmpty(int idx) {
        return seenEmpty[idx];
    }

    /**
     * Test hook (testkit 1105-logic-mapinfer-live): replaces the scanned floor with one written as text, as the world scan
     * would have left it, in {@link MapInference#testInfer}'s format. Each room letter's tiles get the entry
     * {@code rooms[letter]} = "Name|shape|TYPE". Then the grouping is rebuilt from it like any scan.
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
        }
        for (int gz = 0; gz < rows.length; gz++) {
            for (int gx = 0; gx < rows[gz].length(); gx++) {
                char ch = rows[gz].charAt(gx);
                int idx = gx + gz * GRID;
                if (ch >= 'a' && ch <= 'z') {
                    grid[idx] = Tile.ROOM;
                    roomEntryGrid[idx] = entries[ch - 'a'];
                } else if (ch == '=') {
                    grid[idx] = Tile.ROOM;
                } else if (ch == 'D') {
                    grid[idx] = Tile.DOOR_NORMAL;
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

    /**
     * A secret of his was just taken at (x, z) - a click or a pickup, counted on the packet. The map's count otherwise
     * waits for the action bar's next line, so a room left straight after a secret read one short until he came back in
     * (killer560, 2026-10-19: "it says 4/5 but if I go back in it updates"). The action bar still corrects it.
     */
    public static void noteSecretTakenAt(double x, double z) {
        DungeonLayout layout = DungeonLayout.capture();
        int id = layout.roomAtWorld(x, z);
        if (id < 0) {
            return;
        }
        String name = layout.name(id);
        for (RoomGroup g : groupsView()) {
            if (g.entry != null && name != null && name.equals(g.entry.name) && g.entry.secrets > 0) {
                int prev = Math.max(0, foundSecretsByRoom.getOrDefault(name, 0));
                foundSecretsByRoom.put(name, Math.min(g.entry.secrets, prev + 1));
                mapVersion++;
                return;
            }
        }
    }

    /** {@link #noteSecretTakenAt} taken back: what was counted at (x, z) was no secret (a locked chest). */
    public static void noteSecretUndoneAt(double x, double z) {
        DungeonLayout layout = DungeonLayout.capture();
        int id = layout.roomAtWorld(x, z);
        String name = id < 0 ? null : layout.name(id);
        Integer prev = name == null ? null : foundSecretsByRoom.get(name);
        if (prev != null && prev > 0) {
            foundSecretsByRoom.put(name, prev - 1);
            mapVersion++;
        }
    }

    static int foundSecrets(String roomName) {
        Integer found = roomName == null ? null : foundSecretsByRoom.get(roomName);
        return found == null ? -1 : found;
    }

    /** @return {@code [clayX, clayZ, rotation]} of a room, or null while identity/rotation are unknown. */
    static int[] clayAndRotation(RoomGroup group) {
        int r = rotationSourceIdx(group);
        return group.entry == null || r < 0 ? null : new int[]{clayXGrid[r], clayZGrid[r], rotationGrid[r]};
    }

    public static final class LiveMapHudElement extends BasicHud {
        public LiveMapHudElement() {
            super("live_map", "Dungeon Map", 10, 500);
        }

        /**
         * The map's outline: a fixed square, plus a 2px margin each side.
         *
         * <p>It is NOT an 11x11 grid of equal cells - rooms are 16 units and gaps 4, exactly like the real
         * dungeon map. Since 2026-10-04 it is also the SAME size for the whole run and on every floor:
         * killer560, "It should always have the same outline ... It shouldn't do this weird fill in and shrink
         * in real dungeons." It is {@link MapPainter#MAP_UNITS} (F7's full 6x6) at the Room Size setting, so
         * Room Size and the HUD editor's scale set the outline, and the floor only sets how big the grid is
         * drawn inside it ({@link MapPainter#floorFit}). Before this it was cut to the rooms revealed so far,
         * which is why the box changed shape as the floor was discovered.
         *
         * <p>Both {@link #width()}/{@link #height()} and the background {@link #renderMap} fills go through
         * here, which is the rule that matters: {@code HudElementRegistry} defines the element's on-screen size
         * as {@code width() * scale}, and a panel measured one way and drawn another is the bug that made the
         * Storage Overlay unclampable (see docs/LESSONS.md).
         */
        private static int mapPx() {
            return Math.round(MapPainter.MAP_UNITS * LiveMapConfig.getInstance().getRoomPx() / 16f) + 2 * MAP_MARGIN;
        }

        /**
         * Pixels of background between the rooms and the map's edge on each side. The map is a 128px box with the
         * 116px room grid inside it ({@code MapRenderer.renderBackground}, start corner 5,5 in {@code MapUtils}); 6 a side
         * gives the same 128px box, centered (2 until 2026-10-19, which left the rooms almost touching the border).
         */
        private static final int MAP_MARGIN = 6;

        @Override
        public int width() {
            return mapPx();
        }

        @Override
        public int height() {
            // killer560, 2026-09-20: "remove room name below map" - the HUD is exactly the map, plus the Extra Info
            // section under it when that is on (2026-10-07), measured from the same lines it draws.
            return mapPx() + extraInfoHeight(extraInfoLines());
        }

        /** Gap between the map and the Extra Info section, the room at its sides, and its text's size against the map. */
        private static final int EXTRA_GAP = 2;
        private static final int EXTRA_SIDE = 2;
        /**
         * Extra Info's text is drawn at {@code mapPx() / EXTRA_TEXT_MAP} of the font's size, at most 1. At the default
         * Room Size the map is 120 units, so the text is HALF the font's size: exactly one screen pixel per font pixel
         * at GUI scale 2 (two at GUI 4), so it stays sharp. It grows and shrinks with Room Size and the HUD scale like
         * the map itself. History: full size until 2026-10-07 ("Crypts 0/5  Deaths 0" filled the map's whole width),
         * then 0.75 in four rows ("The text under the map should also be smaller and fit better"), then half size in two
         * rows the same evening ("Try to make it smaller and only take up 2 rows"); 2026-10-15 the rows are centered and
         * filled ("lots of space to be used and it is used poorly") at the same sharp half size.
         */
        private static final float EXTRA_TEXT_MAP = 256f; // 240 until the map grew to 128px (2026-10-19): still half size

        /** The Extra Info text size, in map units per font unit. */
        static float extraTextScale() {
            // Times Extra Info Scale (to-do Doc, 2026-11-01: "Make the extra info overlay have a slider bar for the scale").
            return Math.min(1f, mapPx() / EXTRA_TEXT_MAP)
                    * com.killer560.hub.mapping.MappingConfig.getInstance().getExtraInfoScale();
        }

        /** One Extra Info row: a line's glyphs (8 font units) at {@link #extraTextScale()} and one unit under it. */
        static int extraRow() {
            return (int) Math.ceil(8 * extraTextScale()) + 1;
        }

        /**
         * The scale every Extra Info row is drawn at: {@link #extraTextScale()}, or smaller when the widest row would
         * not fit the map's width - one scale for all the rows, so the two rows always read as one block of text.
         */
        private static float extraDrawScale(List<String> lines) {
            net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
            float s = extraTextScale();
            int room = mapPx() - 2 * EXTRA_SIDE;
            for (String line : lines) {
                int tw = font.width(line);
                if (tw * s > room) {
                    s = room / (float) tw;
                }
            }
            return s;
        }

        /** Extra Info's lines, or none when the Map Extras toggle is off. One list for the drawing and the box. Built once
         *  a client tick (the score, crypts and deaths it shows change on ticks and chat lines): it was built twice a
         *  frame, by {@link #height()} and by the draw, each a dozen string concatenations and a score calculation. */
        private static List<String> extraInfoLines() {
            if (!com.killer560.hub.mapping.MappingConfig.getInstance().isExtraInfoEnabled()) {
                return List.of();
            }
            int tick = tickCount();
            if (extraLinesTick != tick || extraLines == null) {
                extraLinesTick = tick;
                extraLines = wrapExtraLines(com.killer560.hub.scorecalc.ScoreCalculatorFeature.mapInfoLines(false));
            }
            return extraLines;
        }

        /**
         * The Extra Info rows at {@link #extraTextScale()}: a row too wide for the map at that size is split between its
         * fields (they are joined by three spaces) onto more rows, so a larger Extra Info Scale really draws larger text
         * instead of being shrunk back to fit. A single field still too wide is shrunk ({@link #extraDrawScale}).
         */
        static List<String> wrapExtraLines(List<String> lines) {
            net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
            float s = extraTextScale();
            int room = mapPx() - 2 * EXTRA_SIDE;
            List<String> out = new ArrayList<>();
            for (String line : lines) {
                if (font == null || font.width(line) * s <= room) {
                    out.add(line);
                    continue;
                }
                StringBuilder row = new StringBuilder();
                for (String part : line.split(" {3}")) {
                    String joined = row.length() == 0 ? part : row + "   " + part;
                    if (row.length() > 0 && font.width(joined) * s > room) {
                        out.add(row.toString());
                        row = new StringBuilder(part);
                    } else {
                        row = new StringBuilder(joined);
                    }
                }
                if (row.length() > 0) {
                    out.add(row.toString());
                }
            }
            return out;
        }

        private static List<String> extraLines;
        private static int extraLinesTick = Integer.MIN_VALUE;

        private static int extraInfoHeight(List<String> lines) {
            return lines.isEmpty() ? 0 : EXTRA_GAP + lines.size() * extraRow() + 1;
        }

        /**
         * Extra Info under the map (killer560, 2026-10-07: "I have the extra info overlay on for the map but the
         * info isn't coming up below the map" - the Map Extras toggle was a saved placeholder that drew nothing).
         * Score, secrets for S+, crypts, deaths and the bonus kills, from the Score Calculator's live tracking, which
         * runs for this toggle whether or not Score Calculator itself is on. On the map's own background, as wide as
         * the map; a line too long for a small Room Size is scaled down to fit rather than spilling past the box.
         */
        private static void renderExtraInfo(GuiGraphicsExtractor graphics, int x, int y, LiveMapConfig cfg,
                                            List<String> lines) {
            if (lines.isEmpty()) {
                return;
            }
            int w = mapPx();
            int h = extraInfoHeight(lines);
            // Inside the map's frame, which paintMap draws round both parts: leave its sides and bottom edge alone.
            int edge = (cfg.drawnBorderColor() >>> 24) != 0 ? 1 : 0;
            graphics.fill(x + edge, y, x + w - edge, y + h - edge, cfg.getMapBackground());
            net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
            float s = extraDrawScale(lines);
            int row = extraRow();
            int lineY = y + EXTRA_GAP + 1;
            for (String line : lines) {
                // Each row is its own band, row units tall, centered under the map (2026-10-15).
                graphics.pose().pushMatrix();
                graphics.pose().translate(x + w / 2f, lineY);
                graphics.pose().scale(s, s);
                graphics.text(font, line, -font.width(line) / 2, 0, 0xFFFFFFFF, cfg.isTextShadow());
                graphics.pose().popMatrix();
                lineY += row;
            }
        }

        @Override
        public boolean isEnabledInSettings() {
            // Setting only - in a dungeon, out of the boss and off p3sim are all gates render() applies, and
            // the draw stamp there is what tells the HUD editor whether the map was actually up.
            return LiveMapConfig.getInstance().isEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            LiveMapConfig cfg = LiveMapConfig.getInstance();
            // Chat never hides the map any more (killer560: "dont make it hide the gui if i open chat").
            // killer560: "if you detect I am on the p3sim then make it hide the dungeon map just like it does in
            // boss rooms of dungeons" - isInBoss() is the one boss flag this whole package already gates room
            // matching/solvers on; p3sim now shares that same gate (via MapPainter.onP3Sim(), not a second IP
            // check) instead of a parallel hide rule. Interactive Map / teleport pathing / Auto Blood Rush are
            // untouched - those still work on p3sim off the world scan, same as before this change.
            if (!cfg.isEnabled() || HudVisibility.hidesHud() || !DungeonState.isInDungeon() || isInBoss()
                    || MapPainter.onP3Sim()) {
                return;
            }
            Minecraft client = Minecraft.getInstance();
            ensureGroups();
            // Stream Safe: this draw is the normal map unless it is the capture-excluded overlay's (StreamSafeMap).
            StreamSafeMap.hudBegin(this, graphics, mapPx());

            try {
                StreamSafeMap.hudPose(graphics);
                HudSeen.markDrawn(id());
                renderMap(graphics, x, y, cfg, client);
                List<String> lines = extraInfoLines();
                if (!lines.isEmpty()) {
                    int ey = y + mapPx();
                    MapDrawCache.Key k = MapDrawCache.frameKey(EXTRA_KEY.begin(), graphics);
                    k.add(x).add(ey).add(mapPx()).add(cfg.getMapBackground()).add(cfg.drawnBorderColor())
                            .add(cfg.isTextShadow()).add(extraTextScale()).ref(lines);
                    paintGraphics = graphics;
                    paintX = x;
                    paintY = ey;
                    paintCfg = cfg;
                    paintLines = lines;
                    try {
                        EXTRA_SEGMENT.draw(graphics, k, PAINT_EXTRA);
                    } finally {
                        paintGraphics = null;
                        paintCfg = null;
                        paintLines = null;
                    }
                }
            } finally {
                StreamSafeMap.hudEnd();
            }
        }

        /** killer560, 2026-09-17: "the live map hud does not look like the real dungeon map". It used to paint all
         *  121 cells as same-size gray squares with a 1px inset on every side, so rooms, corridors and gaps were
         *  indistinguishable and nothing ever touched. It now shares the interactive map's painter
         *  ({@link MapPainter}): 16-unit rooms, flush 4-unit connectors, real per-type colors and sprite
         *  checkmarks - the same geometry and palette as the held map itself. */
        private void renderMap(GuiGraphicsExtractor graphics, int x, int y, LiveMapConfig cfg, Minecraft client) {
            float ppu = cfg.getRoomPx() / 16f;
            // The floor's whole grid, scaled to fill the fixed outline and centered in it - chosen from the
            // floor being played, never from what has been revealed, so nothing moves or shrinks during a run.
            // Applied by moving the origin and multiplying the pixels-per-unit, so every drawing call below is
            // untouched: doors, rooms, labels, teammates and the player arrow all scale together through ppu.
            // Per-tick snapshot, never per frame: capture() walks all 121 cells and block-checks every wither/blood
            // door (fps report 2026-09-20).
            DungeonLayout layout = DungeonLayout.current();
            float[] fit = floorFitCached();
            ppu *= fit[0];
            float ox = x + MAP_MARGIN + fit[1] * ppu;
            float oy = y + MAP_MARGIN + fit[2] * ppu;

            paintGraphics = graphics;
            paintX = x;
            paintY = y;
            paintCfg = cfg;
            paintClient = client;
            paintLayout = layout;
            paintOx = ox;
            paintOy = oy;
            paintPpu = ppu;
            try {
                // Rooms, doors, labels, marks, reported and predicted rooms: painted again only when something they are
                // painted from changes (MapDrawCache); every other frame hands the same elements over again.
                MapDrawCache.Key k = MapDrawCache.frameKey(MAP_KEY.begin(), graphics);
                k.add(x).add(y).add(ox).add(oy).add(ppu);
                mapInputs(k, cfg, layout);
                MAP_SEGMENT.draw(graphics, k, PAINT_MAP);

                // Players: their positions are a per-tick snapshot (InteractiveMapFeature.playersCached), so this part
                // is painted once a tick and handed over again for the other frames of that tick.
                // The held item only changes on a tick; reading its SkyBlock id every frame was an allocation a frame.
                int tick = tickCount();
                if (tick != namesTick) {
                    namesTick = tick;
                    namesThisTick = cfg.isLeapNames() && client.player != null
                            && com.killer560.hub.fastleap.LeapManager.isLeapItem(client.player.getMainHandItem());
                }
                boolean names = cfg.isLeapNames() && namesThisTick;
                paintNames = names;
                MapDrawCache.Key mk = MapDrawCache.frameKey(MARKER_KEY.begin(), graphics);
                mk.add(ox).add(oy).add(ppu).add(tickCount()).add(resetGeneration).add(names)
                        .add(cfg.isShowTeammates()).add(cfg.isClassRecolorTeammates()).add(cfg.isPlayerHeads())
                        .add(cfg.getIconScale());
                MARKER_SEGMENT.draw(graphics, mk, PAINT_MARKERS);
                namesShown = names;
            } finally {
                paintGraphics = null;
                paintCfg = null;
                paintClient = null;
                paintLayout = null;
            }
        }

        // ---- what one frame paints from (render thread only; set around each segment's draw, cleared after) ----
        private static GuiGraphicsExtractor paintGraphics;
        private static int paintX;
        private static int paintY;
        private static LiveMapConfig paintCfg;
        private static Minecraft paintClient;
        private static DungeonLayout paintLayout;
        private static float paintOx;
        private static float paintOy;
        private static float paintPpu;
        private static boolean paintNames;
        private static List<String> paintLines;

        private static final MapDrawCache.Segment MAP_SEGMENT = new MapDrawCache.Segment("map");
        private static final MapDrawCache.Segment MARKER_SEGMENT = new MapDrawCache.Segment("marker");
        private static final MapDrawCache.Segment EXTRA_SEGMENT = new MapDrawCache.Segment("extra");
        private static final MapDrawCache.Key MAP_KEY = new MapDrawCache.Key();
        private static final MapDrawCache.Key MARKER_KEY = new MapDrawCache.Key();
        private static final MapDrawCache.Key EXTRA_KEY = new MapDrawCache.Key();
        private static final MapDrawCache.Key TICK_KEY = new MapDrawCache.Key();
        private static int tickKeyTick = Integer.MIN_VALUE;
        private static int namesTick = Integer.MIN_VALUE;
        private static boolean namesThisTick;

        private static final Runnable PAINT_MAP = () -> paintMap(paintGraphics, paintX, paintY, paintCfg, paintClient,
                paintLayout, paintOx, paintOy, paintPpu);
        private static final Runnable PAINT_MARKERS = () -> paintMarkers(paintGraphics, paintCfg, paintClient, paintOx,
                paintOy, paintPpu, paintNames);
        private static final Runnable PAINT_EXTRA = () -> renderExtraInfo(paintGraphics, paintX, paintY, paintCfg,
                paintLines);

        /**
         * Everything the map part is painted from, besides where it lands ({@link MapDrawCache#frameKey}): the settings
         * it reads, the version counters of the state it reads, and - once a client tick, because they are lookups -
         * the per-room answers that have no counter (sim puzzle states, teammates' secret counts, reported rooms, the
         * doors' lock blocks). The verify mode (testkit 95-perf-livemap) is what shows nothing is missing here.
         */
        private static void mapInputs(MapDrawCache.Key k, LiveMapConfig cfg, DungeonLayout layout) {
            for (int c : cfg.palette()) {
                k.add(c);
            }
            k.add(cfg.getDarkenUnopened()).add(MapPainter.standingTile())
                    .add(cfg.getMapBackground()).add(cfg.drawnBorderColor())
                    .add(cfg.isCustomCheckmarks()).add(cfg.getCheckmarkSource()).add(cfg.isFunnyMap())
                    .add(cfg.isMimicScan()).add(cfg.getMimicColor()).add(cfg.isColourByType()).add(cfg.getRoomLabels())
                    .add(cfg.getFontScale()).add(cfg.isTextShadow()).add(cfg.isMarkReportedRooms()).add(cfg.getRoomPx())
                    .add(cfg.isWitherDoorOutline()).add(cfg.drawnWitherDoorOutlineColor())
                    .add(cfg.getWitherDoorOutlineThickness())
                    .add(extraInfoLines().size()); // the frame wraps the Extra Info rows too
            com.killer560.hub.livemap.predict.PredictiveRoomsConfig pc =
                    com.killer560.hub.livemap.predict.PredictiveRoomsConfig.getInstance();
            boolean predicted = pc.isEnabled();
            boolean guessed = pc.isSpecialGuess() && MapPainter.hideUnrevealed();
            k.add(predicted).add(guessed);
            k.add(mapVersion()).add(resetGeneration).add(DungeonMapScanner.version())
                    .add(com.killer560.hub.roomsim.SimState.isActive()).add(MapPainter.hideUnrevealed())
                    .add(MapPainter.mimicDrawVersion()).add(MiniBossMapMarker.drawKey())
                    .add(predicted ? com.killer560.hub.livemap.predict.RoomPredictor.predictionsVersion() : 0)
                    .add(cfg.isCustomCheckmarks() && cfg.getCheckmarkSource() == 1 ? MapMarks.pollUserSprites() : 0);
            k.ref(DungeonState.getFloor());
            int tick = tickCount();
            if (tick != tickKeyTick) {
                tickKeyTick = tick;
                tickInputs(TICK_KEY.begin(), layout, guessed);
            }
            k.addAll(TICK_KEY);
        }

        private static void tickInputs(MapDrawCache.Key k, DungeonLayout layout, boolean guessed) {
            for (int w = 0; w < DungeonLayout.doorBitWords(); w++) {
                k.add(layout.doorBits(w));
            }
            boolean sim = com.killer560.hub.roomsim.SimState.isActive();
            // No teammate has reported a room's secrets (solo, or no interop): every lookup would say so, and each one
            // normalized the name with a regex - one snapshot a tick instead.
            teammateRooms = !com.killer560.hub.interop.PartyInteropState.roomSnapshot().isEmpty();
            for (RoomGroup group : groups) {
                RoomEntry entry = group.entry;
                if (entry == null || entry.name == null) {
                    continue;
                }
                if (sim) {
                    k.add(com.killer560.hub.roomsim.SimRoomState.stateFor(entry.name));
                }
                if (entry.secrets > 0) {
                    k.add(teammateFound(entry.name));
                }
            }
            for (PartyMapIntel.ReportedRoom rr : PartyMapIntel.reportedRoomsView()) {
                k.ref(rr);
                if (rr.entry() != null && rr.entry().secrets > 0) {
                    k.add(teammateFound(rr.entry().name));
                }
            }
            for (PartyMapIntel.ReportedDoor rd : PartyMapIntel.reportedDoorsView()) {
                k.ref(rd);
            }
            k.add(guessed ? SpecialRoomGuess.puzzleCount() : 0).add(guessed ? HeldMap.drawVersion() : 0);
        }

        private static boolean teammateRooms;

        private static long teammateFound(String roomName) {
            if (!teammateRooms) {
                return Long.MIN_VALUE;
            }
            com.killer560.hub.interop.PartyInteropState.Fact<com.killer560.hub.interop.PartyInteropState.RoomSecrets> fact =
                    com.killer560.hub.interop.PartyInteropState.roomSecrets(roomName);
            return fact == null ? Long.MIN_VALUE : fact.value().found();
        }

        /** {@link MapPainter#floorFit}, worked out again only when what it reads can have changed. */
        private static float[] floorFitCached() {
            int mv = mapVersion();
            int sv = DungeonMapScanner.version();
            boolean sim = com.killer560.hub.roomsim.SimState.isActive();
            String floor = DungeonState.getFloor();
            if (fitCache == null || mv != fitMapVersion || sv != fitScannerVersion || sim != fitSim
                    || !java.util.Objects.equals(floor, fitFloor)) {
                fitCache = MapPainter.floorFit(groups);
                fitMapVersion = mv;
                fitScannerVersion = sv;
                fitSim = sim;
                fitFloor = floor;
            }
            return fitCache;
        }

        private static float[] fitCache;
        private static int fitMapVersion;
        private static int fitScannerVersion;
        private static boolean fitSim;
        private static String fitFloor;

        /** Test hook: the next frame paints every part of the map afresh. */
        public static void invalidateDrawCache() {
            MAP_SEGMENT.invalidate();
            MARKER_SEGMENT.invalidate();
            EXTRA_SEGMENT.invalidate();
        }

        private static void paintMap(GuiGraphicsExtractor graphics, int x, int y, LiveMapConfig cfg, Minecraft client,
                                     DungeonLayout layout, float ox, float oy, float ppu) {
            int size = mapPx();
            graphics.fill(x, y, x + size, y + size, cfg.getMapBackground());
            int border = cfg.drawnBorderColor();
            if ((border >>> 24) != 0) {
                // One frame round the map AND the Extra Info under it draws them (renderBackground: one
                // 128x140 box), not a box with a second strip hanging off it.
                graphics.outline(x, y, size, size + extraInfoHeight(extraInfoLines()), border);
            }
            MapPainter.drawDoors(graphics, layout, cfg, ox, oy, ppu, -1);
            MapPainter.drawReportedDoors(graphics, cfg, ox, oy, ppu);

            // killer560, 2026-09-20: "remove the current-room colour changer" - every revealed room just draws its
            // real color now, current room or not.
            // All rooms as ONE render-state element (hud/GuiRects): rooms never overlap one another, and each separate
            // fill was placement-tested against everything already on the HUD (95-fps-bench JFR, 2026-10-07).
            com.killer560.hub.hud.GuiRects roomRects = com.killer560.hub.hud.GuiRects.begin(graphics);
            for (int gid = 0; gid < groups.size(); gid++) {
                RoomGroup group = groups.get(gid);
                if (!MapPainter.isRevealed(group)) {
                    continue; // legit build: the map item has not shown this room yet
                }
                MapPainter.drawRoom(roomRects, group, gid, MapPainter.roomColor(group, cfg), ox, oy, ppu);
            }
            roomRects.submit();
            MapInference.draw(graphics, cfg, ox, oy, ppu); // what the seen parts settle about the unseen (mapinfer-1105)
            logLayout();

            // killer560s-mod-relay task (2026-09-21): teammate-reported rooms this client has not scanned
            // itself yet - PartyMapIntel already dropped any cell local scanning has since taken over.
            for (PartyMapIntel.ReportedRoom rr : PartyMapIntel.reportedRoomsView()) {
                MapPainter.drawReportedRoom(graphics, rr, cfg, ox, oy, ppu);
            }

            MapPainter.drawLabels(graphics, client.font, cfg.getRoomLabels(), cfg, ox, oy, ppu);
            for (PartyMapIntel.ReportedRoom rr : PartyMapIntel.reportedRoomsView()) {
                MapPainter.drawReportedLabel(graphics, client.font, cfg.getRoomLabels(), cfg, rr, ox, oy, ppu);
            }
            // Predictive Rooms and the Special Room Guess, over tiles the map does not already name (2026-10-15).
            PredictedRoomsPainter.draw(graphics, client.font, cfg, ox, oy, ppu);
            MiniBossMapMarker.draw(graphics, ox, oy, ppu);
        }

        private static int loggedLayoutVersion = Integer.MIN_VALUE;

        /**
         * One INFO line each time the map redraws with a new room grouping: the room and cell counts and each room's tiles,
         * so a map that "looks all weird" (killer560, 2026-10-19 15:39) can be read back from latest.log.
         */
        private static void logLayout() {
            if (mapVersion == loggedLayoutVersion) {
                return;
            }
            loggedLayoutVersion = mapVersion;
            int cells = 0;
            StringBuilder sb = new StringBuilder();
            for (RoomGroup group : groups) {
                cells += group.cells.length;
                sb.append(' ').append(group.entry != null && group.entry.name != null ? group.entry.name : "?")
                        .append(java.util.Arrays.toString(group.tiles).replace(" ", ""))
                        .append('/').append(group.cells.length);
            }
            LOGGER.info("Map layout: {} rooms, {} cells, calibrated={}:{}", groups.size(), cells,
                    DungeonMapScanner.isCalibrated(), sb);
            // killer560, 2026-10-19 16:12: "the map looks really wrong now". Every cell of every room as grid (x,z), with
            // the map item's kind/state there (k/s, -1 before calibration) and whether the map paints it (* = drawn), so
            // the next screenshot can be matched cell by cell against both the world scan and Hypixel's own map.
            StringBuilder cellsLine = new StringBuilder();
            boolean calibrated = DungeonMapScanner.isCalibrated();
            for (int gid = 0; gid < groups.size(); gid++) {
                RoomGroup group = groups.get(gid);
                cellsLine.append(" | ").append(group.entry != null && group.entry.name != null ? group.entry.name : "?")
                        .append(':');
                for (int c : group.cells) {
                    int gx = c % GRID;
                    int gz = c / GRID;
                    cellsLine.append(" (").append(gx).append(',').append(gz).append(")k")
                            .append(calibrated ? DungeonMapScanner.kindAt(c) : -1).append('s')
                            .append(calibrated ? DungeonMapScanner.stateAt(c) : -1);
                    if (MapPainter.drawnCell(gid, gx, gz)) {
                        cellsLine.append('*');
                    }
                }
            }
            LOGGER.info("Map cells:{}", cellsLine);
        }

        private static void paintMarkers(GuiGraphicsExtractor graphics, LiveMapConfig cfg, Minecraft client, float ox,
                                         float oy, float ppu, boolean names) {
            // Real arrow/head markers at the exact world position instead of a whole cell filled yellow. The list is
            // cached per tick - it used to run a fresh level.players() party scan every frame.
            for (InteractiveMapFeature.MapPlayer mp : InteractiveMapFeature.playersCached(client)) {
                if (!mp.self() && !cfg.isShowTeammates()) {
                    continue;
                }
                MapPainter.drawMarker(graphics, client.font, mp, cfg, ox, oy, ppu, ppu,
                        cfg.isClassRecolorTeammates(), names && !mp.self(), -1, -1);
            }
        }
    }
}
