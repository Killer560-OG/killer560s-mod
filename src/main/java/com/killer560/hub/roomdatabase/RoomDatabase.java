package com.killer560.hub.roomdatabase;

import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.chunkcache.ChunkCacheManager;
import com.google.gson.Gson;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import com.killer560.hub.compat.McBlocks;

/**
 * The real dungeon room database (140 known rooms - names, shapes, and secret positions) - killer560's
 * "get the room database from another mod" request, for both the Live Map's room-name identification and real
 * preloaded per-room Secret Waypoints.
 * <p>
 * Downloaded at runtime from {@code https://api.noamm.org/na/data/download} - the exact same public
 * endpoint the client fetches this from (read directly out of their real
 * {@code DataDownloader.kt}, not guessed); no authentication, so this is the same public data every
 * The reference user's game already downloads, just fetched into this mod's own config folder instead of
 * bundling/redistributing a copy in this repo - it stays current the same way the copy
 * does, checked against the real version-hash endpoint before re-downloading.
 * <p>
 * Room identification itself uses the real technique (from {@code ScanUtils.kt}), ported
 * faithfully: hash together the block at every Y level from 140 down to 12 at a room's grid position
 * (skipping a few "cosmetic variance" blocks - chests, pistons, fluids, fire, and any wood plank type -
 * by treating them as air for hashing purposes, since two copies of the same room can differ only in
 * those), then look the hash up against each room's own list of known valid hashes.
 */
public final class RoomDatabase {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomdatabase");
    private static final String VERSION_URL = ModNet.url("noamm", "https://api.noamm.org/na/data/version");
    private static final String DOWNLOAD_URL = ModNet.url("noamm", "https://api.noamm.org/na/data/download");
    private static final Gson GSON = new Gson();

    private static final Set<String> IGNORED_CORE_BLOCKS = Set.of(
            "minecraft:chest", "minecraft:trapped_chest",
            "minecraft:piston_head", "minecraft:moving_piston",
            "minecraft:water", "minecraft:lava",
            "minecraft:fire", "minecraft:soul_fire");

    private static final long BASE_RETRY_BACKOFF_MS = 30_000L;
    private static final long MAX_RETRY_BACKOFF_MS = 10 * 60_000L;
    /** Caps for the room-database zip (2026-09-16 security pass). The real archive is a few MB; these are
     *  far above anything legitimate, so they only ever fire on a broken mirror or a zip bomb. */
    private static final long MAX_ZIP_BYTES = 64L * 1024 * 1024;
    private static final long MAX_EXTRACTED_BYTES = 256L * 1024 * 1024;

    /** Cores Hypixel produced that the downloaded database lacks, by room name: Ice Fill's layouts change blocks in the
     *  tile's center column, and killer560's 12-03 F7 had a third core (640497648, one block from a known one). */
    private static final Map<Integer, String> EXTRA_CORES = Map.of(640497648, "Ice Fill");
    /** Inverse of 31 mod 2^32, to take one block's share back out of a core hash. */
    private static final int INV31 = -1108378657;
    private static final int NEAR_MIN_Y = 60;
    private static final int NEAR_MAX_Y = 100;
    private static Set<Integer> blockTokens;

    private static volatile Map<Integer, RoomEntry> byCoreHash;
    /** Same entries as {@link #byCoreHash}, keyed by {@link RoomEntry#name} instead - added for
     *  {@code com.killer560.hub.livemap.PartyMapIntel} (2026-09-21), which resolves a teammate-REPORTED room
     *  name to the same real database entry local scanning would have found, so it draws with the same real
     *  type/secrets-total instead of a guess. Built alongside {@code byCoreHash} in {@link #loadBlocking()};
     *  read-only, additive - nothing about hash lookup changed. */
    private static volatile Map<String, RoomEntry> byName;
    private static final AtomicBoolean loading = new AtomicBoolean(false);
    private static int loadAttempts = 0;
    private static volatile int consecutiveFailures = 0;
    private static volatile long nextAttemptAtMs = 0;
    private static final Map<Block, Integer> tokenHashCache = new HashMap<>();

