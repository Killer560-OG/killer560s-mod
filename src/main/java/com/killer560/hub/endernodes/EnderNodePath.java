package com.killer560.hub.endernodes;

import com.killer560.hub.util.ClientChunks;
import it.unimi.dsi.fastutil.longs.LongHeapPriorityQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ender Nodes' Path Line (cheat build, endernode-path-1128): a walkable way from the player to the nearest found node,
 * drawn on the ground. Drawing only: nothing here moves the player.
 * <p>
 * A search starts on the client thread with a snapshot of the blocks in the box around the player and the node (one byte
 * a block; sections whose palette is only air are skipped whole), then runs A* over that snapshot on its own thread and
 * hands the line back for the next tick: the world is never read off the client thread. A cell is a place to stand (feet
 * and head free, a block under the feet); moves are the eight walking neighbors (no cutting corners), a step up of one
 * block and a drop of up to {@link #MAX_DROP}. The way ends beside, on or under the node. Everything is bounded: the box
 * ({@link #MAX_SPAN} x {@link #MAX_SPAN_Y}), the expansions, one search in flight, and a search at most every
 * {@link #MIN_GAP} ticks. A new search runs when the nearest node changes, when the player has moved {@link #MOVED} blocks
 * from where the line starts, when a block on the line changed (checked once a second), and every {@link #RETRY} ticks
 * while no way was found.
 */
final class EnderNodePath {

    static final int MARGIN = 6, MARGIN_Y = 6, MAX_SPAN = 64, MAX_SPAN_Y = 40, MAX_DROP = 3, MAX_EXPANSIONS = 20_000;
    private static final int MIN_GAP = 10, CHECK = 20, RETRY = 100, AIM = 5;
    private static final double MOVED = 3;
    private static final byte FREE = 0, SOLID = 1, HAZARD = 2;
    private static final Vec3[] NONE = new Vec3[0];
    private static final long[] NO_CELLS = new long[0];

    /** A finished search, from the worker. */
    private record Done(int id, Vec3[] points, long[] cells) {
    }

    private static ExecutorService worker;
    private static volatile Done done;
    /** Client thread only from here. */
    static Vec3[] path = NONE;
    private static long[] cells = NO_CELLS;
    private static final BlockPos.MutableBlockPos CURSOR = new BlockPos.MutableBlockPos();
    private static boolean busy, aimed;
    private static int jobId;
    private static long target, lastSearch = Long.MIN_VALUE / 2;
    private static double fromX, fromY, fromZ;
    static int searches, frames;

    private EnderNodePath() {
    }

    /** Each tick while Path Line is on in The End; {@code boxes} are the found nodes' boxes. */
    static void tick(Minecraft mc, long now, AABB[] boxes, boolean changed) {
        Done d = done;
        if (d != null) {
            done = null;
            busy = false;
            if (d.id == jobId) {
                path = d.points;
                cells = d.cells;
            }
        }
        if (boxes.length == 0) {
            drop();
            return;
        }
        boolean need = false;
        if (!aimed || changed || now % AIM == 0) {
            long nearest = nearest(mc, boxes);
            if (!aimed || nearest != target) {
                aimed = true;
                target = nearest;
                path = NONE;
                cells = NO_CELLS;
                jobId++; // a search for the old node is not this one's line
                need = true;
            }
        }
        boolean moved = mc.player.distanceToSqr(fromX, fromY, fromZ) > MOVED * MOVED;
        if (path.length > 0) {
            need |= moved || now % CHECK == 0 && !stillWalkable(mc.level);
        } else {
            need |= moved || now - lastSearch >= RETRY;
        }
        if (need && !busy && now - lastSearch >= MIN_GAP) {
            start(mc, now);
        }
    }

    /** Path Line off, no node, leaving The End: nothing drawn, a search in flight is dropped. */
    static void drop() {
        if (aimed || path.length > 0) {
            aimed = false;
            path = NONE;
            cells = NO_CELLS;
            jobId++;
            lastSearch = Long.MIN_VALUE / 2;
        }
    }

    private static long nearest(Minecraft mc, AABB[] boxes) {
        AABB best = boxes[0];
        double bestD = Double.MAX_VALUE;
        for (AABB b : boxes) {
            double d = mc.player.distanceToSqr(b.minX + 0.502, b.minY + 0.502, b.minZ + 0.502);
            if (d < bestD) {
                bestD = d;
                best = b;
            }
        }
        return BlockPos.asLong((int) Math.floor(best.minX + 0.5), (int) Math.floor(best.minY + 0.5), (int) Math.floor(best.minZ + 0.5));
    }

    /** True while every cell of the line is still a place to stand (a block placed on it or dug from under it is not). */
    private static boolean stillWalkable(ClientLevel level) {
        for (long c : cells) {
            int x = BlockPos.getX(c), y = BlockPos.getY(c), z = BlockPos.getZ(c);
            if (!ClientChunks.isLoadedAt(level, x, z)) {
                continue;
            }
            if (kind(level, level.getBlockState(CURSOR.set(x, y, z))) != FREE
                    || kind(level, level.getBlockState(CURSOR.set(x, y + 1, z))) != FREE
                    || kind(level, level.getBlockState(CURSOR.set(x, y - 1, z))) != SOLID) {
                return false;
            }
        }
        return true;
    }

    /** {@code CURSOR} is at the block. */
    private static byte kind(ClientLevel level, BlockState state) {
        if (state.isAir()) {
            return FREE;
        }
        if (state.getFluidState().is(FluidTags.LAVA)) {
            return HAZARD;
        }
        return state.getCollisionShape(level, CURSOR).isEmpty() ? FREE : SOLID;
    }

    /** Snapshots the box (client thread) and hands the search to the worker. */
    private static void start(Minecraft mc, long now) {
        lastSearch = now;
        fromX = mc.player.getX();
        fromY = mc.player.getY();
        fromZ = mc.player.getZ();
        int px = mc.player.getBlockX(), py = (int) Math.floor(fromY + 0.01), pz = mc.player.getBlockZ();
        int nx = BlockPos.getX(target), ny = BlockPos.getY(target), nz = BlockPos.getZ(target);
        int minX = Math.min(px, nx) - MARGIN, minY = Math.min(py, ny) - MARGIN_Y, minZ = Math.min(pz, nz) - MARGIN;
        int sx = Math.abs(px - nx) + 1 + 2 * MARGIN, sy = Math.abs(py - ny) + 1 + 2 * MARGIN_Y, sz = Math.abs(pz - nz) + 1 + 2 * MARGIN;
        if (sx > MAX_SPAN || sz > MAX_SPAN || sy > MAX_SPAN_Y) {
            path = NONE; // too far for a line; tried again as he gets closer
            cells = NO_CELLS;
            return;
        }
        ClientLevel level = mc.level;
        byte[] grid = new byte[sx * sy * sz];
        int maxX = minX + sx - 1, maxY = minY + sy - 1, maxZ = minZ + sz - 1;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                if (!ClientChunks.isLoaded(level, cx, cz)) {
                    continue; // reads as air with nothing to stand on: no line through it
                }
                LevelChunk chunk = level.getChunk(cx, cz);
                LevelChunkSection[] sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    LevelChunkSection section = sections[i];
                    int base = level.getSectionYFromSectionIndex(i) << 4;
                    if (section == null || base > maxY || base + 15 < minY || section.hasOnlyAir()) {
                        continue;
                    }
                    int x0 = Math.max(minX, cx << 4), x1 = Math.min(maxX, (cx << 4) + 15);
                    int z0 = Math.max(minZ, cz << 4), z1 = Math.min(maxZ, (cz << 4) + 15);
                    for (int y = Math.max(minY, base); y <= Math.min(maxY, base + 15); y++) {
                        for (int z = z0; z <= z1; z++) {
                            for (int x = x0; x <= x1; x++) {
                                BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
                                if (!state.isAir()) {
                                    CURSOR.set(x, y, z);
                                    grid[((y - minY) * sz + (z - minZ)) * sx + (x - minX)] = kind(level, state);
                                }
                            }
                        }
                    }
                }
            }
        }
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "killer560smod-endernode-path");
                t.setDaemon(true);
                return t;
            });
        }
        busy = true;
        searches++;
        int id = jobId;
        worker.execute(() -> {
            Done out;
            try {
                out = search(id, grid, sx, sy, sz, minX, minY, minZ, px - minX, py - minY, pz - minZ, nx - minX, ny - minY, nz - minZ);
            } catch (RuntimeException e) {
                out = new Done(id, NONE, NO_CELLS);
            }
            done = out;
        });
    }

    private static boolean stand(byte[] g, int sx, int sy, int sz, int x, int y, int z) {
        if (x < 0 || z < 0 || x >= sx || z >= sz || y < 1 || y + 1 >= sy) {
            return false;
        }
        int i = (y * sz + z) * sx + x, layer = sx * sz;
        return g[i] == FREE && g[i + layer] == FREE && g[i - layer] == SOLID;
    }

    /** Feet and head free at the cell (a place to pass through, with or without a floor). */
    private static boolean open(byte[] g, int sx, int sy, int sz, int x, int y, int z) {
        if (x < 0 || z < 0 || x >= sx || z >= sz || y < 0 || y + 1 >= sy) {
            return false;
        }
        int i = (y * sz + z) * sx + x;
        return g[i] == FREE && g[i + sx * sz] == FREE;
    }

    /** A* over the snapshot (worker thread; touches nothing but its arguments). Coordinates are grid-local. */
    private static Done search(int id, byte[] g, int sx, int sy, int sz, int minX, int minY, int minZ,
                               int px, int py, int pz, int nx, int ny, int nz) {
        int layer = sx * sz;
        int start = -1;
        // the player's own cell; in a jump or on an edge, the nearest cell under or beside him
        for (int down = 0; down <= 4 && start < 0; down++) {
            for (int k = 0; k < 9 && start < 0; k++) {
                int x = px + (k == 0 ? 0 : DX[k - 1]), z = pz + (k == 0 ? 0 : DZ[k - 1]);
                if (stand(g, sx, sy, sz, x, py - down, z)) {
                    start = ((py - down) * sz + z) * sx + x;
                }
            }
        }
        if (start < 0) {
            return new Done(id, NONE, NO_CELLS);
        }
        float[] cost = new float[g.length];
        Arrays.fill(cost, Float.MAX_VALUE);
        int[] parent = new int[g.length];
        LongHeapPriorityQueue open = new LongHeapPriorityQueue();
        cost[start] = 0;
        parent[start] = -1;
        open.enqueue(start);
        int end = -1;
        for (int n = 0; n < MAX_EXPANSIONS && !open.isEmpty(); n++) {
            long top = open.dequeueLong();
            int at = (int) top;
            int x = at % sx, z = at / sx % sz, y = at / layer;
            float here = cost[at];
            if (Float.intBitsToFloat((int) (top >>> 32)) > here + heuristic(x, y, z, nx, ny, nz) + 0.001f) {
                continue; // an older, worse entry of this cell
            }
            if (Math.abs(x - nx) <= 1 && Math.abs(z - nz) <= 1 && y - ny >= -3 && y - ny <= 1) {
                end = at;
                break;
            }
            for (int k = 0; k < 8; k++) {
                int tx = x + DX[k], tz = z + DZ[k];
                boolean diagonal = DX[k] != 0 && DZ[k] != 0;
                if (diagonal && (!open(g, sx, sy, sz, x + DX[k], y, z) || !open(g, sx, sy, sz, x, y, z + DZ[k]))) {
                    continue;
                }
                float step = diagonal ? 1.414f : 1f;
                int ty = Integer.MIN_VALUE;
                if (stand(g, sx, sy, sz, tx, y, tz)) {
                    ty = y;
                } else if (!diagonal && y + 2 < sy && g[at + 2 * layer] == FREE && stand(g, sx, sy, sz, tx, y + 1, tz)) {
                    ty = y + 1;
                    step += 0.5f;
                } else if (open(g, sx, sy, sz, tx, y, tz)) {
                    for (int drop = 1; drop <= MAX_DROP; drop++) {
                        if (stand(g, sx, sy, sz, tx, y - drop, tz)) {
                            ty = y - drop;
                            step += 0.5f * drop;
                            break;
                        }
                        if (!open(g, sx, sy, sz, tx, y - drop, tz)) {
                            break;
                        }
                    }
                }
                if (ty == Integer.MIN_VALUE) {
                    continue;
                }
                int to = (ty * sz + tz) * sx + tx;
                float c = here + step;
                if (c < cost[to]) {
                    cost[to] = c;
                    parent[to] = at;
                    open.enqueue((long) Float.floatToIntBits(c + heuristic(tx, ty, tz, nx, ny, nz)) << 32 | to);
                }
            }
        }
        if (end < 0) {
            return new Done(id, NONE, NO_CELLS);
        }
        int count = 0;
        for (int i = end; i >= 0; i = parent[i]) {
            count++;
        }
        long[] cells = new long[count];
        for (int i = end, k = count - 1; i >= 0; i = parent[i], k--) {
            cells[k] = BlockPos.asLong(i % sx + minX, i / layer + minY, i / sx % sz + minZ);
        }
        // corners only: a straight run is one segment
        Vec3[] pts = new Vec3[count];
        int used = 0;
        for (int k = 0; k < count; k++) {
            if (k > 0 && k < count - 1 && straight(cells[k - 1], cells[k], cells[k + 1])) {
                continue;
            }
            pts[used++] = new Vec3(BlockPos.getX(cells[k]) + 0.5, BlockPos.getY(cells[k]) + 0.05, BlockPos.getZ(cells[k]) + 0.5);
        }
        return new Done(id, Arrays.copyOf(pts, used), cells);
    }

    private static boolean straight(long a, long b, long c) {
        return BlockPos.getX(b) - BlockPos.getX(a) == BlockPos.getX(c) - BlockPos.getX(b)
                && BlockPos.getY(b) - BlockPos.getY(a) == BlockPos.getY(c) - BlockPos.getY(b)
                && BlockPos.getZ(b) - BlockPos.getZ(a) == BlockPos.getZ(c) - BlockPos.getZ(b);
    }

    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};

    private static float heuristic(int x, int y, int z, int nx, int ny, int nz) {
        int dx = x - nx, dy = y - ny, dz = z - nz;
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
