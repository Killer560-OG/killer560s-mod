package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import com.killer560.hub.util.ModLog;

/**
 * The captured rooms: their blocks, and how much of each one has been seen. No public dataset ships room geometry
 * (only secret coordinates and room identification), so the blocks come from real runs.
 *
 * <p><b>The finished library ships inside the jar</b> ({@link #BUNDLED_ROOT}), so the sim works the same in every
 * instance; a player's own captures win over the shipped copies (see {@link #mergeBundled}).
 *
 * <p><b>Completeness is per column, not per room:</b> a room is only partly loaded as you walk through it, so each
 * room records which of its columns have been read and is finished when all have.
 *
 * <p>The Room Recorder that wrote these captures lives at git tag {@code room-recorder-last} (docs/SIM.md); docs/SIM-ROOMS.md
 * says where the one-room {@code /mage} capture lives in git.
 */
public final class RoomLibrary {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");
    private static final Path DIR =
            ModPaths.config("killer560smod-rooms");

    private static final String MOD_ID = "killer560smod";

    /** The baseline library shipped inside the jar, so every instance starts from the same rooms (a player's own captures win; see {@link #mergeBundled}). */
    private static final String BUNDLED_ROOT = "assets/killer560smod/rooms";

    /** Names of the bundled rooms, one per line, no {@code .json}: a list, since walking a directory inside a jar is not portable across jar, dev run and Loom temp. */
    private static final String BUNDLED_INDEX = BUNDLED_ROOT + "/index.txt";

    /** One dungeon tile is 31 blocks across with a 1-block seam; the grid steps every 32. */
    public static final int TILE = 31;

    /**
     * Extra columns captured on each side, to take in the walls. The grid steps 32 but {@link #TILE} is 31, so a window
     * centered on a cell never reads the boundary column where the wall between two rooms stands. One column each
     * side makes 33 across a 32 pitch: neighbors overlap by one, which is right since they SHARE that wall. Rooms
     * captured without it are not in the current format (see {@link Room#currentFormat()}).
     */
    public static final int WALL_MARGIN = 1;

    /**
     * The y band a NEW capture records: the whole world column, so no geometry (basements, ravines, pits) falls
     * outside it. A room is SAVED trimmed to the y range that holds something, and a room already on disk keeps its
     * own band ({@link Room#minY}), so changing this invalidates nothing.
     */
    public static final int MIN_Y = -64;
    public static final int MAX_Y = 320;

    /** name -> room, case-insensitive. */
    private static final Map<String, Room> ROOMS = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private static boolean loaded;

    private RoomLibrary() {
    }

    /** One captured room. Blocks are a palette plus an index per position, which is what makes this small. */
    public static final class Room {
        public final String name;
        /** Width and depth in blocks, from how many tiles the room occupies. */
        public int sizeX;
        public int sizeZ;
        /**
         * Palette index per (x, y, z); -1 means never read. Read through {@link #blockAt}/{@link #at}, written through
         * {@link #setBlockAt}. Held as ONE BYTE per block (index + 1, 0 = never read) while the palette has at most 255
         * entries, as shorts otherwise, to save heap (the library is kept for the session). Exactly one of the two
         * arrays is non-null; a write past index 254 widens the room first.
         */
        private volatile short[] wide;
        private volatile byte[] narrow;
        public final List<String> palette = new ArrayList<>();
        private final Map<String, Short> paletteIndex = new LinkedHashMap<>();
        /** Which columns have been read at least once: what completeness means. */
        public boolean[] seenColumn;
        /** Blocks of wall captured outside the room on each side; stored, not inferred from the size (a three-tile room's size defeats the inference). */
        public int margin = WALL_MARGIN;

        /**
         * Where starred mobs stood, in ROOM-LOCAL coordinates: the positions of the invisible armor stands carrying
         * the "star" name (the only thing visible from the client). Deduplicated by position, so a room walked
         * through five times does not spawn five mobs.
         */
        public final java.util.Set<String> mobSpawns = new java.util.LinkedHashSet<>();

        /** Came out of the jar and has not been touched since (counted in the load log line); cleared by a synthetic {@code set} or {@code markComplete}. */
        boolean fromJar;

        /** Whether this room is the untouched copy that shipped in the jar. */
        public boolean isBundled() { return fromJar; }