    private RoomDatabase() {
    }

    public static boolean isReady() { return byCoreHash != null; }

    /** Kicks off a background load if one isn't already running/done - safe to call every tick, it
     *  no-ops once loaded.
     *  <p>Real bug found and fixed (2026-09-14, code review): a failed load used to retry on the very
     *  next call - i.e. EVERY client tick (callers invoke this before their own 250ms scan throttle),
     *  each spawning a new thread, a new HTTP fetch, and a new stack trace in the log. Now at most one
     *  load is ever in flight (compare-and-set) and failures back off 30s, 60s, 120s... capped at 10min. */
    public static void ensureLoading() {
        if (byCoreHash != null || System.currentTimeMillis() < nextAttemptAtMs) return;
        if (!loading.compareAndSet(false, true)) return;
        loadAttempts++;
        Thread thread = new Thread(RoomDatabase::loadBlocking, "killer560smod-roomdb-load");
        thread.setDaemon(true);
        thread.start();
    }

    public static RoomEntry lookup(int coreHash) {
        Map<Integer, RoomEntry> map = byCoreHash;
        return map == null ? null : map.get(coreHash);
    }

    /** @return the real room entry with this exact {@link RoomEntry#name}, or null if the database is not
     *  loaded yet or no room has that name (an older/mismatched database, a typo'd report, ...). Never
     *  throws on a bad or unknown name. */
    public static RoomEntry lookupByName(String name) {
        Map<String, RoomEntry> map = byName;
        return map == null || name == null ? null : map.get(name);
    }

    private static Path dataDir() { return ModPaths.config("killer560smod-roomdata"); }

    private static void loadBlocking() {
        try {
            Path dir = dataDir();
            Path versionFile = dir.resolve("version.txt");
            String localHash = Files.exists(versionFile) ? Files.readString(versionFile, StandardCharsets.UTF_8).trim() : null;
            String remoteHash;
            boolean cachedFallback = false;
            try {
                remoteHash = fetchText(VERSION_URL);
            } catch (IOException e) {
                // 2026-09-14: an unreachable version endpoint no longer throws away a perfectly good
                // previously-downloaded copy - use the local file if there is one.
                if (!Files.exists(dir.resolve("rooms-modern.json"))) throw e;
                LOGGER.warn("[RoomDatabase] Version check failed ({}) - using cached local room database (version={})",
                        e.toString(), localHash);
                remoteHash = localHash;
                cachedFallback = true;
            }

            if (!cachedFallback && (!remoteHash.equals(localHash) || !Files.exists(dir.resolve("rooms-modern.json")))) {
                LOGGER.info("[RoomDatabase] Downloading real room database (local={}, remote={})...", localHash, remoteHash);
                downloadAndExtract(dir);
                Files.writeString(versionFile, remoteHash, StandardCharsets.UTF_8);
            }

            String json = Files.readString(dir.resolve("rooms-modern.json"), StandardCharsets.UTF_8);
            RoomEntry[] entries = GSON.fromJson(json, RoomEntry[].class);
            Map<Integer, RoomEntry> map = new HashMap<>();
            Map<String, RoomEntry> nameMap = new HashMap<>();
            for (RoomEntry entry : entries) {
                if (entry.name != null) {
                    nameMap.put(entry.name, entry);
                }
                if (entry.cores == null) continue;
                for (int core : entry.cores) {
                    map.put(core, entry);
                }
            }
            EXTRA_CORES.forEach((core, name) -> {
                RoomEntry extra = nameMap.get(name);
                if (extra != null) {
                    map.putIfAbsent(core, extra);
                }
            });
            byCoreHash = map;
            byName = nameMap;
            consecutiveFailures = 0;
            LOGGER.info("[RoomDatabase] Loaded {} rooms ({} core hashes) on attempt #{}. version local={} remote={}",
                    entries.length, map.size(), loadAttempts, localHash, remoteHash);
        } catch (Exception e) {
            int failures = ++consecutiveFailures;
            long backoff = Math.min(MAX_RETRY_BACKOFF_MS, BASE_RETRY_BACKOFF_MS << Math.min(failures - 1, 5));
            nextAttemptAtMs = System.currentTimeMillis() + backoff;
            if (failures == 1) {
                LOGGER.warn("[RoomDatabase] Failed to load room database (failure #1) - retrying in {}s. Room names/secrets/solvers unavailable until then.",
                        backoff / 1000, e);
            } else {
                LOGGER.warn("[RoomDatabase] Failed to load room database (failure #{}: {}) - retrying in {}s.",
                        failures, e.toString(), backoff / 1000);
            }
        } finally {
            loading.set(false);
        }
    }

