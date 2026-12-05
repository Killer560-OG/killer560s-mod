package com.killer560.hub.storagesearch;

import com.killer560.hub.chunkcache.ChunkCacheManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds chest blocks around the player, including ones far away. Vanilla's chunk cache answers only inside its view
 * ring; with {@link ChunkCacheManager} on, {@code getChunk(..., FULL, false)} falls back to the cached chunk, so a
 * chest stays discoverable for the world session. With it off only the vanilla ring is searched.
 * <p>
 * On demand only: runs when the search index is built, at most once per {@link #CACHE_MS}, never per frame.
 */
public final class IslandChestScanner {

    /** How long one scan's result is reused before the next one is allowed to run. */
    private static final long CACHE_MS = 10_000L;

    private static long lastScanAt = 0L;
    private static int lastRadius = -1;
    private static ClientLevel lastLevel = null;
    private static List<BlockPos> lastResult = List.of();

    private IslandChestScanner() {
    }

    /** True when the Chunk Cache is on, i.e. when chests outside vanilla's own chunk ring are discoverable. */
    public static boolean chunkCacheActive() { return ChunkCacheManager.isActive(); }

    /** Every chest/barrel/shulker position within {@code radiusChunks} chunks of the player that is still readable. Memoized. */
    public static List<BlockPos> scan(int radiusChunks) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        if (level == null || client.player == null) {
            lastResult = List.of();
            return lastResult;
        }
        long now = System.currentTimeMillis();
        if (level == lastLevel && radiusChunks == lastRadius && now - lastScanAt < CACHE_MS) return lastResult;
        List<BlockPos> found = new ArrayList<>();
        BlockPos playerPos = client.player.blockPosition();
        int centerX = playerPos.getX() >> 4;
        int centerZ = playerPos.getZ() >> 4;
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                LevelChunk chunk = readableChunk(level, centerX + dx, centerZ + dz);
                if (chunk == null) continue;
                for (var entry : chunk.getBlockEntities().entrySet()) {
                    if (isChestLike(entry.getValue())) {
                        found.add(entry.getKey().immutable());
                    }
                }
            }
        }
        lastLevel = level;
        lastRadius = radiusChunks;
        lastScanAt = now;
        lastResult = found;
        return found;
    }

    /** Keys of remembered chests provably gone: the chunk is readable and holds no chest-like block entity there. Unreadable chunks are left alone. */
    public static List<String> scanForMissing(List<IslandChestCache.ChestEntry> entries) {
        Minecraft client = Minecraft.getInstance();
        ClientLevel level = client.level;
        List<String> missing = new ArrayList<>();
        if (level == null || entries.isEmpty()) return missing;
        for (IslandChestCache.ChestEntry entry : entries) {
            BlockPos pos = entry.pos();
            LevelChunk chunk = readableChunk(level, pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) continue;
            if (!isChestLike(chunk.getBlockEntities().get(pos))) {
                missing.add(entry.key());
            }
        }
        return missing;
    }

    /** Positions from {@link #scan} that no remembered chest covers - "N nearby chests you've never opened". */
    public static int countUnopened(List<BlockPos> scanned, List<IslandChestCache.ChestEntry> remembered) {
        if (scanned.isEmpty()) return 0;
        Set<BlockPos> known = new HashSet<>();
        for (IslandChestCache.ChestEntry entry : remembered) {
            known.add(entry.pos());
        }
        int count = 0;
        for (BlockPos pos : scanned) {
            if (!known.contains(pos)) {
                count++;
            }
        }
        return count;
    }

    /** A double chest has one block entity per half, matching how contents are captured (keyed on the half clicked). */
    public static boolean isChestLike(BlockEntity blockEntity) {
        return blockEntity instanceof ChestBlockEntity
                || blockEntity instanceof BarrelBlockEntity
                || blockEntity instanceof ShulkerBoxBlockEntity;
    }

    private static LevelChunk readableChunk(ClientLevel level, int chunkX, int chunkZ) {
        try {
            ChunkAccess chunk = level.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false);
            return chunk instanceof LevelChunk levelChunk ? levelChunk : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
