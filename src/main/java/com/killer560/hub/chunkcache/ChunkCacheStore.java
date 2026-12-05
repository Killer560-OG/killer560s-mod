package com.killer560.hub.chunkcache;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.List;

/**
 * One world's chunk cache: every chunk the server sends, by packed {@link net.minecraft.world.level.ChunkPos} key, so it
 * stays reachable once vanilla's ring drops it. The entry is always the newest chunk object sent, so a live chunk is
 * never shadowed by a stale copy.
 * <p>
 * One store belongs to one {@code ClientChunkCache} (see {@link ChunkCacheHolder}), hence one {@code ClientLevel}, so
 * nothing leaks across worlds; the manager also clears the outgoing store.
 * <p>
 * Access-ordered LRU: {@link #get} moves the entry to the end, {@link #trim} evicts from the front. Every method is
 * synchronized because {@code getChunk} is callable off the client thread (the pathfinder raycasts from worker threads).
 */
public final class ChunkCacheStore {

    /** Rough per-chunk overhead (heightmaps, biome container, block-entity map, object headers). */
    private static final int BASE_BYTES = 3072;
    /** Rough cost of one non-empty 16x16x16 section (paletted block states at 4-8 bits per block). */
    private static final int SECTION_BYTES = 3072;

    private record Entry(LevelChunk chunk, int bytes) {
    }

    private final Long2ObjectLinkedOpenHashMap<Entry> entries = new Long2ObjectLinkedOpenHashMap<>();
    private long estimatedBytes;

    /** @return the cached chunk for this packed chunk position, marking it as most-recently-used. */
    public synchronized LevelChunk get(long key) {
        Entry entry = entries.getAndMoveToLast(key);
        return entry == null ? null : entry.chunk();
    }

    /** @return true when this exact chunk object is the one cached for that position. Does not touch LRU order, so
     *  it is safe to ask on bookkeeping paths (ticker registration, unload) without promoting the entry. */
    public synchronized boolean holds(long key, LevelChunk chunk) {
        Entry entry = entries.get(key);
        return entry != null && entry.chunk() == chunk;
    }

    /** Stores (or replaces) the chunk for a position. @return the chunk that was stored there before, if different. */
    public synchronized LevelChunk put(long key, LevelChunk chunk) {
        int bytes = estimateBytes(chunk);
        Entry previous = entries.putAndMoveToLast(key, new Entry(chunk, bytes));
        estimatedBytes += bytes;
        if (previous == null) {
            return null;
        }
        estimatedBytes -= previous.bytes();
        return previous.chunk() == chunk ? null : previous.chunk();
    }

    /** Lets go of one position. @return the chunk that was cached there, or null. */
    public synchronized LevelChunk remove(long key) {
        Entry entry = entries.remove(key);
        if (entry == null) {
            return null;
        }
        estimatedBytes -= entry.bytes();
        return entry.chunk();
    }

    /** Evicts least-recently-used chunks until at most {@code max} remain. @return the evicted chunks. */
    public synchronized List<LevelChunk> trim(int max) {
        if (entries.size() <= max) {
            return List.of();
        }
        List<LevelChunk> evicted = new ArrayList<>(entries.size() - max);
        while (entries.size() > max) {
            Entry entry = entries.removeFirst();
            estimatedBytes -= entry.bytes();
            evicted.add(entry.chunk());
        }
        return evicted;
    }

    /** Drops everything. @return the chunks that were cached, so the caller can release their block entities. */
    public synchronized List<LevelChunk> clear() {
        if (entries.isEmpty()) {
            return List.of();
        }
        List<LevelChunk> all = new ArrayList<>(entries.size());
        for (Entry entry : entries.values()) {
            all.add(entry.chunk());
        }
        entries.clear();
        estimatedBytes = 0L;
        return all;
    }

    /** Copies every cached chunk into {@code out} by packed position (world export). Does not touch LRU order. */
    public synchronized void snapshotInto(java.util.Map<Long, LevelChunk> out) {
        for (it.unimi.dsi.fastutil.longs.Long2ObjectMap.Entry<Entry> e : entries.long2ObjectEntrySet()) {
            out.put(e.getLongKey(), e.getValue().chunk());
        }
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Deliberately rough (see the constants above) - it's a "how much RAM is this costing me" readout, not a measure. */
    public synchronized long estimatedBytes() {
        return estimatedBytes;
    }

    private static int estimateBytes(LevelChunk chunk) {
        int bytes = BASE_BYTES;
        try {
            LevelChunkSection[] sections = chunk.getSections();
            for (LevelChunkSection section : sections) {
                if (section != null && !section.hasOnlyAir()) {
                    bytes += SECTION_BYTES;
                }
            }
        } catch (RuntimeException ignored) {
            // A chunk mid-replace can throw here; the estimate is cosmetic.
        }
        return bytes;
    }
}
