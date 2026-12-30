package com.killer560.hub.roomdatabase;

import com.killer560.hub.util.BoundedDownload;
import com.killer560.hub.util.ModNet;
import com.killer560.hub.util.ModPaths;
import com.killer560.hub.util.CachedChunks;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import com.killer560.hub.compat.McBlocks;

/**
 * The dungeon room database (names, shapes, secret positions) for the Live Map's room names and per-room secret
 * waypoints. Downloaded at runtime from the public, unauthenticated endpoint below into the config folder (never
 * bundled) and re-downloaded only when its version hash changes.
 * <p>
 * A room is identified by hashing the block at every Y from 140 down to 12 at its grid position, with chests, pistons,
 * fluids, fire and planks counted as air (copies of a room can differ only in those), then looking the hash up in each
 * room's list of known cores.
 */
public final class RoomDatabase {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomdatabase");
    private static final String VERSION_URL = "https://api.noamm.org/na/data/version";
    private static final String DOWNLOAD_URL = "https://api.noamm.org/na/data/download";
    private static final Gson GSON = new Gson();

    private static final Set<String> IGNORED_CORE_BLOCKS = Set.of(
            "minecraft:chest", "minecraft:trapped_chest",
            "minecraft:piston_head", "minecraft:moving_piston",
            "minecraft:water", "minecraft:lava",
            "minecraft:fire", "minecraft:soul_fire");

    private static final long BASE_RETRY_BACKOFF_MS = 30_000L;
    private static final long MAX_RETRY_BACKOFF_MS = 10 * 60_000L;
    /** Cap on the archive and on its room list: far above the real ones, so it only fires on a broken mirror or a zip bomb. */
    private static final int MAX_BYTES = 64 * 1024 * 1024;

    /** Cores the downloaded database lacks, by room name (Ice Fill's layouts change blocks in the tile's center column). */
    private static final Map<Integer, String> EXTRA_CORES = Map.of(640497648, "Ice Fill");
    /** Inverse of 31 mod 2^32, to take one block's share back out of a core hash. */
    private static final int INV31 = -1108378657;
    private static final int NEAR_MIN_Y = 60;
    private static final int NEAR_MAX_Y = 100;
    private static Set<Integer> blockTokens;

    private static volatile Map<Integer, RoomEntry> byCoreHash;
    /** The same entries keyed by {@link RoomEntry#name}, for resolving a teammate-reported room name. */
    private static volatile Map<String, RoomEntry> byName;
    private static final AtomicBoolean loading = new AtomicBoolean(false);
    private static int loadAttempts = 0;
    private static volatile int consecutiveFailures = 0;
    private static volatile long nextAttemptAtMs = 0;
    private static final Map<Block, Integer> tokenHashCache = new HashMap<>();

    private RoomDatabase() {
    }

    public static boolean isReady() { return byCoreHash != null; }

    /** Starts a background load unless one is running or done; safe every tick. At most one load is in flight and
     *  failures back off 30 s, 60 s, ... capped at 10 min. */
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

    /** @return the room with this exact name, or null if not loaded or unknown; never throws. */
    public static RoomEntry lookupByName(String name) {
        Map<String, RoomEntry> map = byName;
        return map == null || name == null ? null : map.get(name);
    }

    private static Path dataDir() { return ModPaths.config("killer560smod-roomdata"); }

