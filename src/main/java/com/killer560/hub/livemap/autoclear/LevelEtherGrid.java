package com.killer560.hub.livemap.autoclear;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BannerBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.CauldronBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The world as {@link EtherSearch} reads it: one byte of flags per block, a 4096-byte array per chunk section.
 *
 * <p>Filled a section at a time (a ray walk is a section scan in disguise) and KEPT between searches, since the next click
 * reads mostly the same sections. An entry is reused only while the chunk still holds the same section object; the
 * packet hooks in {@code LiveMapPacketListenerMixin} drop a section when a block in it changes ({@link #invalidate}) or its
 * chunk is resent or forgotten ({@link #invalidateColumn}), and anything older than {@link #MAX_AGE_MS} is refilled
 * regardless.
 *
 * <p>The floor graph ({@link WarpGraph}) keeps edges worked out from these flags. A packet hook sets the section's old flags
 * aside, and on the planner thread {@link #processChanges} reads it again and reports it only if the FLAGS differ, so a
 * lever, a chest lid or a chunk re-sent unchanged costs the graph nothing.
 *
 * <p>One instance per search and one thread per instance; the shared cache is the only concurrent part.
 */
public final class LevelEtherGrid implements EtherSearch.Grid {

    private static final long MAX_AGE_MS = 15_000;
    // Air sections are cached too (one shared array) and a view of a floor reaches ~10,000 sections. Overflowing clears the floor graph, so this must stay well above that.
    private static final int MAX_ENTRIES = 40_000;

    /** A section with nothing in it, and anything outside the world: all air. */
    private static final byte[] AIR_SECTION = new byte[4096];

    static {
        Arrays.fill(AIR_SECTION, (byte) (EtherSearch.PASSABLE | EtherSearch.AIR));
    }

    private record Entry(LevelChunkSection section, byte[] flags, long madeAtMs) {
    }

    private static final ConcurrentHashMap<Long, Entry> CACHE = new ConcurrentHashMap<>();
    private static volatile Level cacheLevel;

    /** Flags per block-state id, -1 until first seen. Racy writes are harmless: every writer writes the same. */
    private static volatile int[] stateFlags;

    private final Level level;

    // A small per-search open-addressing table: section key -> flags array.
    private long[] keys = new long[256];
    private byte[][] vals = new byte[256][];
    private int size;
    private long lastKey = Long.MIN_VALUE;
    private byte[] last;
    // A direct window of section refs around where the search starts (33 x 33 columns by 32 sections, covers any dungeon), so the common case is an array index, not a hash probe.
    private static final int WIN_XZ = 33;
    private static final int WIN_Y = 32;
    /** Column by column, made as read: one flat array of every section was 140 KB for each grid. */
    private byte[][][] window;
    private int winX;
    private int winY;
    private int winZ;

    /** Sections this search had to fill rather than take from the cache, for the timing log. */
    int filled;

    LevelEtherGrid(Level level) {
        this.level = level;
        Arrays.fill(keys, Long.MIN_VALUE);
        if (cacheLevel != level) {
            CACHE.clear();
            DIRTY.clear();
            PREVIOUS.clear();
            cacheLevel = level;
        }
    }

    private static long sectionKey(int sx, int sy, int sz) {
        return ((long) (sx & 0x3FFFFF) << 42) | ((long) (sz & 0x3FFFFF) << 20) | (sy & 0xFFFFFL);
    }

    @Override
    public int flags(int x, int y, int z) {
        int sx = x >> 4;
        int sy = y >> 4;
        int sz = z >> 4;
        long key = sectionKey(sx, sy, sz);
        byte[] arr;
        if (key == lastKey) {
            arr = last;
        } else {
            if (window == null) {
                window = new byte[WIN_XZ * WIN_XZ][][];
                winX = sx - WIN_XZ / 2;
                winY = sy - WIN_Y / 2;
                winZ = sz - WIN_XZ / 2;
            }
            int wx = sx - winX;
            int wy = sy - winY;
            int wz = sz - winZ;
            byte[][] column = null;
            if ((wx | wy | wz) >= 0 && wx < WIN_XZ && wz < WIN_XZ && wy < WIN_Y) {
                column = window[wz * WIN_XZ + wx];
                if (column == null) {
                    column = window[wz * WIN_XZ + wx] = new byte[WIN_Y][];
                }
            }
            arr = column != null ? column[wy] : null;
            if (arr == null) {
                arr = localGet(key);
                if (arr == null) {
                    arr = load(sx, sy, sz, key);
                    localPut(key, arr);
                }
                if (column != null) {
                    column[wy] = arr;
                }
            }
            lastKey = key;
            last = arr;
        }
        int f = arr[((y & 15) << 8) | ((z & 15) << 4) | (x & 15)] & 0xFF;
        return com.killer560.hub.crushers.CrusherField.planFlags(x, y, z, f,
                EtherSearch.PASSABLE | EtherSearch.AIR, EtherSearch.BLACKLIST);
    }

    private byte[] localGet(long key) {
        int mask = keys.length - 1;
        int i = (int) (key ^ (key >>> 29) ^ (key >>> 43)) & mask;
        while (keys[i] != Long.MIN_VALUE) {
            if (keys[i] == key) {
                return vals[i];
            }
            i = (i + 1) & mask;
        }
        return null;
    }

    private void localPut(long key, byte[] val) {
        if ((size + 1) * 2 > keys.length) {
            long[] oldK = keys;
            byte[][] oldV = vals;
            keys = new long[oldK.length * 2];
            vals = new byte[oldK.length * 2][];
            Arrays.fill(keys, Long.MIN_VALUE);
            size = 0;
            for (int i = 0; i < oldK.length; i++) {
                if (oldK[i] != Long.MIN_VALUE) {
                    localPut(oldK[i], oldV[i]);
                }
            }
        }
        int mask = keys.length - 1;
        int i = (int) (key ^ (key >>> 29) ^ (key >>> 43)) & mask;
        while (keys[i] != Long.MIN_VALUE && keys[i] != key) {
            i = (i + 1) & mask;
        }
        if (keys[i] == Long.MIN_VALUE) {
            size++;
        }
        keys[i] = key;
        vals[i] = val;
    }

    private byte[] load(int sx, int sy, int sz, long key) {
        if (mirrorOn) {
            long col = columnKey(sx, sz);
            if (MIRROR_COLUMNS.contains(col) && !FRESH_COLUMNS.contains(col)) {
                byte[] m = MIRROR.get(key);
                return m != null ? m : AIR_SECTION;
            }
        }
        int seen = DROPS.get();
        LevelChunk chunk = level.getChunk(sx, sz);
        LevelChunkSection section = null;
        if (chunk != null) {
            LevelChunkSection[] sections = chunk.getSections();
            int idx = chunk.getSectionIndex(sy << 4);
            if (idx >= 0 && idx < sections.length) {
                section = sections[idx];
            }
        }
        // Air is cached too (with the section it was, or null for no chunk), so the floor graph can be told which sections really changed.
        long now = System.currentTimeMillis();
        Entry e = CACHE.get(key);
        if (e != null && e.section() == section && now - e.madeAtMs() < MAX_AGE_MS) {
            return e.flags();
        }
        byte[] out = section == null || section.hasOnlyAir() ? AIR_SECTION
                : fillSettled(level, section, sx << 4, sy << 4, sz << 4);
        if (out != AIR_SECTION) {
            filled++;
        }
        if (CACHE.size() > MAX_ENTRIES) {
            CACHE.clear();
            WarpGraph g = listener;
            if (g != null) {
                g.clear();   // what it read can no longer be compared against
            }
        }
        if (e != null && !Arrays.equals(e.flags(), out)) {
            // A change the packet hooks did not report, caught by the 15 s refill.
            WarpGraph g = listener;
            if (g != null) {
                reportDifference(g, sx, sy, sz, e.flags(), out);
            }
        }
        CACHE.put(key, new Entry(section, out, now));
        if (DROPS.get() != seen) {
            // A block changed while this was read: its hook found no entry to drop, and the old blocks would stay for 15 s.
            markDirty(key);
        }
        return out;
    }

    /** The floor graph to tell about sections whose flags changed (EtherwarpPathfinder sets it). */
    static volatile WarpGraph listener;

    /** Sections a packet touched, and the flags they had before, until the planner compares them. */
    private static final java.util.concurrent.ConcurrentLinkedQueue<Long> DIRTY =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final ConcurrentHashMap<Long, byte[]> PREVIOUS = new ConcurrentHashMap<>();

    static {
        com.killer560.hub.crushers.CrusherField.dropped = LevelEtherGrid::recheck;
    }

    /** Goes up before a changed section is dropped, so a read that overlapped the change knows its copy may be the old one. */
    private static final java.util.concurrent.atomic.AtomicInteger DROPS = new java.util.concurrent.atomic.AtomicInteger();

    private static void markDirty(long key) {
        Entry old = CACHE.remove(key);
        if (old != null) {
            PREVIOUS.putIfAbsent(key, old.flags());
            DIRTY.add(key);
        }
    }

    /** Whether a packet touched a section the planner has read and not compared since. */
    static boolean hasPendingChanges() {
        return !DIRTY.isEmpty();
    }

    /** Planner thread: reads every section a packet touched again and tells the floor graph about the ones whose FLAGS changed. A section the planner never read is not queued. */
    static void processChanges(Level level) {
        if (DIRTY.isEmpty()) {
            return;
        }
        WarpGraph g = listener;
        LevelEtherGrid grid = new LevelEtherGrid(level);
        Long key;
        while ((key = DIRTY.poll()) != null) {
            byte[] before = PREVIOUS.remove(key);
            if (before == null) {
                continue;
            }
            int sx = (int) (key >>> 42) << 10 >> 10;
            int sz = (int) ((key >>> 20) & 0x3FFFFF) << 10 >> 10;
            int sy = (int) (key & 0xFFFFFL) << 12 >> 12;
            byte[] now = grid.load(sx, sy, sz, key);
            if (g != null && !Arrays.equals(before, now)) {
                reportDifference(g, sx, sy, sz, before, now);
            }
        }
    }

    /** Tells the graph the box of blocks whose flags differ between two copies of a section, so it re-checks only the aims near them. */
    private static void reportDifference(WarpGraph g, int sx, int sy, int sz, byte[] before, byte[] now) {
        int x0 = 16;
        int y0 = 16;
        int z0 = 16;
        int x1 = -1;
        int y1 = -1;
        int z1 = -1;
        for (int i = 0; i < 4096; i++) {
            if (before[i] != now[i]) {
                int x = i & 15;
                int z = (i >> 4) & 15;
                int y = i >> 8;
                x0 = Math.min(x0, x);
                y0 = Math.min(y0, y);
                z0 = Math.min(z0, z);
                x1 = Math.max(x1, x);
                y1 = Math.max(y1, y);
                z1 = Math.max(z1, z);
            }
        }
        if (x1 < 0) {
            return;
        }
        g.blocksChanged((sx << 4) + x0, (sy << 4) + y0, (sz << 4) + z0, (sx << 4) + x1, (sy << 4) + y1,
                (sz << 4) + z1);
        TeleportUtils.wayOutsChanged();
        // The precomputed trips through that box are dropped, every other one is planned again soon (TripCache).
        com.killer560.hub.pathfinding.MoveHooks.blocksChanged.changed((sx << 4) + x0, (sy << 4) + y0, (sz << 4) + z0, (sx << 4) + x1, (sy << 4) + y1,
                (sz << 4) + z1);
    }

    /** {@link #fill} on the planner thread can overlap the client thread applying a packet to the same section (the palette container throws); the write takes microseconds, so read again. */
    private static byte[] fillSettled(Level level, LevelChunkSection section, int bx, int by, int bz) {
        for (int tries = 1; ; tries++) {
            try {
                return fill(level, section, bx, by, bz);
            } catch (net.minecraft.ReportedException e) {
                if (tries >= 5) {
                    throw e;
                }
                Thread.onSpinWait();
            }
        }
    }

    private static byte[] fill(Level level, LevelChunkSection section, int bx, int by, int bz) {
        byte[] out = new byte[4096];
        BlockState lastState = null;
        int lastFlags = 0;
        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    BlockState s = section.getBlockState(lx, ly, lz);
                    if (s != lastState) {
                        lastState = s;
                        lastFlags = flagsFor(level, s, mut.set(bx + lx, by + ly, bz + lz));
                    }
                    out[(ly << 8) | (lz << 4) | lx] = (byte) lastFlags;
                }
            }
        }
        return out;
    }

    /** The byte for one state: passable/feet flags, the landing blacklist, air, and the collision top, worked out once per state (the top at the first position it is met at). */
    private static int flagsFor(Level level, BlockState state, BlockPos pos) {
        int id = Block.getId(state);
        int[] table = stateFlags;
        if (table == null || id >= table.length) {
            int[] fresh = new int[Math.max(id + 1, Block.BLOCK_STATE_REGISTRY.size())];
            Arrays.fill(fresh, -1);
            if (table != null) {
                System.arraycopy(table, 0, fresh, 0, table.length);
            }
            stateFlags = table = fresh;
        }
        int known = id >= 0 ? table[id] : -1;
        if (known >= 0) {
            return known;
        }
        int f = TeleportUtils.flagsOf(state) & (EtherSearch.PASSABLE | EtherSearch.BLOCKS_FEET | EtherSearch.RAY_STOP);
        if (state.isAir()) {
            f |= EtherSearch.AIR;
        }
        if (blackListed(state) || (f & EtherSearch.RAY_STOP) != 0) {
            f |= EtherSearch.BLACKLIST;
        }
        if ((f & EtherSearch.PASSABLE) == 0) {
            var shape = state.getCollisionShape(level, pos);
            double top = shape.max(Direction.Axis.Y);
            int ceil = (int) Math.max(1.0, Math.ceil(top));
            f |= Math.min(3, ceil) << EtherSearch.TOP_SHIFT;
            if (!fullTop(shape)) {
                f |= EtherSearch.BLACKLIST;
            }
        }
        if (id >= 0) {
            table[id] = f;
        }
        return f;
    }

    /** Whether the block's collision shape covers the WHOLE top of its cell, flat (a full block, top slab, double slab, upside-down stair). Never a landing on the way; only a goal he chose may be one. */
    static boolean fullTop(net.minecraft.world.phys.shapes.VoxelShape shape) {
        return !shape.isEmpty() && Block.isFaceFull(shape, Direction.UP);
    }

    /** Whether {@code pos} may be landed on on the way: not on the blacklist and its top is {@link #fullTop}. */
    public static boolean fullLanding(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return !blackListed(state) && fullTop(state.getCollisionShape(level, pos));
    }

    /** The landing blacklist. */
    static boolean blackListed(BlockState state) {
        if (state == null) {
            return true;
        }
        var block = state.getBlock();
        boolean bottomSlab = block instanceof SlabBlock && state.hasProperty(SlabBlock.TYPE)
                && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM;
        return bottomSlab || block instanceof CarpetBlock || block instanceof WallBlock || block instanceof FenceBlock
                || block instanceof FenceGateBlock || block instanceof HopperBlock || block instanceof CauldronBlock
                || block instanceof BannerBlock;
    }

    /** Block changes within 32 blocks of a watched spot (client thread): Auto Secret plans again the tick one comes. null = nobody asks. */
    private static BlockPos watch;
    private static int watchHits;
    private static final double WATCH_RANGE_SQ = 32 * 32;

    /** Watches {@code at} (null: stop) and returns the count so far. */
    public static int watch(BlockPos at) {
        watch = at;
        return watchHits;
    }

    public static int watchHits() {
        return watchHits;
    }

    /** Goals no warp led to ({@link ClearExecutor#shutGoal}, client thread): one goes as a block within 32 blocks of it changes, all as a gate opens. */
    private static final java.util.Set<BlockPos> SHUT = new java.util.HashSet<>();
    private static final int SHUT_MAX = 64;

    public static void watchShut(BlockPos goal) {
        if (SHUT.size() < SHUT_MAX) {
            SHUT.add(goal);
        }
    }

    /** Whether nothing that could open {@code goal} changed since {@link #watchShut}. */
    public static boolean stillShut(BlockPos goal) {
        return SHUT.contains(goal);
    }

    public static void forgetShut() {
        SHUT.clear();
    }

    /** Gate blocks in their barrier phase (client thread): a lever's gate turns to BARRIER when the lever registers and to air 25 ticks later (a door's 14). Block position -> the client tick it turned; bounded. */
    private static final java.util.Map<Long, Long> GATE = new java.util.HashMap<>();
    private static final int GATE_TICKS = 40;
    private static final int GATE_MAX = 512;
    /** Ticks a lever's gate stands as barriers. */
    private static final int GATE_FALL = 25;
    /** Goes up with every block that turns to barrier. */
    private static int gateStamp;

    /** Whether any gate block stands as a barrier now. Client thread, like all of these. */
    public static boolean gateUp() {
        return !GATE.isEmpty();
    }

    public static int gateStamp() {
        return gateStamp;
    }

    /** The falling gate's blocks, packed for the planner. */
    public static java.util.Set<Long> gateBlocks() {
        java.util.Set<Long> out = new java.util.HashSet<>();
        for (long p : GATE.keySet()) {
            out.add(EtherSearch.pack(BlockPos.getX(p), BlockPos.getY(p), BlockPos.getZ(p)));
        }
        return out;
    }

    /** Ticks until the last falling gate is air, 0 for none. */
    public static int gateLeft() {
        return gateLeft(null, null, null);
    }

    /**
     * Ticks until no falling gate stands in the line from {@code eye} to {@code end}, on its landing block {@code onto} or in
     * the room above that; 0 with none there. A gate a few ticks late has 1 left, one much later does not count as falling.
     */
    public static int gateLeft(net.minecraft.world.phys.Vec3 eye, net.minecraft.world.phys.Vec3 end, BlockPos onto) {
        long now = com.killer560.hub.pathfinding.MoveHooks.clientTick.getAsLong();
        int left = 0;
        for (java.util.Map.Entry<Long, Long> e : GATE.entrySet()) {
            int age = (int) (now - e.getValue());
            int still = age > GATE_TICKS ? 0 : Math.max(1, GATE_FALL - age);
            if (still <= left) {
                continue;
            }
            BlockPos b = BlockPos.of(e.getKey());
            if (eye == null || b.getX() == onto.getX() && b.getZ() == onto.getZ() && b.getY() >= onto.getY() && b.getY() <= onto.getY() + 2
                    || new net.minecraft.world.phys.AABB(b).clip(eye, end).isPresent()) {
                left = still;
            }
        }
        return left;
    }

    /** Whether a gate within 32 blocks of {@code near} is in its barrier phase: the way it shuts is about to open. */
    public static boolean gateDropping(BlockPos near) {
        long now = com.killer560.hub.pathfinding.MoveHooks.clientTick.getAsLong();
        GATE.values().removeIf(t -> now - t > GATE_TICKS);
        for (long p : GATE.keySet()) {
            if (BlockPos.of(p).distSqr(near) <= WATCH_RANGE_SQ) {
                return true;
            }
        }
        return false;
    }

    /** Ticks since the block at {@code pos} turned to barrier; 0 when that was not seen. */
    public static int gateAge(BlockPos pos) {
        Long since = GATE.get(pos.asLong());
        return since == null ? 0 : (int) (com.killer560.hub.pathfinding.MoveHooks.clientTick.getAsLong() - since);
    }

    /** Goes up with every block and chunk the server changes (client thread). */
    private static int changes;

    public static int changes() {
        return changes;
    }

    /** A block changed: forget its section. Called on the client thread after vanilla has applied it. */
    public static void invalidate(BlockPos pos, BlockState state) {
        changes++;
        SealedPocket.changed(pos);
        if (state.is(net.minecraft.world.level.block.Blocks.BARRIER)) {
            if (GATE.size() >= GATE_MAX) {
                GATE.clear();
            }
            gateStamp++;
            GATE.put(pos.asLong(), com.killer560.hub.pathfinding.MoveHooks.clientTick.getAsLong());
        } else if (!GATE.isEmpty() && GATE.remove(pos.asLong()) != null) {
            SHUT.clear();
        }
        if (!SHUT.isEmpty()) {
            SHUT.removeIf(g -> g.distSqr(pos) <= WATCH_RANGE_SQ);
        }
        if (watch != null && watch.distSqr(pos) <= WATCH_RANGE_SQ) {
            watchHits++;
        }
        DROPS.incrementAndGet();
        // A crusher's slices move every few ticks: counted as changes they never let a search be ready.
        if (!com.killer560.hub.crushers.CrusherField.swept(pos)) {
            markDirty(sectionKey(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
        }
        if (mirrorOn && FRESH_COLUMNS.add(columnKey(pos.getX() >> 4, pos.getZ() >> 4))) {
            // The server only sends block changes for a chunk it sent him, so his copy is current and the whole column
            // now reads from it instead of the snapshot.
            columnSwitched(pos.getX() >> 4, pos.getZ() >> 4);
        }
    }

    /** Reads the sections a box touches again: changes in it were left out. */
    private static void recheck(net.minecraft.world.phys.AABB box) {
        DROPS.incrementAndGet();
        for (int x = (int) box.minX >> 4; x <= (int) box.maxX - 1 >> 4; x++) {
            for (int y = (int) box.minY >> 4; y <= (int) box.maxY - 1 >> 4; y++) {
                for (int z = (int) box.minZ >> 4; z <= (int) box.maxZ - 1 >> 4; z++) {
                    markDirty(sectionKey(x, y, z));
                }
            }
        }
    }

    /** A batch of block changes in one section. Kept out of the mixin so the mixin holds no lambda. */
    public static void invalidate(net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket packet) {
        packet.runUpdates(LevelEtherGrid::invalidate);
    }

    /** A chunk was resent or forgotten: forget every section of the column. */
    public static void invalidateColumn(int chunkX, int chunkZ) {
        changes++;
        if (watch != null && Math.abs((chunkX << 4) + 8 - watch.getX()) <= 40 && Math.abs((chunkZ << 4) + 8 - watch.getZ()) <= 40) {
            watchHits++;
        }
        if (!SHUT.isEmpty()) {
            SHUT.removeIf(g -> Math.abs((chunkX << 4) + 8 - g.getX()) <= 40 && Math.abs((chunkZ << 4) + 8 - g.getZ()) <= 40);
        }
        if (mirrorOn && FRESH_COLUMNS.add(columnKey(chunkX, chunkZ))) {
            columnSwitched(chunkX, chunkZ);
        }
        markColumnDirty(chunkX, chunkZ);
    }

    private static void columnSwitched(int chunkX, int chunkZ) {
        if (MIRROR_COLUMNS.contains(columnKey(chunkX, chunkZ))) {
            WarpGraph g = listener;
            if (g != null) {
                g.columnChanged(chunkX, chunkZ);
            }
            TeleportUtils.wayOutsChanged();
            com.killer560.hub.pathfinding.MoveHooks.blocksChanged.changed(chunkX << 4, Integer.MIN_VALUE / 2, chunkZ << 4, (chunkX << 4) + 15,
                    Integer.MAX_VALUE / 2, (chunkZ << 4) + 15);
        }
    }

    private static void markColumnDirty(int chunkX, int chunkZ) {
        DROPS.incrementAndGet();
        long sx = chunkX & 0x3FFFFF;
        long sz = chunkZ & 0x3FFFFF;
        for (Long k : CACHE.keySet()) {
            if (((k >>> 42) & 0x3FFFFF) == sx && ((k >>> 20) & 0x3FFFFF) == sz) {
                markDirty(k);
            }
        }
    }

    /**
     * THE SIM ONLY: the floor as the integrated server holds it, for the chunks his client has not been sent since the
     * floor was built. The sim rewrites a floor without telling clients, so such a chunk still holds the PREVIOUS floor
     * (or reads as air) and the search would plan through walls that are not there.
     *
     * <p>{@link #mirror} is called on the server thread when a sim build has finished; a column then reads from this
     * snapshot until his client receives that chunk (or a block change in it). {@link #dropMirror} on leaving the sim.
     * Nothing outside the sim calls {@link #mirror}, so on Hypixel {@code mirrorOn} is false.
     */
    private static final ConcurrentHashMap<Long, byte[]> MIRROR = new ConcurrentHashMap<>();
    private static final java.util.Set<Long> MIRROR_COLUMNS = ConcurrentHashMap.newKeySet();
    private static final java.util.Set<Long> FRESH_COLUMNS = ConcurrentHashMap.newKeySet();
    private static volatile boolean mirrorOn;

    private static long columnKey(int sx, int sz) {
        return ((long) sx << 32) ^ (sz & 0xFFFFFFFFL);
    }

    /** Snapshots every chunk column touching the block box from the server's own level. SERVER THREAD ONLY. Returns how many non-empty sections it copied. */
    public static int mirror(net.minecraft.server.level.ServerLevel serverLevel,
                             int minX, int minZ, int maxX, int maxZ) {
        MIRROR.clear();
        MIRROR_COLUMNS.clear();
        FRESH_COLUMNS.clear();
        CACHE.clear();
        DIRTY.clear();
        PREVIOUS.clear();
        WarpGraph g = listener;
        if (g != null) {
            g.clear();   // a new floor
        }
        int copied = 0;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                LevelChunk chunk = serverLevel.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;   // not loaded on the server either: leave this column to the client
                }
                LevelChunkSection[] sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    LevelChunkSection section = sections[i];
                    if (section == null || section.hasOnlyAir()) {
                        continue;
                    }
                    int sy = chunk.getSectionYFromSectionIndex(i);
                    MIRROR.put(sectionKey(cx, sy, cz), fill(serverLevel, section, cx << 4, sy << 4, cz << 4));
                    copied++;
                }
                MIRROR_COLUMNS.add(columnKey(cx, cz));
            }
        }
        mirrorOn = true;
        return copied;
    }

    /** Leaving the sim: back to reading only the client's world. */
    public static void dropMirror() {
        mirrorOn = false;
        MIRROR.clear();
        MIRROR_COLUMNS.clear();
        FRESH_COLUMNS.clear();
        CACHE.clear();
        DIRTY.clear();
        PREVIOUS.clear();
        WarpGraph g = listener;
        if (g != null) {
            g.clear();
        }
    }
}
