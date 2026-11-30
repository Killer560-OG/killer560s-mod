package com.killer560.hub.chunkcache;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.livemap.LiveMapConfig;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Chunk Cache (killer560, 2026-09-15): keeps every chunk this client has loaded reachable in memory for the rest of
 * the world session, so features that read the world - the Interactive Map and its etherwarp pathfinder, secret
 * waypoints, the solvers, etherwarp raycasts - keep seeing blocks in rooms already visited instead of air.
 *
 * <h2>Why this is needed on 26.1.2</h2>
 * {@code ClientChunkCache} stores chunks in a fixed {@code (2r+1)^2} ring ({@code r = serverViewDistance + 3}) around
 * the view center, and {@code getChunk} refuses anything outside that ring ({@code Storage.inRange}) - so walking
 * away is enough to make a chunk unreadable even before the server's {@code ClientboundForgetLevelChunkPacket}
 * arrives. Canceling that packet (the Live Map's existing "Keep Chunks Loaded") therefore cannot be enough on its own.
 *
 * <h2>How it works</h2>
 * Every chunk the server sends is recorded in the world's {@link ChunkCacheStore} as it is applied
 * ({@code ClientChunkCache.replaceWithPacketData}), and {@code getChunk} falls back to that store whenever vanilla
 * would have answered "not loaded" (null / the shared empty chunk). Because the store always holds the newest chunk
 * object the server sent for a position, a chunk that is still live in vanilla's ring is returned by vanilla itself
 * and is never shadowed by a stale copy; when the server re-sends a chunk, the cached copy is replaced.
 * <p>
 * Block entities survive the eviction: {@code ClientLevel.unload} would clear a chunk's block-entity map, so for a
 * chunk this cache owns the two block-entity calls inside {@code LevelChunk.clearAllBlockEntities} are skipped
 * ({@code ChunkCacheLevelChunkMixin}) - the map is left exactly as it was, never cleared and never re-filled, so a
 * worker thread reading a cached chunk can never see a half-restored map. The ticker half of that method runs
 * untouched, and a cache-only chunk registers nothing new either: {@code addAndRegisterBlockEntity} is canceled for
 * it, so no block-entity ticker and no off-screen renderer entry is ever created behind vanilla's back.
 *
 * <h2>Who sees cached chunks</h2>
 * Content reads see them: {@code getBlockState}, {@code getFluidState}, {@code getBlockEntity}, heightmaps and
 * biomes all funnel through {@code getChunk(x, z, FULL, ...)} and are the whole point of the feature. Vanilla's
 * <em>decisions</em> do not: {@code ChunkSource.hasChunk} (and therefore {@code Level.isLoaded}) and
 * {@code Level.getChunkForCollisions} are routed back to a vanilla-only lookup, so entity/particle collision and
 * every {@code isLoaded} gate behave as if this feature were off. Mod code that deliberately wants "loaded, or
 * cached" asks {@link #isLoadedOrCached} instead.
 *
 * <h2>Known limitation</h2>
 * The server sends no block updates for chunks it no longer tracks, so a cached chunk is a snapshot from the moment
 * it was last sent. Blocks broken or placed there afterward are not reflected until the server sends that chunk
 * again, which replaces the cached copy.
 *
 * <h2>What is deliberately NOT changed</h2>
 * Rendering. Cached chunks have had their lighting disabled by vanilla, so drawing them would paint pitch-black
 * terrain; the two renderer lookups ({@code SectionRenderDispatcher$RenderSection.doesChunkExistAt} and
 * {@code RenderRegionCache}'s section copy) are routed back to a vanilla-only lookup, so the world looks exactly like
 * it does without this feature. Entity handling and the light engine (which asks for {@code ChunkStatus.EMPTY}, never
 * {@code FULL}) are untouched for the same reason. The one renderer path that survives a chunk's eviction -
 * {@code ClientLevel.globallyRenderedBlockEntities}, which {@code LevelRenderer} only prunes when an entry reports
 * removed - is cleaned out by hand on unload, since cached block entities are deliberately never marked removed.
 */
public final class ChunkCacheManager {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-chunkcache");
    private static boolean warnedNoStore;

    /** Set while a renderer lookup is running, so the {@code getChunk} fallback stays out of its way. */
    private static final ThreadLocal<boolean[]> BYPASS = ThreadLocal.withInitial(() -> new boolean[1]);
    /**
     * The client thread, and its own copy of the bypass flag. Every {@code isLoaded}, collision lookup and section
     * check runs these, mostly on the client thread, where a plain field does what the ThreadLocal does without the
     * map lookup (mixin FPS pass, 2026-10-15). Set once in {@link #register} (client init runs on that thread); any
     * other thread, or a read before that, sees a different thread here and takes the ThreadLocal.
     */
    private static Thread clientThread;
    private static boolean clientBypass;

    /** Recomputed once per client tick so the hot {@code getChunk} path is one volatile read, never a config read. */
    private static volatile boolean active;
    private static volatile int maxChunks = ChunkCacheConfig.DEFAULT_CHUNKS;

    private static WeakReference<ClientLevel> lastLevel = new WeakReference<>(null);
    /** The chunk currently inside {@code ClientLevel.unload} that this cache owns (client thread only). */
    private static LevelChunk unloadingCacheOnlyChunk;
    /** Fallback snapshot for the chunk inside {@code ClientLevel.unload} (client thread only, see below). */
    private static Map<BlockPos, BlockEntity> pendingBlockEntities;
    /** Set once BOTH halves of {@code ChunkCacheLevelChunkMixin}'s clearAllBlockEntities pair have proved they
     *  applied, which makes the snapshot path dead code. Half a pair is not enough - see {@link #keepsBlockEntities}. */
    private static boolean blockEntitiesKeptByMixin;
    private static boolean mapClearRedirected;
    private static boolean setRemovedRedirected;

    private ChunkCacheManager() {
    }

    public static void register() {
        clientThread = Thread.currentThread();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ChunkCacheManager.onClientTick", ChunkCacheManager::onClientTick));
        // Fabric fires DISCONNECT from Connection.channelInactive, which runs on the NETTY thread - while the render
        // thread is inside Minecraft.disconnect -> ClientPacketListener.clearLevel, where Fabric's lifecycle mixin walks
        // every loaded chunk's block-entity map. Releasing chunks here (clearAllBlockEntities -> blockEntities.clear())
        // emptied a map under that walk and crashed the client with an NPE in fastutil's iterator (26.2 sim, leaving
        // F7, 2026-10-05; the same race exists on 26.1.2 and on any real server). Everything this cache does with a
        // chunk happens on the render thread, so hand the release over to it; there it can never overlap clearLevel.
        //
        // Handed over as a flag the render tick drains, not only as a client.execute task: a pause-menu leave closes
        // the channel and then Minecraft.disconnect starts with dropAllTasks() (javap 26.1.2), which threw the task
        // away (the same loss SimWorld had, 97-sim-leave-build). The task stays for promptness; first one wins.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            PENDING_RELEASE.set(handler);
            client.execute(() -> drainRelease(client));
        });
        ClientTickEvents.END_CLIENT_TICK.register(ChunkCacheManager::drainRelease);
    }

    /** The connection that closed, until the render thread has released the cache for it. */
    private static final java.util.concurrent.atomic.AtomicReference<Object> PENDING_RELEASE =
            new java.util.concurrent.atomic.AtomicReference<>();

    /** Render thread: releases the cache once for a pending disconnect, unless a newer connection already exists. */
    private static void drainRelease(net.minecraft.client.Minecraft client) {
        Object closed = PENDING_RELEASE.getAndSet(null);
        if (closed == null) {
            return;
        }
        var now = client.getConnection();
        if (now != null && now != closed) {
            return;
        }
        active = false;
        onLevelChanged(null);
    }

    /**
     * Chunks whose next forget must go through Keep Chunks Loaded and take this cache's copy too: a sim floor was built
     * over them, so what either would keep is the old floor. The sim's server sends those forgets itself, in order
     * before any fresh copy (a drop queued on the client thread could land after one and leave a hole). Any thread;
     * at most one floor grid of entries, emptied as the forgets arrive and on a world change.
     */
    private static final Set<Long> SIM_FORGETS = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void expectForgets(long[] packed) {
        for (long p : packed) {
            SIM_FORGETS.add(p);
        }
    }

    /** Client thread, a forget packet: true (and this cache's copy is gone) when the sim asked for this one. */
    public static boolean takeSimForget(ChunkPos pos) {
        if (!SIM_FORGETS.remove(pos.pack())) {
            return false;
        }
        ChunkCacheStore store = storeOf(Minecraft.getInstance().level);
        if (store != null) {
            release(store.remove(pos.pack()));
        }
        simDrop = pos.pack();
        return true;
    }

    /** The sim forget being handled right now (client thread), for the ring drop below; MIN_VALUE when none. */
    private static long simDrop = Long.MIN_VALUE;

    /**
     * {@code ClientChunkCache.drop}: true once for the position of the sim forget being handled, so its ring slot is let
     * go even while the view center is far away (the ring keeps a chunk in its slot when only the center moves, and it
     * would come back as loaded, the old floor, when he lands).
     */
    public static boolean takeSimDrop(ChunkPos pos) {
        if (simDrop != pos.pack()) {
            return false;
        }
        simDrop = Long.MIN_VALUE;
        return true;
    }

    /** True when the feature (or the Live Map's "Keep Chunks Loaded", which defers to it) is currently on. */
    public static boolean isActive() {
        return active;
    }

    public static boolean isBypassed() {
        return Thread.currentThread() == clientThread ? clientBypass : BYPASS.get()[0];
    }

    private static boolean keepChunksLoadedRaw() {
        LiveMapConfig live = LiveMapConfig.getInstance();
        return live.isKeepChunksLoadedRaw() && live.isInteractiveMapEnabledRaw();
    }

    private static void onClientTick(Minecraft client) {
        ChunkCacheConfig cfg = ChunkCacheConfig.getInstance();
        // The Live Map's "Keep Chunks Loaded" keeps canceling forget packets exactly as before AND turns this cache
        // on, since canceling that packet alone does not survive the view center moving.
        active = cfg.isEnabled() || LiveMapConfig.getInstance().isKeepChunksLoaded();
        maxChunks = cfg.getMaxChunks();

        ClientLevel level = client.level;
        if (level != lastLevel.get()) {
            onLevelChanged(level);
            return;
        }
        if (level == null) {
            // Title screen / between worlds: there is no chunk cache to find, so a missing store here says nothing
            // about the mixin. Checking it here used to log a false "mixin did not apply" at every boot.
            return;
        }
        ChunkCacheStore store = storeOf(level);
        if (store == null) {
            if (active && !warnedNoStore) {
                warnedNoStore = true;
                LOGGER.warn("[ChunkCache] ClientChunkCache mixin did not apply - the chunk cache is inactive");
            }
            return;
        }
        if (!cfg.isEnabledRaw() && !keepChunksLoadedRaw()) {
            // Turned off in the GUI: hand the memory back. A "Skyblock Only" flicker only stops caching, it never
            // throws away what is already cached (the raw toggles are what is checked here).
            releaseAll(store);
            return;
        }
        trim(store);
    }

    private static void onLevelChanged(ClientLevel level) {
        // If ClientLevel.unload ever threw between the HEAD and RETURN injections, these still hold that chunk's
        // block entities (and through them the old level). Never carry them across a world change.
        pendingBlockEntities = null;
        unloadingCacheOnlyChunk = null;
        SIM_FORGETS.clear();
        simDrop = Long.MIN_VALUE;
        ClientLevel previous = lastLevel.get();
        if (previous != null) {
            releaseAll(storeOf(previous));
        }
        lastLevel = new WeakReference<>(level);
    }

    public static ChunkCacheStore storeOf(ClientLevel level) {
        if (level == null) {
            return null;
        }
        Object source = level.getChunkSource();
        return source instanceof ChunkCacheHolder holder ? holder.killer560smod$chunkCacheStore() : null;
    }

    /** Cached chunk count for the world the player is in right now (0 when there is no world). */
    public static int cachedCount() {
        ChunkCacheStore store = storeOf(Minecraft.getInstance().level);
        return store == null ? 0 : store.size();
    }

    /** Rough memory estimate for {@link #cachedCount()}, in bytes. */
    public static long estimatedBytes() {
        ChunkCacheStore store = storeOf(Minecraft.getInstance().level);
        return store == null ? 0L : store.estimatedBytes();
    }

    /** "Clear Cache" button. Chunks vanilla still has stay perfectly usable - they are re-cached as they are re-sent. */
    public static void clearCache() {
        releaseAll(storeOf(Minecraft.getInstance().level));
    }

    /** {@code ClientChunkCache.replaceWithPacketData} returned: this object is now the newest copy of that chunk. */
    public static void onChunkReceived(ChunkCacheStore store, int x, int z, LevelChunk chunk) {
        com.killer560.hub.livemap.LiveMapFeature.onChunkArrived(x, z);   // with the cache on or off
        if (!active || store == null || chunk == null) {
            return;
        }
        LevelChunk replaced = store.put(ChunkPos.pack(x, z), chunk);
        if (replaced != null) {
            release(replaced);
        }
        trim(store);
    }

    /**
     * HEAD of {@code ClientLevel.unload}. Marks the chunk so {@code ChunkCacheLevelChunkMixin} leaves its
     * block-entity map alone (nothing is cleared, so nothing has to be put back and no worker thread can observe a
     * half-restored map). The snapshot below is only taken until that mixin has proved it applied.
     */
    public static void beforeUnload(LevelChunk chunk) {
        pendingBlockEntities = null;
        unloadingCacheOnlyChunk = null;
        if (!isCacheOnly(chunk)) {
            return;
        }
        unloadingCacheOnlyChunk = chunk;
        if (blockEntitiesKeptByMixin) {
            return;
        }
        Map<BlockPos, BlockEntity> blockEntities = chunk.getBlockEntities();
        if (!blockEntities.isEmpty()) {
            pendingBlockEntities = new HashMap<>(blockEntities);
        }
    }

    /**
     * RETURN of {@code ClientLevel.unload}. Drops the chunk's block entities out of the level's off-screen render
     * set ({@code LevelRenderer} only prunes that set when an entry reports removed, and cached block entities are
     * deliberately never marked removed - without this a beacon in an evicted chunk would keep drawing its beam),
     * then restores the map by hand if - and only if - the redirect above is not in effect.
     */
    public static void afterUnload(LevelChunk chunk) {
        Map<BlockPos, BlockEntity> snapshot = pendingBlockEntities;
        boolean cacheOnly = chunk != null && unloadingCacheOnlyChunk == chunk;
        pendingBlockEntities = null;
        unloadingCacheOnlyChunk = null;
        if (!cacheOnly) {
            return;
        }
        if (snapshot != null && !blockEntitiesKeptByMixin) {
            // Fallback only: the redirect did not apply, so vanilla really did clear the map. This writes to a map
            // worker threads may be reading, which is exactly why the redirect exists.
            Map<BlockPos, BlockEntity> blockEntities = chunk.getBlockEntities();
            for (Map.Entry<BlockPos, BlockEntity> entry : snapshot.entrySet()) {
                BlockEntity blockEntity = entry.getValue();
                if (blockEntity == null) {
                    continue;
                }
                // Un-remove, but deliberately NOT through setBlockEntity/addAndRegisterBlockEntity: no tickers are
                // registered for a cached chunk, so nothing in an evicted chunk ticks.
                blockEntity.clearRemoved();
                blockEntities.put(entry.getKey(), blockEntity);
            }
        }
        dropFromOffScreenRendering(chunk);
    }

    /** Un-registers a cached chunk's block entities from {@code ClientLevel.globallyRenderedBlockEntities}. */
    private static void dropFromOffScreenRendering(LevelChunk chunk) {
        if (!(chunk.getLevel() instanceof ClientLevel clientLevel)) {
            return;
        }
        try {
            Set<BlockEntity> offScreen = clientLevel.getGloballyRenderedBlockEntities();
            if (offScreen.isEmpty()) {
                return;
            }
            for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
                offScreen.remove(blockEntity);
            }
        } catch (RuntimeException ignored) {
            // Cosmetic bookkeeping; never let it break an unload.
        }
    }

    /** Vanilla-only lookup (renderer paths, collision, {@code ChunkSource.hasChunk}), bypassing the cache fallback. */
    public static ChunkAccess vanillaGetChunk(Level level, int x, int z, ChunkStatus status, boolean load) {
        if (!active || !(level instanceof ClientLevel)) {
            return level.getChunk(x, z, status, load);
        }
        boolean previous = setBypass(true);
        try {
            return level.getChunk(x, z, status, load);
        } finally {
            setBypass(previous);
        }
    }

    /** Sets this thread's bypass flag (plain field on the client thread, ThreadLocal elsewhere); returns the old value. */
    private static boolean setBypass(boolean value) {
        if (Thread.currentThread() == clientThread) {
            boolean previous = clientBypass;
            clientBypass = value;
            return previous;
        }
        boolean[] flag = BYPASS.get();
        boolean previous = flag[0];
        flag[0] = value;
        return previous;
    }

    /** Vanilla-only lookup for {@code ChunkSource.hasChunk} - see {@code ChunkCacheChunkSourceMixin}. */
    public static ChunkAccess vanillaGetChunk(ChunkSource source, int x, int z, ChunkStatus status, boolean load) {
        if (!active || !(source instanceof net.minecraft.client.multiplayer.ClientChunkCache)) {
            return source.getChunk(x, z, status, load);
        }
        boolean previous = setBypass(true);
        try {
            return source.getChunk(x, z, status, load);
        } finally {
            setBypass(previous);
        }
    }

    /**
     * The mod's explicit "cached reads allowed" loaded-ness question, for feature code that deliberately wants the
     * rooms it has already visited to keep counting as readable (the Interactive Map and its scanners, the room
     * database, the dungeon trackers). Vanilla's {@code Level.isLoaded} is left alone by this feature - see
     * {@code ChunkCacheChunkSourceMixin} - so this is the only way to see cached chunks as "loaded".
     */
    public static boolean isLoadedOrCached(Level level, BlockPos pos) {
        if (level == null || pos == null) {
            return false;
        }
        if (level.isLoaded(pos)) {
            return true;
        }
        if (!active || level.isOutsideBuildHeight(pos) || !(level instanceof ClientLevel clientLevel)) {
            return false;
        }
        ChunkCacheStore store = storeOf(clientLevel);
        return store != null
                && store.get(ChunkPos.pack(SectionPos.blockToSectionCoord(pos.getX()),
                                           SectionPos.blockToSectionCoord(pos.getZ()))) != null;
    }

    /**
     * @return true when this chunk is one the cache is keeping alive and vanilla itself has already let go of it.
     *         Cache-only chunks register nothing with the level (no tickers, no off-screen rendering) - see
     *         {@code ChunkCacheLevelChunkMixin}.
     */
    public static boolean isCacheOnly(LevelChunk chunk) {
        if (!active || chunk == null || !(chunk.getLevel() instanceof ClientLevel clientLevel)) {
            return false;
        }
        ChunkCacheStore store = storeOf(clientLevel);
        if (store == null) {
            return false;
        }
        ChunkPos pos = chunk.getPos();
        // Cheap identity check first: only the exact object this cache owns can be cache-only, and the store lookup
        // deliberately does not touch LRU order.
        return store.holds(ChunkPos.pack(pos.x(), pos.z()), chunk) && !isLive(chunk);
    }

    /**
     * {@code LevelChunk.clearAllBlockEntities} asking whether to skip the block-entity half of its work. True only
     * for the chunk {@code ClientLevel.unload} is currently evicting into this cache, on the client thread.
     *
     * @param clearHalf true from the {@code blockEntities.clear()} redirect, false from the {@code setRemoved} one.
     *                  The snapshot fallback is only retired once BOTH have proved they apply: if only one of the
     *                  pair ever matched, vanilla still either empties the map or marks everything removed, and the
     *                  restore in {@link #afterUnload} (which re-puts and un-removes) is what repairs either case.
     */
    public static boolean keepsBlockEntities(LevelChunk chunk, boolean clearHalf) {
        if (chunk == null || unloadingCacheOnlyChunk != chunk) {
            return false;
        }
        if (clearHalf) {
            mapClearRedirected = true;
        } else {
            setRemovedRedirected = true;
        }
        blockEntitiesKeptByMixin = mapClearRedirected && setRemovedRedirected;
        return true;
    }

    /** Vanilla-only lookup (renderer paths), bypassing the cache fallback. */
    public static LevelChunk vanillaGetChunk(Level level, int x, int z) {
        if (!active || !(level instanceof ClientLevel)) {
            return level.getChunk(x, z);
        }
        boolean previous = setBypass(true);
        try {
            return level.getChunk(x, z);
        } finally {
            setBypass(previous);
        }
    }

    /** @return whether vanilla itself still holds this chunk (as opposed to it only existing in the cache). */
    public static boolean isLive(LevelChunk chunk) {
        if (chunk == null) {
            return false;
        }
        Level level = chunk.getLevel();
        if (!(level instanceof ClientLevel clientLevel)) {
            return false;
        }
        ChunkPos pos = chunk.getPos();
        return vanillaGetChunk(clientLevel, pos.x(), pos.z(), ChunkStatus.FULL, false) == chunk;
    }

    private static void trim(ChunkCacheStore store) {
        for (LevelChunk evicted : store.trim(maxChunks)) {
            release(evicted);
        }
    }

    private static void releaseAll(ChunkCacheStore store) {
        if (store == null || store.isEmpty()) {
            return;
        }
        for (LevelChunk chunk : store.clear()) {
            release(chunk);
        }
    }

    /** Lets go of a chunk this cache was the last owner of, including any block-entity ticker created while cached. */
    private static void release(LevelChunk chunk) {
        if (chunk == null || isLive(chunk)) {
            return;
        }
        try {
            chunk.clearAllBlockEntities();
        } catch (RuntimeException ignored) {
            // Releasing memory must never take the client down with it.
        }
    }
}