        /** The y band THIS capture covers: per room, since files carry their own {@code minY}/{@code maxY} and the global band can change for new captures. */
        public final int minY;
        public final int maxY;

        Room(String name, int sizeX, int sizeZ) {
            this(name, sizeX, sizeZ, MIN_Y, MAX_Y);
        }

        Room(String name, int sizeX, int sizeZ, int minY, int maxY) {
            this.name = name;
            this.sizeX = sizeX;
            this.sizeZ = sizeZ;
            this.minY = minY;
            this.maxY = maxY;
            this.wide = new short[sizeX * sizeZ * (maxY - minY + 1)];
            java.util.Arrays.fill(this.wide, (short) -1);
            this.seenColumn = new boolean[sizeX * sizeZ];
        }

        /** How many block slots this room holds ({@code sizeX * sizeZ * (maxY - minY + 1)}). */
        public int blockCount() { return narrow != null ? narrow.length : wide.length; }

        /** The palette index at a raw {@link #index}, -1 for never read. No bounds handling beyond the array's. */
        public short blockAt(int i) {
            byte[] n = narrow;
            return n != null ? (short) ((n[i] & 0xFF) - 1) : wide[i];
        }

        /** Writes the palette index at a raw {@link #index}; widens the room to shorts when it does not fit a byte. */
        void setBlockAt(int i, short id) {
            byte[] n = narrow;
            if (n != null) {
                if (id >= -1 && id < 255) {
                    n[i] = (byte) (id + 1);
                    return;
                }
                widen();
            }
            wide[i] = id;
        }

        /** Bytes this room's block array holds. */
        public long blockBytes() { return narrow != null ? narrow.length : 2L * wide.length; }

        /** A copy of every block as shorts (the file form, and for tests). */
        public short[] blockArray() {
            if (narrow == null) return wide.clone();
            short[] out = new short[narrow.length];
            for (int i = 0; i < out.length; i++) {
                out[i] = (short) ((narrow[i] & 0xFF) - 1);
            }
            return out;
        }

        /** Moves the blocks to one byte each when the palette allows it. Called once a room is fully read. */
        synchronized void compact() {
            if (narrow != null || palette.size() > 255) return;
            short[] w = wide;
            byte[] n = new byte[w.length];
            for (int i = 0; i < w.length; i++) {
                short v = w[i];
                if (v < -1 || v >= 255) {
                    return; // an index the palette does not explain: leave as read
                }
                n[i] = (byte) (v + 1);
            }
            narrow = n;
            wide = null;
        }

        private synchronized void widen() {
            byte[] n = narrow;
            if (n == null) return;
            short[] w = new short[n.length];
            for (int i = 0; i < n.length; i++) {
                w[i] = (short) ((n[i] & 0xFF) - 1);
            }
            wide = w;
            narrow = null;
        }

        short paletteFor(String state) {
            Short existing = paletteIndex.get(state);
            if (existing != null) return existing;
            short id = (short) palette.size();
            palette.add(state);
            paletteIndex.put(state, id);
            return id;
        }

        int index(int x, int y, int z) { return (y - minY) * sizeX * sizeZ + z * sizeX + x; }

        /** The captured palette index at these room-local coordinates, or -1 outside the capture (the same value as never read). Bounds-checked, because walking {@code MIN_Y..MAX_Y} over a room with a narrower band indexes out of the array. */
        public short at(int x, int y, int z) {
            if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ || y < minY || y > maxY) return -1;
            return blockAt(index(x, y, z));
        }

        /** Writes one block, for rooms built in code; also marks the column read, since a synthetic room is complete by construction. */
        void set(int x, int y, int z, String blockId) {
            if (x < 0 || z < 0 || x >= sizeX || z >= sizeZ || y < minY || y > maxY) return;
            setBlockAt(index(x, y, z), paletteFor(blockId));
            seenColumn[z * sizeX + x] = true;
            fromJar = false;
        }

        /** Marks every column read. For synthetic rooms; a captured one earns this a column at a time. */
        void markComplete() {
            fromJar = false;
            java.util.Arrays.fill(seenColumn, true);
            int n = blockCount();
            for (int i = 0; i < n; i++) {
                if (blockAt(i) == -1) {
                    setBlockAt(i, paletteFor("minecraft:air"));
                }
            }
        }