    private static String fetchText(String url) throws IOException {
        java.net.URLConnection conn = ModNet.open(url);
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(20_000);
        try (InputStream in = conn.getInputStream()) {
            // Version string: anything beyond a few KB is not what we asked for.
            return new String(in.readNBytes(4096), StandardCharsets.UTF_8).trim();
        }
    }

    private static void downloadAndExtract(Path dir) throws IOException {
        Files.createDirectories(dir);
        Path zipFile = dir.resolve("download.zip");
        java.net.URLConnection conn = ModNet.open(DOWNLOAD_URL);
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(60_000);
        try (InputStream in = conn.getInputStream()) {
            com.killer560.hub.util.BoundedDownload.toFile(in, zipFile, MAX_ZIP_BYTES, "room database download");
        }
        long extracted = 0;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(zipFile))) {
            ZipEntry entry;
            String rootPrefix = null;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (rootPrefix == null) {
                    int slash = name.indexOf('/');
                    rootPrefix = slash >= 0 ? name.substring(0, slash + 1) : "";
                }
                String relative = name.startsWith(rootPrefix) ? name.substring(rootPrefix.length()) : name;
                if (relative.isEmpty()) continue;
                Path target = dir.resolve(relative).normalize();
                if (!target.startsWith(dir)) {
                    continue; // zip-slip guard
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    try (java.io.OutputStream out = Files.newOutputStream(target)) {
                        extracted += com.killer560.hub.util.BoundedDownload.copyCapped(zip, out,
                                MAX_EXTRACTED_BYTES - extracted, "room database extraction");
                    }
                }
            }
        }
        Files.deleteIfExists(zipFile);
    }

    /** Real room-identification hash -
     *  same block-token rules, same {@code hash = hash*31 + tokenHash} accumulation, same y=140..12
     *  scan range. Kotlin's {@code String.hashCode()} on the JVM IS {@code java.lang.String.hashCode()},
     *  so this produces byte-for-byte the same hash the client computes for the same
     *  blocks - no separate algorithm to get subtly wrong. */
    public static int getCore(Level level, int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, 0, z);
        int hash = 1;
        int dy = com.killer560.hub.roomsim.SimAltitude.offset();   // 0 on Hypixel; the sim builds its floor shifted
        for (int y = 140; y >= 12; y--) {
            pos.setY(y + dy);
            Block block = level.getBlockState(pos).getBlock();
            hash = hash * 31 + tokenHash(block);
        }
        return hash;
    }

    /**
     * The room whose known core is ONE block away from {@code core} in this column (y 60..100), when it is a PUZZLE
     * room and no other room is: a puzzle's layout changes single blocks in the tile's center column, so a layout the
     * database never saw leaves the room unknown for the whole run (Ice Fill, 12-03). The other 126 blocks must hash
     * to a known core and the one changed block must be a real block, so a different room cannot match by accident.
     * Only runs for a core that matched nothing, once per core and tile.
     */
    public static RoomEntry lookupNear(Level level, int x, int z, int core) {
        Map<Integer, RoomEntry> map = byCoreHash;
        if (map == null) {
            return null;
        }
        if (blockTokens == null) {
            Set<Integer> tokens = new java.util.HashSet<>();
            BuiltInRegistries.BLOCK.forEach(b -> tokens.add(tokenHash(b)));
            blockTokens = tokens;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, 0, z);
        int dy = com.killer560.hub.roomsim.SimAltitude.offset();
        RoomEntry found = null;
        int weightInverse = 1;   // 31^-(y - 12): y's block is multiplied by 31^(y - 12) in the core
        for (int y = 12; y <= NEAR_MAX_Y; y++, weightInverse *= INV31) {
            if (y < NEAR_MIN_Y) {
                continue;
            }
            pos.setY(y + dy);
            int token = tokenHash(level.getBlockState(pos).getBlock());
            for (Map.Entry<Integer, RoomEntry> e : map.entrySet()) {
                int need = token + (e.getKey() - core) * weightInverse;
                if (need != token && "PUZZLE".equals(e.getValue().type) && blockTokens.contains(need)) {
                    if (found != null && found != e.getValue()) {
                        return null;
                    }
                    found = e.getValue();
                }
            }
        }
        return found;
    }

    private static int tokenHash(Block block) { return tokenHashCache.computeIfAbsent(block, RoomDatabase::computeTokenHash); }

    private static int computeTokenHash(Block block) { return tokenHashOf(BuiltInRegistries.BLOCK.getKey(block).toString()); }

    /** One block's share of a core hash, from its id ({@code minecraft:stone}); block-state properties are ignored. */
    private static int tokenHashOf(String id) {
        int bracket = id.indexOf('[');
        String name = bracket < 0 ? id : id.substring(0, bracket);
        if (IGNORED_CORE_BLOCKS.contains(name) || name.endsWith("_planks") || name.equals("minecraft:void_air")) {   // void_air: below the world floor in a shifted sim floor
            name = "minecraft:air";
        }
        return name.hashCode();
    }

    /**
     * {@link #getCore} for a column that is not in a world - a room capture's - by the same rules and the same
     * y 140..12 walk. {@code blockIdAt} gives the block id at a y ({@code "minecraft:air"} for anything the caller
     * does not have).
     */
    public static int coreOfColumn(java.util.function.IntFunction<String> blockIdAt) {
        int hash = 1;
        for (int y = 140; y >= 12; y--) {
            String id = blockIdAt.apply(y);
            hash = hash * 31 + tokenHashOf(id == null ? "minecraft:air" : id);
        }
        return hash;
    }

    /** Real corner/rotation detection -
     *  a room's roof always has a real {@code BLUE_TERRACOTTA} marker block at exactly one of its 4
     *  corners, whose position identifies both the corner (for secret-coordinate translation) and the
     *  room's rotation (corner index * 90 degrees). This overload checks one grid tile's own 32x32
     *  footprint - the per-tile path (used by it for L-shaped rooms, and here as the fallback
     *  for any room whose full tile set isn't known yet).
     *  @return {@code [clayX, clayZ, rotationDegrees]}, or null if no corner marker was found (yet). */
    public static int[] findRotationAndCorner(Level level, int roomCenterX, int roomCenterZ, int roofHeight) {
        return findRotationAndCorner(level, roomCenterX, roomCenterZ, roomCenterX, roomCenterZ, roofHeight);
    }

    /** Multi-tile version of {@link #findRotationAndCorner(Level, int, int, int)} - the
     *  {@code UniqueRoom.findRotation} for non-L rooms: the marker sits at one of the 4 corners of the
     *  bounding box spanning every tile center of the room ({@code min - 15} / {@code max + 15}).
     *  Unloaded corners are skipped. @return {@code [clayX, clayZ, rotationDegrees]}, or null. */
    public static int[] findRotationAndCorner(Level level, int minCenterX, int minCenterZ, int maxCenterX,
                                              int maxCenterZ, int roofHeight) {
        int h = 15;
        int minX = minCenterX - h;
        int maxX = maxCenterX + h;
        int minZ = minCenterZ - h;
        int maxZ = maxCenterZ + h;
        int[][] corners = {
                {minX, minZ}, {maxX, minZ}, {maxX, maxZ}, {minX, maxZ}
        };
        // Which way is "out of the room" from each corner, on x and on z.
        int[][] outward = {
                {-1, -1}, {1, -1}, {1, 1}, {-1, 1}
        };
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // roofHeight is the highest block at a tile CENTER; a roof decoration there can stand one above the marker
        // row (Gold's gold block, goldessence-1118: roof 100, marker 99, so no rotation and no waypoints).
        for (int dy = 0; dy <= 1; dy++) {
            int y = roofHeight - dy;
            for (int i = 0; i < 4; i++) {
                pos.set(corners[i][0], y, corners[i][1]);
                if (!ChunkCacheManager.isLoadedOrCached(level, pos)) continue;
                if (level.getBlockState(pos).is(McBlocks.BLUE_TERRACOTTA)
                        && isOuterRoofCorner(level, corners[i][0], y, corners[i][1], outward[i][0], outward[i][1])) {
                    return new int[]{corners[i][0], corners[i][1], i * 90};
                }
            }
        }
        return null;
    }

    /**
     * Whether a roof corner is a corner of the whole ROOM and not just of one of its tiles: the block one step out
     * of the tile on each axis, at roof height, is the 1-block gap between rooms (air). Inside a multi-tile room that
     * step lands on the roofed join to the next tile instead. Hallway (2026-10-19) has a blue terracotta stripe along
     * its roof edge that runs past the join between its first two tiles, so while the map knew only three of its
     * four tiles the per-tile fallback took the second tile's corner for the marker: same rotation, origin one tile
     * (32 blocks) off, and every route node and secret waypoint drawn 32 blocks down the room. Mossy, Pipes, Pit,
     * Quartz Knight and Waterfall have the same stripe at a tile join. Checked against every capture in
     * {@code rooms/}: all 133 real corner markers have air on both outward sides, and 12 of the 13 tile-join blue
     * blocks do not. A neighbor in an unloaded chunk is not held against the corner.
     */
    private static boolean isOuterRoofCorner(Level level, int x, int y, int z, int dx, int dz) {
        BlockPos sideX = new BlockPos(x + dx, y, z);
        if (ChunkCacheManager.isLoadedOrCached(level, sideX) && !level.getBlockState(sideX).isAir()) return false;
        BlockPos sideZ = new BlockPos(x, y, z + dz);
        return !ChunkCacheManager.isLoadedOrCached(level, sideZ) || level.getBlockState(sideZ).isAir();
    }

    /** @return how many grid tiles a room of this database {@code shape} ("1x1", "1x2", "1x3", "1x4",
     *  "2x2", "L") covers - the {@code RoomShape.tileCount}; 4 (the largest real room) when the
     *  shape is missing or unrecognized. */
    public static int shapeTileCount(String shape) {
        if (shape == null) return 4;
        return switch (shape) {
            case "1x1" -> 1;
            case "1x2" -> 2;
            case "1x3", "L" -> 3;
            default -> 4;
        };
    }

    /** Real relative-to-absolute secret coordinate transform own
     *  {@code ScanUtils.getRealCoord}.
     *  <p>
     *  killer560, 2026-09-20: "white hitboxes really far away, off centered from the actual teleport maze
     *  area", plus Water Board / Boulder / Ice Path "don't appear at all" - all four at rotation 270.
     *  <b>The rotation has to be NEGATED here.</b> {@link #findRotationAndCorner} returns
     *  {@code cornerIndex * 90} exactly, but
     *  the reference never feeds that value straight into {@code getRealCoord} - every single call site
     *  passes {@code 360 - rotation} first ({@code DungeonWaypoints.getRoomData}, {@code TrapHelper:45},
     *  and every puzzle solver: {@code WaterBoardSolver:48}, {@code IcePathSolver:44},
     *  {@code QuizSolver:52}, {@code TeleportMazeSolver:30}, {@code IceFillSolver:30}, with Boulder and
     *  Creeper Beams using {@code 360 - r + 180} because their data is center-mirrored). We were passing
     *  the raw value, which is the correct rotation only where it equals its own negation - i.e. exactly
     *  at 0 and 180, which is why those two rotations always worked and 90/270 never did.
     *  <p>
     *  Proof, corner index 1 (clay at {@code maxX+15, minZ-15}, the room's NE corner, rotation 90) on a
     *  1x1 room centered (cx, cz): relative coordinates in this database are all non-negative offsets that
     *  run INTO the room ({@code x} 1..122, {@code z} 1..60 across all 140 rooms), so a relative
     *  {@code (rx, rz)} must land inside {@code [cx-15, cx+15] x [cz-15, cz+15]}. Raw:
     *  {@code rotate(rx, rz, 90) = (rz, -rx)}, giving {@code (cx+15+rz, cz-15-rx)} - outside the room on
     *  BOTH axes for every non-zero coordinate. Negated: {@code rotate(rx, rz, -90) = (-rz, rx)}, giving
     *  {@code (cx+15-rz, cz-15+rx)} - which sweeps the room exactly. The independent implementation
     *  agrees: its {@code Rotations.WEST} (clay {@code +15,-15}, the same NE corner) uses
     *  {@code rotateAroundNorth = (-z, x)}, and its {@code EAST} (SW corner) uses {@code (z, -x)} - the
     *  pair we had swapped.
     *  <p>
     *  Kept as a negation at the call site rather than by renumbering the corners so the value stored by
     *  the Live Map and printed in the logs still means the same thing. */
    public static BlockPos toRealCoord(RoomEntry.Pos relative, int clayX, int clayZ, int rotationDegrees) {
        BlockPos rotated = rotate(relative.x, relative.y, relative.z, -rotationDegrees);
        return rotated.offset(clayX, 0, clayZ);
    }

    /** Real absolute-to-relative secret coordinate transform - the exact inverse of {@link #toRealCoord},
     *  needed by puzzle solvers (e.g. {@code WeirdosSolver}) that read a real LIVE entity's own world
     *  position and need to reason about it in the room's own relative coordinate space (to then apply a
     *  further relative-space offset before converting back).
     *  <p>
     *  Rotates by {@code +rotationDegrees} because {@link #toRealCoord} rotates by {@code -rotationDegrees}
     *  (see its note). A pure real -> relative -> real round trip came out right even while both halves
     *  were inverted, which is why nothing screamed about this before; what was wrong at 90/270 is any
     *  offset applied in relative space in between (Weirdos Solver's {@code relative.x += 1} chest nudge
     *  went a quarter turn the wrong way) and, far more visibly, every FIXED relative coordinate fed
     *  straight into {@link #toRealCoord}. */
    public static RoomEntry.Pos toRelativeCoord(BlockPos real, int clayX, int clayZ, int rotationDegrees) {
        BlockPos offset = real.offset(-clayX, 0, -clayZ);
        BlockPos unrotated = rotate(offset.getX(), offset.getY(), offset.getZ(), rotationDegrees);
        RoomEntry.Pos result = new RoomEntry.Pos();
        result.x = unrotated.getX();
        result.y = unrotated.getY();
        result.z = unrotated.getZ();
        return result;
    }

    /** The {@code ScanUtils.BlockPos.rotate}, unchanged - note {@code 90} here is a
     *  COUNTER-clockwise quarter turn in Minecraft's top-down frame (+x east, +z south), so callers that
     *  want "turn the room's own frame clockwise by the corner index" pass the negated angle. */
    private static BlockPos rotate(int x, int y, int z, int degrees) {
        int normalized = ((degrees % 360) + 360) % 360;
        return switch (normalized) {
            case 90 -> new BlockPos(z, y, -x);
            case 180 -> new BlockPos(-x, y, -z);
            case 270 -> new BlockPos(-z, y, x);
            default -> new BlockPos(x, y, z);
        };
    }
}
