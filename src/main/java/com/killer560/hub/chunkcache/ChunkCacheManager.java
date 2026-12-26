package com.killer560.hub.chunkcache;

import com.killer560.hub.util.FeatureGuard;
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
 * Chunk Cache: keeps every chunk this client has loaded reachable in memory for the world session, so features that read
 * the world (Interactive Map, pathfinder, secret waypoints, solvers) keep seeing blocks in rooms already visited.
 * <p>
 * Vanilla's {@code ClientChunkCache} refuses anything outside a fixed ring around the view center, so every chunk the
 * server sends is also recorded in the world's {@link ChunkCacheStore}, and {@code getChunk} falls back to it where
 * vanilla would answer "not loaded". A chunk still live in vanilla's ring is never shadowed by a stale copy.
 * <p>
 * Block entities survive eviction by skipping the two block-entity calls in {@code LevelChunk.clearAllBlockEntities}
 * ({@code ChunkCacheLevelChunkMixin}), so a worker thread never sees a half-restored map; a cache-only chunk registers
 * no ticker or off-screen renderer entry.
 * <p>
 * Content reads (block states, block entities, heightmaps) see cached chunks; vanilla's decisions ({@code hasChunk},
 * {@code isLoaded}, collision) and the renderer (cached chunks have no light) are routed back to a vanilla-only lookup.
 * Mod code that wants "loaded, or cached" asks {@link #isLoadedOrCached}. A cached chunk is a snapshot from when it was
 * last sent. {@code ClientLevel.globallyRenderedBlockEntities} is cleaned by hand on unload.
 */
public final class ChunkCacheManager {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-chunkcache");
    private static boolean warnedNoStore;

    /** Set while a renderer lookup is running, so the {@code getChunk} fallback stays out of its way. */
    private static final ThreadLocal<boolean[]> BYPASS = ThreadLocal.withInitial(() -> new boolean[1]);
    /**
     * The client thread, and its own copy of the bypass flag: a plain field there does what the ThreadLocal does without
     * the map lookup. Set once in {@link #register}; any other thread takes the ThreadLocal.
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
        // Fabric fires DISCONNECT on the NETTY thread while the render thread walks every chunk's block-entity map in
        // clearLevel; releasing chunks here would empty a map under that walk. So hand the release to the render thread,
        // as a flag its tick drains and also a client.execute task (Minecraft.disconnect's dropAllTasks() can discard the
        // task); first one wins.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            PENDING_RELEASE.set(handler);
            client.execute(() -> drainRelease(client));
        });
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("ChunkCacheManager.drainRelease", ChunkCacheManager::drainRelease));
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
     * over them, so what either would keep is the old floor. Any thread; at most one floor grid of entries, emptied as
     * the forgets arrive and on a world change.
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
     * go even while the view center is far away (else the old floor would come back as loaded).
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

    /** The Live Map's "Keep Chunks Loaded" (set by legacy): as saved, and as in force. */
    public static java.util.function.BooleanSupplier mapKeepsChunksRaw = () -> false;
    public static java.util.function.BooleanSupplier mapKeepsChunks = () -> false;

    private static boolean keepChunksLoadedRaw() {
        return mapKeepsChunksRaw.getAsBoolean();
    }

    private static void onClientTick(Minecraft client) {
        ChunkCacheConfig cfg = ChunkCacheConfig.getInstance();
        // The Live Map's "Keep Chunks Loaded" also turns this cache on: canceling forget packets alone does not survive
        // the view center moving.
        active = cfg.isEnabled() || mapKeepsChunks.getAsBoolean();
        maxChunks = cfg.getMaxChunks();

        ClientLevel level = client.level;
        if (level != lastLevel.get()) {
            onLevelChanged(level);
            return;
        }
        if (level == null) {
            // Title screen / between worlds: a missing store here says nothing about the mixin.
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
            // Turned off in the GUI: hand the memory back. A "Skyblock Only" flicker never throws away what is cached.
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
     * HEAD of {@code ClientLevel.unload}. Marks the chunk so {@code ChunkCacheLevelChunkMixin} leaves its block-entity map
     * alone. The snapshot below is only taken until that mixin has proved it applied.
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
     * set ({@code LevelRenderer} only prunes entries that report removed, which cached block entities never do), then
     * restores the map by hand only if the redirect above is not in effect.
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
     * The mod's explicit "cached reads allowed" loaded-ness question, for feature code that wants visited rooms to keep
     * counting as readable. Vanilla's {@code Level.isLoaded} is left alone (see {@code ChunkCacheChunkSourceMixin}).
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
     *                  The snapshot fallback is only retired once BOTH have proved they apply.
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