        /** How much of the room has been read, 0 to 1. */
        public double completeness() {
            int seen = 0;
            for (boolean b : seenColumn) {
                if (b) {
                    seen++;
                }
            }
            return seenColumn.length == 0 ? 0 : (double) seen / seenColumn.length;
        }

        public boolean complete() { return completeness() >= 0.999; }

        /**
         * Captured at the footprint this version uses; a room at an older one would paste at the wrong size and must
         * not count as done. Every valid footprint is {@code tiles * 32 + 1}: {@code tiles * TILE} plus the seams
         * plus {@link RoomLibrary#WALL_MARGIN} on each side.
         */
        public boolean currentFormat() {
            return margin == WALL_MARGIN
                    && sizeX >= TILE + WALL_MARGIN * 2 && (sizeX - 1) % (TILE + 1) == 0
                    && sizeZ >= TILE + WALL_MARGIN * 2 && (sizeZ - 1) % (TILE + 1) == 0;
        }

        /** Lowest and highest captured y that holds anything but air, worked out once. */
        private int contentMinY = Integer.MIN_VALUE;
        private int contentMaxY = Integer.MIN_VALUE;

        /** The lowest y in this room that is not air, for {@link SimAltitude} (measured: the capture window's edges say nothing about where the blocks are). */
        public int contentMinY() {
            measureContent();
            return contentMinY;
        }

        /** The highest y in this room that is not air. */
        public int contentMaxY() {
            measureContent();
            return contentMaxY;
        }

        private synchronized void measureContent() {
            if (contentMinY != Integer.MIN_VALUE) return;
            // This room's band, not the global constants (index() is relative to minY). Every kind of air:
            // void_air above the build area and cave_air in caves would make a room measure full to y 320.
            java.util.Set<Short> empty = new java.util.HashSet<>();
            for (int i = 0; i < palette.size(); i++) {
                String state = palette.get(i);
                if ("minecraft:air".equals(state) || "minecraft:void_air".equals(state)
                        || "minecraft:cave_air".equals(state)) {
                    empty.add((short) i);
                }
            }
            int lo = maxY;
            int hi = minY;
            boolean any = false;
            for (int y = minY; y <= maxY; y++) {
                boolean solid = false;
                for (int z = 0; z < sizeZ && !solid; z++) {
                    for (int x = 0; x < sizeX; x++) {
                        short id = blockAt(index(x, y, z));
                        if (id >= 0 && !empty.contains(id)) {
                            solid = true;
                            break;
                        }
                    }
                }
                if (solid) {
                    any = true;
                    lo = Math.min(lo, y);
                    hi = Math.max(hi, y);
                }
            }
            contentMinY = any ? lo : MIN_Y;
            contentMaxY = any ? hi : MAX_Y;
        }

        /** Why this capture holds blocks that are not this room's, or null when sound. Set by {@link RoomTileAudit} at load, derived from the blocks and not stored. */
        public String corruptReason;

