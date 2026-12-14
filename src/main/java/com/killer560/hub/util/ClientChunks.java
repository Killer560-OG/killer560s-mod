package com.killer560.hub.util;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * "Does the client actually have this chunk?" - the one place the mod asks it.
 *
 * <p>{@code ClientLevel.hasChunk(x, z)} is hard-wired to {@code true}, and so is everything built on it
 * ({@code LevelReader.hasChunkAt}). A chunk the client does not have reads as the shared empty chunk (all air), so a
 * scanner gated on it reads a missing chunk as "no door / no secret / no wall". {@code Level.isLoaded(BlockPos)} is NOT
 * affected: it asks the chunk source.
 *
 * <p>This asks the chunk source for the FULL chunk without loading it (one ring-buffer index on
 * {@code ClientChunkCache}, plus one hash lookup with the Chunk Cache on). "Loaded" means "a block read here returns
 * real blocks": a live chunk, or one the Chunk Cache still holds. One call per CHUNK, never per block. On a server
 * level it is that level's own {@code hasChunk}, which is real there.
 */
public final class ClientChunks {

    private ClientChunks() {
    }

    /** Whether chunk ({@code cx}, {@code cz}) has real blocks to read (chunk coordinates). */
    public static boolean isLoaded(Level level, int cx, int cz) {
        if (level == null) return false;
        if (level instanceof ClientLevel client) return client.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false) != null;
        return level.hasChunk(cx, cz);
    }

    /**
     * Whether the server is sending this chunk NOW: vanilla's own answer ({@code ChunkSource.hasChunk}, which the
     * Chunk Cache routes past its store), so a chunk only the cache still holds is not live. For code that must not
     * read a snapshot that may be stale (the room capture).
     */
    public static boolean isLive(Level level, int cx, int cz) { return level != null && level.getChunkSource().hasChunk(cx, cz); }

    /** {@link #isLoaded(Level, int, int)} for the chunk holding block column ({@code x}, {@code z}). */
    public static boolean isLoadedAt(Level level, int x, int z) { return isLoaded(level, x >> 4, z >> 4); }

    /** Whether every chunk under the block box {@code [minX..maxX] x [minZ..maxZ]} has real blocks to read. */
    public static boolean allLoaded(Level level, int minX, int minZ, int maxX, int maxZ) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (!isLoaded(level, cx, cz)) return false;
            }
        }
        return true;
    }

    /** Rebuilds the mesh of every section within render distance (client thread; a setting that changes how blocks are drawn). */
    public static void remeshView(net.minecraft.client.Minecraft client) {
        ClientLevel level = client.level;
        if (level == null || client.player == null) return;
        int r = client.options.getEffectiveRenderDistance() + 1;
        int cx = client.player.blockPosition().getX() >> 4;
        int cz = client.player.blockPosition().getZ() >> 4;
        level.setSectionRangeDirty(cx - r, level.getMinSectionY(), cz - r, cx + r, level.getMaxSectionY(), cz + r);
    }
}
