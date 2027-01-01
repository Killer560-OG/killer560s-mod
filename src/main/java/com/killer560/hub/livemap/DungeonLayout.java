package com.killer560.hub.livemap;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import com.killer560.hub.roomdatabase.RoomEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Immutable snapshot of the scanned dungeon (rooms, doors, lock state) taken on the client thread, so the teleport
 * pathfinders ({@code livemap.autoclear}) can read it from worker threads without racing {@link LiveMapFeature}'s
 * regrouping.
 */
public final class DungeonLayout {

    public static final int GRID = 11;
    public static final int DOOR_NONE = 0;
    public static final int DOOR_NORMAL = 1;
    public static final int DOOR_WITHER = 2;
    public static final int DOOR_BLOOD = 3;
    public static final int DOOR_ENTRANCE = 4;

    /** Room id per cell (tiles and connectors), or -1. */
    private final int[] roomOf = new int[GRID * GRID];
    private final int[] doorType = new int[GRID * GRID];
    private final boolean[] doorLocked = new boolean[GRID * GRID];
    private final String[] names;
    private final RoomEntry[] entries;
    private final int[][] clayRotation;
    private final int[][] tiles;
    /** {@link #tiles} without those nothing was scanned on yet: the only ones a warp may be aimed at. */
    private final int[][] scannedTiles;
    private final float[] labelGX;
    private final float[] labelGZ;
    private final int currentRoom;

    private DungeonLayout(int roomCount) {
        names = new String[roomCount];
        entries = new RoomEntry[roomCount];
        clayRotation = new int[roomCount][];
        tiles = new int[roomCount][];
        scannedTiles = new int[roomCount][];
        labelGX = new float[roomCount];
        labelGZ = new float[roomCount];
        java.util.Arrays.fill(roomOf, -1);
        currentRoom = -1;
    }

    private DungeonLayout(DungeonLayout base, int currentRoom) {
        System.arraycopy(base.roomOf, 0, roomOf, 0, roomOf.length);
        System.arraycopy(base.doorType, 0, doorType, 0, doorType.length);
        System.arraycopy(base.doorLocked, 0, doorLocked, 0, doorLocked.length);
        names = base.names;
        entries = base.entries;
        clayRotation = base.clayRotation;
        tiles = base.tiles;
        scannedTiles = base.scannedTiles;
        labelGX = base.labelGX;
        labelGZ = base.labelGZ;
        this.currentRoom = currentRoom;
        for (int idx = 0; idx < GRID * GRID; idx++) {
            long cell = doorType[idx] & 7L | (doorLocked[idx] ? 8L : 0L);
            doorBits[idx / 16] |= cell << ((idx % 16) * 4);
        }
    }

    /** Every cell's door type and lock, four bits a cell, sixteen cells a word: what the Dungeon Map's doors are drawn from, for its draw cache to compare exactly. */
    private final long[] doorBits = new long[(GRID * GRID + 15) / 16];

    long doorBits(int word) {
        return doorBits[word];
    }

    static int doorBitWords() {
        return (GRID * GRID + 15) / 16;
    }