    private static void loadBlocking() {
        try {
            Path dir = dataDir();
            Path versionFile = dir.resolve("version.txt");
            Path rooms = dir.resolve("rooms-modern.json");
            // The copy already here comes first: a damaged one counts as none, so it is downloaded again.
            RoomEntry[] entries = null;
            if (Files.exists(rooms)) {
                try {
                    entries = parse(Files.readString(rooms, StandardCharsets.UTF_8));
                } catch (IOException e) {
                    LOGGER.warn("[RoomDatabase] The local copy cannot be read ({}) - downloading it again", e.toString());
                }
            }
            String localHash = entries != null && Files.exists(versionFile) ? Files.readString(versionFile, StandardCharsets.UTF_8).trim() : null;
            String remoteHash;
            try {
                remoteHash = fetchText(ModNet.url("noamm", VERSION_URL));
                if (!remoteHash.equals(localHash)) {
                    LOGGER.info("[RoomDatabase] Downloading real room database (local={}, remote={})...", localHash, remoteHash);
                    String json = downloadRooms();
                    entries = parse(json); // before the write: an answer that is no room list leaves the copy here alone
                    Files.createDirectories(dir);
                    Files.writeString(rooms, json, StandardCharsets.UTF_8);
                    Files.writeString(versionFile, remoteHash, StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                // A failed check or download keeps the previously downloaded copy; the next start asks again.
                if (entries == null) throw e;
                LOGGER.warn("[RoomDatabase] Update failed ({}) - using cached local room database (version={})",
                        e.toString(), localHash);
                remoteHash = localHash;
            }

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
            return new String(in.readNBytes(4096), StandardCharsets.UTF_8).trim();
        }
    }

    /** The room list out of the downloaded archive, in memory: a cut-off archive ends in an exception with nothing written. */
    private static String downloadRooms() throws IOException {
        java.net.URLConnection conn = ModNet.open(ModNet.url("noamm", DOWNLOAD_URL));
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(60_000);
        byte[] archive;
        try (InputStream in = conn.getInputStream()) {
            archive = in.readNBytes(MAX_BYTES);
        }
        ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive));
        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
            if (("/" + entry.getName()).endsWith("/rooms-modern.json")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                BoundedDownload.copyCapped(zip, out, MAX_BYTES, "room database download");
                return out.toString(StandardCharsets.UTF_8);
            }
        }
        throw new IOException("room database download held no room list");
    }

    /** The rooms in {@code json}; text in another shape is an error, never a list without rooms. */
    private static RoomEntry[] parse(String json) throws IOException {
        RoomEntry[] entries;
        try {
            entries = GSON.fromJson(json, RoomEntry[].class);
        } catch (JsonParseException e) {
            throw new IOException("unreadable room list", e);
        }
        if (entries == null || Arrays.stream(entries).noneMatch(r -> r != null && r.name != null && r.cores != null)) {
            throw new IOException("a room list without rooms");
        }
        return Arrays.stream(entries).filter(Objects::nonNull).peek(BatSpots::fix).toArray(RoomEntry[]::new);
    }

    /** Room core hash: {@code hash = hash*31 + tokenHash} over y=140..12, matching the database's own hashes. */
    public static int getCore(Level level, int x, int z) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(x, 0, z);
        int hash = 1;
        int dy = com.killer560.hub.secrets.DungeonState.simYOffset();   // 0 on Hypixel; the sim builds its floor shifted
        for (int y = 140; y >= 12; y--) {
            pos.setY(y + dy);
            Block block = level.getBlockState(pos).getBlock();
            hash = hash * 31 + tokenHash(block);
        }
        return hash;
    }

    /**
     * The PUZZLE room whose known core is one block away from {@code core} in this column (y 60..100), when no other
     * room is: puzzle layouts change single blocks in the center column. The changed block must be a real block, so
     * another room cannot match by accident. Run only for a core that matched nothing.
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
        int dy = com.killer560.hub.secrets.DungeonState.simYOffset();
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

    /** {@link #getCore} for a column outside a world (a room capture's); {@code blockIdAt} may return null for air. */
    public static int coreOfColumn(java.util.function.IntFunction<String> blockIdAt) {
        int hash = 1;
        for (int y = 140; y >= 12; y--) {
            String id = blockIdAt.apply(y);
            hash = hash * 31 + tokenHashOf(id == null ? "minecraft:air" : id);
        }
        return hash;
    }

    /** A room's roof has a {@code BLUE_TERRACOTTA} marker at one of its 4 corners; which one gives the rotation
     *  (corner index * 90) and the secret-coordinate origin. This overload checks one tile's own footprint (L rooms,
     *  and rooms whose tile set is not known yet).
     *  @return {@code [clayX, clayZ, rotationDegrees]}, or null if no marker was found (yet). */
    public static int[] findRotationAndCorner(Level level, int roomCenterX, int roomCenterZ, int roofHeight) {
        return findRotationAndCorner(level, roomCenterX, roomCenterZ, roomCenterX, roomCenterZ, roofHeight);
    }

    /** Multi-tile version: the marker sits at a corner of the box spanning every tile center ({@code min - 15} /
     *  {@code max + 15}). Unloaded corners are skipped. @return {@code [clayX, clayZ, rotationDegrees]}, or null. */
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
        // Outward direction from each corner, on x and z.
        int[][] outward = {
                {-1, -1}, {1, -1}, {1, 1}, {-1, 1}
        };
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // roofHeight is the highest block at a tile center; a roof decoration there can stand one above the marker row.
        for (int dy = 0; dy <= 1; dy++) {
            int y = roofHeight - dy;
            for (int i = 0; i < 4; i++) {
                pos.set(corners[i][0], y, corners[i][1]);
                if (!CachedChunks.isLoadedOrCached(level, pos)) continue;
                if (level.getBlockState(pos).is(McBlocks.BLUE_TERRACOTTA)
                        && isOuterRoofCorner(level, corners[i][0], y, corners[i][1], outward[i][0], outward[i][1])) {
                    return new int[]{corners[i][0], corners[i][1], i * 90};
                }
            }
        }
        return null;
    }

    /**
     * Whether a roof corner is a corner of the whole room, not just of one tile: one step out on each axis at roof
     * height is the air gap between rooms, whereas inside a multi-tile room it is the roofed join. Some rooms (Hallway,
     * Mossy, Pipes, Pit, Quartz Knight, Waterfall) have a blue stripe at a tile join that the per-tile fallback would
     * take for the marker, putting the origin a tile off. A neighbor in an unloaded chunk is not held against it.
     */
    private static boolean isOuterRoofCorner(Level level, int x, int y, int z, int dx, int dz) {
        BlockPos sideX = new BlockPos(x + dx, y, z);
        if (CachedChunks.isLoadedOrCached(level, sideX) && !level.getBlockState(sideX).isAir()) return false;
        BlockPos sideZ = new BlockPos(x, y, z + dz);
        return !CachedChunks.isLoadedOrCached(level, sideZ) || level.getBlockState(sideZ).isAir();
    }

    /** @return the grid tiles a database {@code shape} ("1x1", "1x2", "1x3", "1x4", "2x2", "L") covers; 4 if missing or unknown. */
    public static int shapeTileCount(String shape) {
        if (shape == null) return 4;
        return switch (shape) {
            case "1x1" -> 1;
            case "1x2" -> 2;
            case "1x3", "L" -> 3;
            default -> 4;
        };
    }

    /** Relative-to-absolute secret coordinate transform. The rotation is NEGATED here: {@link #findRotationAndCorner}
     *  returns {@code cornerIndex * 90}, but the database's relative offsets run into the room from the corner, which
     *  only the negated turn does (raw only worked at 0 and 180). Kept as a negation rather than renumbering the corners
     *  so the stored rotation keeps its meaning. */
    public static BlockPos toRealCoord(RoomEntry.Pos relative, int clayX, int clayZ, int rotationDegrees) {
        BlockPos rotated = rotate(relative.x, relative.y, relative.z, -rotationDegrees);
        return rotated.offset(clayX, 0, clayZ);
    }

    /** Absolute-to-relative transform, the inverse of {@link #toRealCoord} (rotates by {@code +rotationDegrees}), for
     *  solvers that offset a live position in room space. */
    public static RoomEntry.Pos toRelativeCoord(BlockPos real, int clayX, int clayZ, int rotationDegrees) {
        BlockPos offset = real.offset(-clayX, 0, -clayZ);
        BlockPos unrotated = rotate(offset.getX(), offset.getY(), offset.getZ(), rotationDegrees);
        RoomEntry.Pos result = new RoomEntry.Pos();
        result.x = unrotated.getX();
        result.y = unrotated.getY();
        result.z = unrotated.getZ();
        return result;
    }

    /** {@code 90} is a counter-clockwise quarter turn in the top-down frame (+x east, +z south). */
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