        public boolean usable() { return currentFormat() && complete() && corruptReason == null; }
    }

    /** Loads the library on its own thread, never the render thread; callers wait on {@link #isReady()}. Blocks are gzipped bytes, not JSON numbers. */
    public static void loadAsync() {
        synchronized (RoomLibrary.class) {
            if (loaded || loading) return;
            loading = true;
        }
        Thread t = new Thread(RoomLibrary::load, "killer560smod-roomlibrary");
        t.setDaemon(true);
        t.start();
    }

    /** Forgets the library and reads it again; for the gametest, which copies a real library in after the client loaded an empty one. */
    public static void forceReload() {
        synchronized (RoomLibrary.class) {
            loaded = false;
            loading = false;
        }
        // Doorway masks and capture rotations are derived from the replaced rooms and keyed by name, so they would
        // survive the reload stale.
        RoomDoors.clearCache();
        RoomCaptureRotation.clearCache();
        loadAsync();
    }

    /** Whether the library has finished loading. */
    public static synchronized boolean isReady() { return loaded; }

    private static volatile boolean loading;

    /**
     * Reads the library from disk. Deliberately NOT {@code synchronized}: every other method here is, so holding the
     * class monitor for the whole read would block the render thread for seconds. Files (and the bundled library, see
     * {@link #mergeBundled}) are read into a local map with no lock held; the lock is taken once to swap it in.
     */
    public static void load() {
        synchronized (RoomLibrary.class) {
            if (loaded) return;
        }
        long startedAt = System.currentTimeMillis();
        Map<String, Room> fresh = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try {
            if (Files.isDirectory(DIR)) {
                List<Path> jsons;
                try (var files = Files.list(DIR)) {
                    jsons = files.filter(p -> p.toString().endsWith(".json")).toList();
                }
                for (Path f : jsons) {
                    try {
                        JsonObject json = JsonParser.parseString(
                                Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
                        Room r = fromJson(json);
                        if (r != null) {
                            fresh.put(r.name, r);
                        }
                    } catch (Exception e) {
                        // The class only: Gson puts the text it failed to parse into the message, which wrote the whole file to the log.
                        LOGGER.warn("Could not read captured room {} ({}) - moving it aside",
                                f.getFileName(), e.getClass().getSimpleName());
                        quarantine(f);
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.error("Could not load the room library", e);
        }
        int onDisk = fresh.size();
        int rescued = mergeBundled(fresh);
        // After the merge so the winning rooms are the ones lit and audited, and before the swap so nothing sees an unaudited library.
        int braziers = RoomBraziers.lightAll(fresh);
        RoomTileAudit.run(fresh);
        // Last, once nothing at load writes blocks: one byte a block where the palette allows.
        for (Room r : fresh.values()) {
            r.compact();
        }
        int fromJar = 0;
        for (Room r : fresh.values()) {
            if (r.fromJar) {
                fromJar++;
            }
        }
        int complete;
        synchronized (RoomLibrary.class) {
            ROOMS.clear();
            ROOMS.putAll(fresh);
            // Set on EVERY path (no rooms folder, no mod container, no bundled index), or a first run would stay "not ready" for good.
            loaded = true;
            loading = false;
            complete = completeCountLocked();
        }
        LOGGER.info("Room library: {} room(s), {} from the jar and {} from disk ({} read off disk), "
                        + "{} bundled room(s) replaced an unusable local copy, {} complete, {} brazier(s) relit in {} "
                        + "room(s), {} ms",
                fresh.size(), fromJar, fresh.size() - fromJar, onDisk, rescued, complete, braziers,
                RoomBraziers.lastRooms(), System.currentTimeMillis() - startedAt);
    }

    /**
     * Overlays the shipped library onto what was read off disk, and returns how many unusable local rooms the jar
     * rescued. The merge rule:
     * <ul>
     *   <li>A USABLE disk room wins (a player's own capture beats the shipped copy).</li>
     *   <li>An UNUSABLE disk room (e.g. an old footprint, {@link Room#currentFormat()}) loses to a usable bundled one.</li>
     *   <li>If NEITHER is usable the disk one stays; a room on only one side is kept.</li>
     * </ul>
     *
     * <p>The disk winner is decided BEFORE the bundled blocks are decoded, so a good instance does not gunzip block
     * arrays it will discard. Never throws: a missing container or index logs one line and keeps the disk rooms.
     */
    private static int mergeBundled(Map<String, Room> fresh) {
        List<String> names;
        try {
            java.util.Optional<Path> index = bundled(BUNDLED_INDEX);
            if (index.isEmpty()) {
                LOGGER.warn("No bundled room library in this jar ({} is missing) - using only the {} room(s) "
                        + "in this instance's config folder", BUNDLED_INDEX, fresh.size());
                return 0;
            }
            names = new ArrayList<>();
            for (String line : Files.readString(index.get(), StandardCharsets.UTF_8).split("\\R")) {
                // Strips what safeName() cannot emit, notably a UTF-8 BOM, which would silently lose the first room.
                String name = line.replaceAll("[^A-Za-z0-9._-]", "");
                if (!name.isEmpty()) {
                    names.add(name);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Could not read the bundled room index ({}) - using only this instance's rooms",
                    e.getClass().getSimpleName());
            return 0;
        }

        int rescued = 0;
        for (String fileName : names) {
            try {
                java.util.Optional<Path> p = bundled(BUNDLED_ROOT + "/" + fileName + ".json");
                if (p.isEmpty()) {
                    LOGGER.warn("Bundled room {} is listed in the index but not in the jar", fileName);
                    continue;
                }
                JsonObject json = JsonParser.parseString(
                        Files.readString(p.get(), StandardCharsets.UTF_8)).getAsJsonObject();
                // The name in the file, not the file name ("Arrow Trap" is stored as Arrow_Trap.json).
                String name = json.has("name") ? json.get("name").getAsString() : null;
                if (name == null || name.isBlank()) continue;
                Room disk = fresh.get(name);
                if (disk != null && disk.usable()) {
                    continue;
                }
                Room b = fromJson(json);
                if (b == null) continue;
                b.fromJar = true;
                if (disk == null) {
                    fresh.put(b.name, b);
                } else if (b.usable()) {
                    fresh.put(b.name, b);
                    rescued++;
                }
                // else: neither is usable; the disk room stays with its partial progress.
            } catch (Exception e) {
                LOGGER.warn("Could not read the bundled room {} ({})", fileName, e.getClass().getSimpleName());
            }
        }
        return rescued;
    }

    /** One file inside this mod's own jar, or empty when there is no container (never throws). */
    private static java.util.Optional<Path> bundled(String inner) {
        try {
            return FabricLoader.getInstance().getModContainer(MOD_ID).flatMap(c -> c.findPath(inner));
        } catch (Throwable t) {
            return java.util.Optional.empty();
        }
    }

    /** Rooms built in code, in a SEPARATE map so one can never be counted as captured or reach the shipped library. Never saved, counted or reported missing. */
    private static final Map<String, Room> TEST_ROOMS = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    /** Builds an empty SYNTHETIC room. Never persisted; see {@link #TEST_ROOMS}. */
    static synchronized Room createTestRoom(String name, int sizeX, int sizeZ) {
        Room r = new Room(name, sizeX, sizeZ);
        TEST_ROOMS.put(name, r);
        return r;
    }

    /** Whether a room of this name is known, captured or synthetic. */
    public static synchronized boolean has(String name) {
        load();
        return ROOMS.containsKey(name) || TEST_ROOMS.containsKey(name);
    }

    /** One room by name, or null; a captured room wins over a synthetic one of the same name. */
    public static synchronized Room get(String name) {
        load();
        Room real = ROOMS.get(name);
        return real != null ? real : TEST_ROOMS.get(name);
    }

    /** Every room name known, captured or synthetic, for the picker. */
    public static synchronized java.util.List<String> names() {
        load();
        java.util.Set<String> all = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        all.addAll(ROOMS.keySet());
        all.addAll(TEST_ROOMS.keySet());
        return new java.util.ArrayList<>(all);
    }

    /** Whether this room is one the sim will place: {@link Room#usable()} by name, the one authority. */
    public static synchronized boolean isUsable(String name) {
        Room r = get(name);
        return r != null && r.usable();
    }

    /**
     * How many grid cells a captured room covers ({@code tilesX * tilesZ}), the inverse of the capture footprint in
     * one place, since the layout planner and the paste MUST agree. 0 when the room is unknown or not in the current format.
     */
    public static synchronized int cellFootprint(String name) {
        Room r = ROOMS.get(name);
        if (r == null || !r.currentFormat()) return 0;
        return Math.max(1, (r.sizeX - 1) / (TILE + 1)) * Math.max(1, (r.sizeZ - 1) / (TILE + 1));
    }

    /** Tiles across on X, 0 when the room is unknown or not in the current format. */
    public static synchronized int tilesX(String name) {
        Room r = ROOMS.get(name);
        return r == null || !r.currentFormat() ? 0 : Math.max(1, (r.sizeX - 1) / (TILE + 1));
    }

    public static synchronized int roomCount() { return ROOMS.size(); }

    /** Moves an unreadable room file aside (renamed, never deleted: it is the player's data) so it is not failed on every load; the shipped copy is used instead. */
    private static void quarantine(Path f) {
        try {
            Files.move(f, f.resolveSibling(f.getFileName() + ".corrupt"),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            LOGGER.warn("Could not move aside the unreadable room {}", f.getFileName());
        }
    }

    /** How many rooms are finished AND in the current format; the caller holds the lock. */
    private static int completeCountLocked() {
        int n = 0;
        for (Room r : ROOMS.values()) {
            if (r.usable()) {
                n++;
            }
        }
        return n;
    }

    /** A room's file name in the library, the shape every capture has been saved under ({@code Arrow_Trap.json}). */
    static String safeName(String name) { return name.replaceAll("[^A-Za-z0-9._-]", "_"); }

    private static void decodeShorts(String encoded, short[] into) {
        if (encoded == null || encoded.isEmpty()) return;
        try (var in = new java.io.DataInputStream(new java.util.zip.GZIPInputStream(
                new java.io.ByteArrayInputStream(java.util.Base64.getDecoder().decode(encoded))))) {
            for (int i = 0; i < into.length; i++) {
                into[i] = in.readShort();
            }
        } catch (java.io.EOFException expected) {
            // A shorter array: the rest stays at its default (better a partly-read room than none).
        } catch (Exception e) {
            LOGGER.warn("Could not read a room's compressed blocks", e);
        }
    }

    private static void decodeBits(String encoded, boolean[] into) {
        if (encoded == null || encoded.isEmpty()) return;
        try {
            byte[] packed = java.util.Base64.getDecoder().decode(encoded);
            for (int i = 0; i < into.length && (i >> 3) < packed.length; i++) {
                into[i] = (packed[i >> 3] & (1 << (i & 7))) != 0;
            }
        } catch (Exception e) {
            LOGGER.warn("Could not read a room's seen-column data", e);
        }
    }

    private static Room fromJson(JsonObject o) {
        String name = o.get("name").getAsString();
        // The band the FILE was written with, not today's constant; older files fall back to 60..140.
        int fileMinY = o.has("minY") ? o.get("minY").getAsInt() : 60;
        int fileMaxY = o.has("maxY") ? o.get("maxY").getAsInt() : 140;
        Room r = new Room(name, o.get("sizeX").getAsInt(), o.get("sizeZ").getAsInt(), fileMinY, fileMaxY);
        JsonArray pal = o.getAsJsonArray("palette");
        for (int i = 0; i < pal.size(); i++) {
            r.paletteFor(pal.get(i).getAsString());
        }
        // Gzipped "blocksZ" or the old plain number array.
        if (o.has("blocksZ")) {
            decodeShorts(o.get("blocksZ").getAsString(), r.wide);
        } else if (o.has("blocks")) {
            JsonArray blocks = o.getAsJsonArray("blocks");
            for (int i = 0; i < blocks.size() && i < r.wide.length; i++) {
                r.wide[i] = blocks.get(i).getAsShort();
            }
        }
        // Older files without a margin infer it from the size.
        r.margin = o.has("margin")
                ? o.get("margin").getAsInt()
                : (o.get("sizeX").getAsInt() % TILE == WALL_MARGIN * 2 ? WALL_MARGIN : 0);
        if (o.has("seenZ")) {
            decodeBits(o.get("seenZ").getAsString(), r.seenColumn);
        } else if (o.has("seenColumn")) {
            JsonArray seen = o.getAsJsonArray("seenColumn");
            for (int i = 0; i < seen.size() && i < r.seenColumn.length; i++) {
                r.seenColumn[i] = seen.get(i).getAsBoolean();
            }
        }
        if (o.has("mobSpawns")) {
            JsonArray spawns = o.getAsJsonArray("mobSpawns");
            for (int i = 0; i < spawns.size(); i++) {
                r.mobSpawns.add(spawns.get(i).getAsString());
            }
        }
        return r;
    }

    /** A capture-local cell turned by {@code degrees} (0, 90, 180, 270) inside a {@code sizeX} by {@code sizeZ} frame. */
    static int[] rotateLocal(int x, int z, int sizeX, int sizeZ, int degrees) {
        return switch (degrees) {
            case 0 -> new int[]{x, z};
            case 90 -> new int[]{sizeZ - 1 - z, x};
            case 180 -> new int[]{sizeX - 1 - x, sizeZ - 1 - z};
            case 270 -> new int[]{z, sizeX - 1 - x};
            default -> throw new IllegalArgumentException(
                    "rotation must be 0, 90, 180 or 270 degrees, got " + degrees);
        };
    }
}