    /** Per-tick cached snapshot for the two map renderers (client thread only): {@link #capture()} walks all 121 cells and
     *  block-checks every wither/blood door, too much per frame. Pathfinders call {@link #capture()} directly for a fresh one. */
    public static DungeonLayout current() {
        int tick = LiveMapFeature.tickCount();
        int generation = LiveMapFeature.resetGeneration();
        if (cached != null && tick == cachedTick && generation == cachedGeneration) {
            return cached;
        }
        // A new tick. The snapshot is retaken only when something it is made of changed (rooms and identities, a clay corner
        // or rotation, the map item's reading, a door's lock block, the height shift, the world); else only his room updates.
        Minecraft client = Minecraft.getInstance();
        DungeonLayout keep = cached;
        if (keep != null && generation == cachedGeneration && LiveMapFeature.mapVersion() == cachedMapVersion
                && LiveMapFeature.rotationVersion() == cachedRotationVersion
                && DungeonMapScanner.version() == cachedScannerVersion && simYOffset() == cachedYOffset
                && client.level == cachedLevel && keep.sameLocks(client)) {
            // As capture() does, at most once a tick: what teammates reported, local scans winning.
            PartyMapIntel.mergeIfNeeded(tick, generation, idx -> keep.roomOf[idx] >= 0,
                    idx -> keep.doorType[idx] != DOOR_NONE);
            int current = client.player == null ? -1 : keep.roomAtWorld(client.player.getX(), client.player.getZ());
            if (current != keep.currentRoom) {
                LOGGER.info("[MapLayout] current room {} -> {} ({}) at {},{}", keep.currentRoom, current,
                        current >= 0 ? keep.names[current] : "none", client.player == null ? "?" : (int) Math.floor(client.player.getX()),
                        client.player == null ? "?" : (int) Math.floor(client.player.getZ()));
            }
            cached = current == keep.currentRoom ? keep : new DungeonLayout(keep, current);
            cachedTick = tick;
            return cached;
        }
        String why = keep == null ? "first capture" : generation != cachedGeneration ? "new generation"
                : LiveMapFeature.mapVersion() != cachedMapVersion ? "map version"
                : LiveMapFeature.rotationVersion() != cachedRotationVersion ? "rotation version"
                : DungeonMapScanner.version() != cachedScannerVersion ? "map item reading"
                : simYOffset() != cachedYOffset ? "sim height shift"
                : client.level != cachedLevel ? "world changed" : "door lock changed";
        cachedMapVersion = LiveMapFeature.mapVersion();
        cachedRotationVersion = LiveMapFeature.rotationVersion();
        cachedScannerVersion = DungeonMapScanner.version();
        cachedYOffset = simYOffset();
        cachedLevel = client.level;
        cached = capture();
        cachedTick = tick;
        cachedGeneration = generation;
        logLayoutChange(keep, cached, why);
        return cached;
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-livemap");

    private static String lastLayoutSummary;

    /** Logging only: what a fresh capture changed against the previous snapshot - rooms, doors and locks. */
    private static void logLayoutChange(DungeonLayout prev, DungeonLayout now, String why) {
        int[] doors = new int[5];
        int locked = 0;
        for (int idx = 0; idx < GRID * GRID; idx++) {
            doors[now.doorType[idx]]++;
            if (now.doorLocked[idx]) {
                locked++;
            }
        }
        StringBuilder diff = new StringBuilder();
        int diffs = 0;
        if (prev != null) {
            for (int idx = 0; idx < GRID * GRID; idx++) {
                boolean roomChanged = prev.roomOf[idx] != now.roomOf[idx]
                        && !(prev.roomOf[idx] >= 0 && now.roomOf[idx] >= 0
                        && java.util.Objects.equals(prev.names[prev.roomOf[idx]], now.names[now.roomOf[idx]]));
                if (roomChanged || prev.doorType[idx] != now.doorType[idx] || prev.doorLocked[idx] != now.doorLocked[idx]) {
                    if (++diffs <= 30) {
                        diff.append(' ').append(idx % GRID).append(',').append(idx / GRID).append(':');
                        if (roomChanged) {
                            diff.append("room ").append(prev.roomOf[idx] >= 0 ? prev.names[prev.roomOf[idx]] : "-")
                                    .append("->").append(now.roomOf[idx] >= 0 ? now.names[now.roomOf[idx]] : "-");
                        } else {
                            diff.append("door ").append(prev.doorType[idx]).append(prev.doorLocked[idx] ? "L" : "")
                                    .append("->").append(now.doorType[idx]).append(now.doorLocked[idx] ? "L" : "");
                        }
                    }
                }
            }
        }
        String summary = "rooms=" + now.names.length + " doors normal=" + doors[DOOR_NORMAL] + " wither=" + doors[DOOR_WITHER]
                + " blood=" + doors[DOOR_BLOOD] + " entrance=" + doors[DOOR_ENTRANCE] + " locked=" + locked
                + " current=" + now.currentRoom;
        if (diffs == 0 && summary.equals(lastLayoutSummary)) {
            return;
        }
        lastLayoutSummary = summary;
        LOGGER.info("[MapLayout] snapshot retaken ({}): {} changedCells={}{}{}", why, summary, diffs, diff,
                diffs > 30 ? " ..." : "");
    }

    private static DungeonLayout cached = null;
    private static int cachedTick = Integer.MIN_VALUE;
    private static int cachedGeneration = Integer.MIN_VALUE;
    private static int cachedMapVersion;
    private static int cachedRotationVersion;
    private static int cachedScannerVersion;
    private static int cachedYOffset;
    private static Object cachedLevel;

    /** Test hook: "" when {@link #current} equals a snapshot taken afresh now, else what differs. */
    public static String currentMismatch() {
        DungeonLayout a = current();
        DungeonLayout b = capture();
        if (!java.util.Arrays.equals(a.roomOf, b.roomOf)) return "roomOf";
        if (!java.util.Arrays.equals(a.doorType, b.doorType)) return "doorType";
        if (!java.util.Arrays.equals(a.doorLocked, b.doorLocked)) return "doorLocked";
        if (!java.util.Arrays.equals(a.names, b.names)) return "names";
        if (!java.util.Arrays.equals(a.entries, b.entries)) return "entries";
        if (!java.util.Arrays.deepEquals(a.clayRotation, b.clayRotation)) return "clayRotation";
        if (!java.util.Arrays.deepEquals(a.tiles, b.tiles)) return "tiles";
        if (!java.util.Arrays.equals(a.labelGX, b.labelGX) || !java.util.Arrays.equals(a.labelGZ, b.labelGZ)) return "labels";
        if (a.currentRoom != b.currentRoom) return "currentRoom " + a.currentRoom + " vs " + b.currentRoom;
        return "";
    }

    /** Whether every wither and blood door still reads locked or open exactly as {@link #capture} found it. */
    private boolean sameLocks(Minecraft client) {
        for (int idx = 0; idx < GRID * GRID; idx++) {
            int type = doorType[idx];
            if (type != DOOR_WITHER && type != DOOR_BLOOD) {
                continue;
            }
            if (lockedAt(client, idx, type) != doorLocked[idx]) {
                return false;
            }
        }
        return true;
    }

    static int typeOfDoorTile(LiveMapFeature.Tile tile) {
        return switch (tile) {
            case DOOR_WITHER -> DOOR_WITHER;
            case DOOR_BLOOD -> DOOR_BLOOD;
            case DOOR_ENTRANCE -> DOOR_ENTRANCE;
            case DOOR_NORMAL -> DOOR_NORMAL;
            default -> DOOR_NONE;
        };
    }

    /** Whether a wither or blood door's lock block is there; out of render distance the map decides. */
    private static boolean lockedAt(Minecraft client, int idx, int type) {
        BlockPos pos = doorBlock(idx);
        if (simFallenUnseen(client, idx, pos)) {
            return false;
        }
        if (client.level != null && ChunkCacheManager.isLoadedOrCached(client.level, pos)) {
            return !client.level.getBlockState(pos).isAir();
        }
        // The sim sends no map item: its own record of fallen doors answers instead.
        return type == DOOR_BLOOD || (com.killer560.hub.dungeon.SimHooks.isActive() && !DungeonMapScanner.isCalibrated()
                ? HeldMap.simDoorStands(idx) : DungeonMapScanner.doorTileAt(idx) == LiveMapFeature.Tile.DOOR_WITHER);
    }

    /** Out of view the sim's record of fallen doors answers: it sends no map item, and a cached chunk predates the fall. */
    private static boolean simFallenUnseen(Minecraft client, int idx, BlockPos pos) {
        return com.killer560.hub.dungeon.SimHooks.isActive() && !DungeonMapScanner.isCalibrated()
                && (client.level == null || !client.level.isLoaded(pos)) && !HeldMap.simDoorStands(idx);
    }

    /**
     * Whether a wither or blood door still stands, read straight off the blocks without building a layout: shut while any
     * block of the door's center column (lower three layers) is there. Out of render distance the map decides.
     */
    public static boolean doorShut(int idx, boolean blood) {
        Minecraft client = Minecraft.getInstance();
        BlockPos c = doorBlock(idx);
        if (simFallenUnseen(client, idx, c)) {
            return false;
        }
        if (client.level == null || !ChunkCacheManager.isLoadedOrCached(client.level, c)) {
            return lockedAt(client, idx, blood ? DOOR_BLOOD : DOOR_WITHER);
        }
        for (int dy = 0; dy < 3; dy++) {
            if (!client.level.getBlockState(c.above(dy)).isAir()) {
                return true;
            }
        }
        return false;
    }

    /** A wither or blood door the server is taking away: its blocks stand as barriers for ~14 ticks before they go. */
    public static boolean doorOpening(int idx) {
        Minecraft client = Minecraft.getInstance();
        return client.level != null
                && client.level.getBlockState(doorBlock(idx)).is(net.minecraft.world.level.block.Blocks.BARRIER);
    }

    /** Must be called on the client thread. */
    public static DungeonLayout capture() {
        Minecraft client = Minecraft.getInstance();
        List<LiveMapFeature.RoomGroup> groups = LiveMapFeature.groupsView();
        DungeonLayout layout = new DungeonLayout(groups.size());
        for (int gid = 0; gid < groups.size(); gid++) {
            LiveMapFeature.RoomGroup group = groups.get(gid);
            layout.names[gid] = group.entry != null && group.entry.name != null ? group.entry.name : "Unknown";
            layout.entries[gid] = group.entry;
            layout.clayRotation[gid] = LiveMapFeature.clayAndRotation(group);
            layout.tiles[gid] = group.tiles.clone();
            layout.scannedTiles[gid] = java.util.Arrays.stream(group.tiles).filter(t -> !LiveMapFeature.isShapeOnly(t)).toArray();
            layout.labelGX[gid] = group.labelGX;
            layout.labelGZ[gid] = group.labelGZ;
            for (int c : group.cells) {
                layout.roomOf[c] = gid;
            }
        }
        for (int idx = 0; idx < GRID * GRID; idx++) {
            if (layout.roomOf[idx] >= 0) {
                continue;
            }
            LiveMapFeature.Tile tile = LiveMapFeature.effectiveTile(idx);
            LiveMapFeature.Tile mapDoor = DungeonMapScanner.doorTileAt(idx);
            // The cell next to the Entrance is refused a room union in rebuildGroups(), so when the world scan could not tell
            // it from a plain connector it stays Tile.ROOM. Here no room group claimed it (roomOf[idx] < 0), so it is an
            // orphaned connector: trust the vanilla map's own door byte, as the DOOR_NORMAL case above does.
            int type = tile == LiveMapFeature.Tile.DOOR_NORMAL
                    ? (mapDoor == LiveMapFeature.Tile.DOOR_WITHER ? DOOR_WITHER : DOOR_NORMAL)
                    : typeOfDoorTile(tile == LiveMapFeature.Tile.ROOM ? mapDoor : tile);
            layout.doorType[idx] = type;
            if (type == DOOR_WITHER || type == DOOR_BLOOD) {
                layout.doorLocked[idx] = lockedAt(client, idx, type);
            }
        }
        // Refreshes which cells teammates reported that this client has not scanned (PartyRoomIntel), at most once a tick.
        // Deliberately NOT written into doorType/doorLocked/roomOf: those drive the pathfinders and Auto Blood Rush, and
        // unverified network data must never steer automation, only the display. Local scans always win.
        PartyMapIntel.mergeIfNeeded(LiveMapFeature.tickCount(), LiveMapFeature.resetGeneration(),
                idx -> layout.roomOf[idx] >= 0, idx -> layout.doorType[idx] != DOOR_NONE);

        return new DungeonLayout(layout,
                client.player == null ? -1 : layout.roomAtWorld(client.player.getX(), client.player.getZ()));
    }

    /**
     * How far the floor is shifted from Hypixel's own heights, which is zero everywhere except the sim. Anything wanting a
     * height near the dungeon floor asks for it relative to the door block or adds this, never a literal 68, 70 or 71.
     */
    public static int simYOffset() {
        return com.killer560.hub.secrets.DungeonState.simActive() ? com.killer560.hub.secrets.DungeonState.simYOffset() : 0;
    }

    /** World position of a door cell's lock block (the reference {@code OdonDoor.pos} at y 69). */
    public static BlockPos doorBlock(int idx) {
        // y 69 is Hypixel's floor height; in the sim the map is shifted vertically, and read at 69 the lock block is always air ("open").
        int y = 69 + simYOffset();
        return new BlockPos(LiveMapFeature.START_X + (idx % GRID) * LiveMapFeature.HALF_ROOM, y,
                LiveMapFeature.START_Z + (idx / GRID) * LiveMapFeature.HALF_ROOM);
    }

    /** World center of a cell at y 70. */
    public static BlockPos cellCenter(int idx) {
        return cellCenter(idx % GRID, idx / GRID);
    }

    /**
     * The same center, from grid coordinates rather than an index, so a cell just OFF the grid still has one (the sim needs
     * it for a doorway on the map's edge): {@link #cellCenter(int)} wraps a negative column via {@code idx % GRID}.
     */
    public static BlockPos cellCenter(int gx, int gz) {
        return new BlockPos(LiveMapFeature.START_X + gx * LiveMapFeature.HALF_ROOM, 70 + simYOffset(),
                LiveMapFeature.START_Z + gz * LiveMapFeature.HALF_ROOM);
    }

    /** Whether column x, z is on the one-block line around a map tile. Between two rooms only door frames stand on it, open to the sky above. */
    public static boolean betweenTiles(int x, int z) {
        int wx = x - LiveMapFeature.START_X + LiveMapFeature.HALF_ROOM;
        int wz = z - LiveMapFeature.START_Z + LiveMapFeature.HALF_ROOM;
        return wx >= 0 && wx <= 192 && wz >= 0 && wz <= 192 && (wx % 32 == 0 || wz % 32 == 0);
    }

    public int roomCount() {
        return names.length;
    }

    public int roomOfCell(int idx) {
        return idx >= 0 && idx < roomOf.length ? roomOf[idx] : -1;
    }

    /** Whether {@code old}'s room indices mean the same rooms here: rooms are numbered afresh each snapshot, so an index kept across ticks is good only while this holds; else map it with {@link #sameRoom} or keep a cell. */
    public boolean numbersLike(DungeonLayout old) {
        return old == null || old.names == names;
    }

    /** Room {@code room} of the snapshot {@code old} in this one, by one of its cells; -1 when it is gone. */
    public int sameRoom(DungeonLayout old, int room) {
        if (numbersLike(old) || room < 0) {
            return room;
        }
        int[] t = room < old.tiles.length ? old.tiles[room] : null;
        return t == null || t.length == 0 ? -1 : roomOfCell(t[0]);
    }

    /** {@link #sameRoom} for each room in {@code rooms}, in place and in order; rooms gone are dropped. */
    public void sameRooms(DungeonLayout old, java.util.Collection<Integer> rooms) {
        if (numbersLike(old) || rooms.isEmpty()) {
            return;
        }
        List<Integer> was = new java.util.ArrayList<>(rooms);
        rooms.clear();
        for (int r : was) {
            int now = sameRoom(old, r);
            if (now >= 0) {
                rooms.add(now);
            }
        }
    }

    /** The cell of the room tile a world position is in, clamped to the grid. */
    public static int tileCell(double x, double z) {
        int ix = Math.max(0, Math.min(5, (int) Math.round((x - 0.5 - LiveMapFeature.START_X) / 32.0)));
        int iz = Math.max(0, Math.min(5, (int) Math.round((z - 0.5 - LiveMapFeature.START_Z) / 32.0)));
        return iz * 2 * GRID + ix * 2;
    }

    /** Blocks from a room tile's low corner to where the server ends the room: its last block column's outer part and the gap before the next tile are outside. */
    private static final double SERVER_ROOM = 30;

    /** Whether the server has {@code x, z} (the last position it heard) inside its 1x1 room, not in the doorway: where a room that refuses abilities refuses them. */
    public static boolean inServerRoom(double x, double z) {
        return intoTile(x, LiveMapFeature.START_X) <= SERVER_ROOM && intoTile(z, LiveMapFeature.START_Z) <= SERVER_ROOM;
    }

    /** The server's edge of the 1x1 room {@code v} (a real x, else z) lies in, on its high or low side: past it he is out. */
    public static double serverEdge(double v, boolean x, boolean high) {
        return v - intoTile(v, x ? LiveMapFeature.START_X : LiveMapFeature.START_Z) + (high ? SERVER_ROOM : 0);
    }

    private static double intoTile(double v, int start) {
        return net.minecraft.util.Mth.positiveModulo(v - (start - 15), 32.0);
    }

    /** The reference {@code ScanUtils.getRoomFromPos}: clamped grid tile under a world position, or -1. */
    public int roomAtWorld(double x, double z) {
        // Math.floor, not a cast: (int) truncates toward zero, and the grid is anchored at -185, so the last block of each
        // tile on the +x/+z sides went to the neighboring room. Measured from the tile center block (START + 0.5), each half
        // of the one-block gap goes to the nearer tile; where that tile is no room (an L's missing quarter) the nearest
        // tile that IS a room answers.
        double fx = (x - 0.5 - LiveMapFeature.START_X) / 32.0;
        double fz = (z - 0.5 - LiveMapFeature.START_Z) / 32.0;
        int cell = tileCell(x, z);
        int ix = cell % GRID / 2;
        int iz = cell / GRID / 2;
        int room = roomOf[cell];
        if (room >= 0) {
            return room;
        }
        int best = -1;
        double bestD = Double.MAX_VALUE;
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                int jx = ix + dx;
                int jz = iz + dz;
                if (jx < 0 || jz < 0 || jx > 5 || jz > 5 || roomOf[jz * 2 * GRID + jx * 2] < 0) {
                    continue;
                }
                double d = Math.max(Math.abs(fx - jx), Math.abs(fz - jz));
                if (d < 0.53 && d < bestD) {   // the gap round the tile, not the next tile over
                    bestD = d;
                    best = roomOf[jz * 2 * GRID + jx * 2];
                }
            }
        }
        return best;
    }

    public int doorType(int idx) {
        return doorType[idx];
    }

    public boolean isDoor(int idx) {
        return doorType[idx] != DOOR_NONE;
    }

    public boolean isLocked(int idx) {
        return doorLocked[idx];
    }

    public String name(int room) {
        return room >= 0 ? names[room] : null;
    }

    public RoomEntry entry(int room) {
        return room >= 0 ? entries[room] : null;
    }

    /** Testkit only (docs/TESTING-HOOKS.md): a room of this name reads as having no known rotation until set back to null. */
    public static volatile String rotationHiddenForTest;

    /** @return {@code [clayX, clayZ, rotation]} or null. */
    public int[] clayRotation(int room) {
        return room >= 0 && !(rotationHiddenForTest != null && rotationHiddenForTest.equals(names[room])) ? clayRotation[room]
                : null;
    }

    public int[] tiles(int room) {
        return tiles[room];
    }

    /** The room's tiles that were seen, not only known from its shape: what lies on the others is not loaded yet. */
    public int[] scannedTiles(int room) {
        return scannedTiles[room];
    }

    /** {@code tile}, or the scanned tile of the room nearest to it when nothing was scanned there. */
    public int aimTile(int room, int tile) {
        int best = tile;
        int bestD = Integer.MAX_VALUE;
        for (int t : scannedTiles[room]) {
            int dx = t % GRID - tile % GRID;
            int dz = t / GRID - tile / GRID;
            if (dx * dx + dz * dz < bestD) {
                bestD = dx * dx + dz * dz;
                best = t;
            }
        }
        return best;
    }

    public float labelGX(int room) {
        return labelGX[room];
    }

    public float labelGZ(int room) {
        return labelGZ[room];
    }

    public int currentRoom() {
        return currentRoom;
    }

    public int bloodDoor() {
        for (int i = 0; i < doorType.length; i++) {
            if (doorType[i] == DOOR_BLOOD) {
                return i;
            }
        }
        return -1;
    }

    public static Vec3 doorCentre(int idx) {
        BlockPos p = doorBlock(idx);
        // Relative to the door block, which already follows the floor's shift.
        return new Vec3(p.getX() + 0.5, p.getY() + 2.0, p.getZ() + 0.5);
    }

    /** The two room cells a door cell joins ({@code -1} for a side off the grid). */
    public static int[] sideCells(int door) {
        int x = door % GRID;
        int z = door / GRID;
        boolean alongX = x % 2 != 0;
        int i1 = alongX ? z * GRID + (x - 1) : (z - 1) * GRID + x;
        int i2 = alongX ? z * GRID + (x + 1) : (z + 1) * GRID + x;
        int n = GRID * GRID;
        return new int[]{i1 >= 0 && i1 < n ? i1 : -1, i2 >= 0 && i2 < n ? i2 : -1};
    }
}
