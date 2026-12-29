package com.killer560.hub.roomsim;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.level.ServerLevel;

import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;
import com.killer560.hub.util.ModLog;

/**
 * Places the sim's rooms a slice at a time: one synchronous loop over a map's millions of blocks would stop the
 * integrated server ticking and freeze the game. Each server tick takes a fixed slice of BLOCKS (not rooms, which vary
 * ninefold in size) and returns, so the loading screen keeps animating.
 */
public final class SimBuildQueue {

    private static final Logger LOGGER = ModLog.get("killer560smod-roomsim");

    /** Blocks placed per server tick: well inside the 50 ms budget, large enough that a floor lands in a few seconds. */
    private static final int BLOCKS_PER_TICK = 150_000;

    /** A piece of world-writing that can be done a slice at a time. */
    public interface Job {

        /** Does up to {@code budget} blocks and returns how many were written. */
        int step(int budget);

        boolean isDone();

        /** Total positions this job will visit, and how many it has visited (visited, not written: that is what takes the time, so the progress bar is even). */
        long totalWork();

        long doneWork();

        /** What the loading screen says while this job runs; also the key its time is logged under. */
        default String stage() { return "Building"; }
    }

    /** A {@link Job} that counts positions visited against a total fixed when it is built. */
    public abstract static class CountedJob implements Job {

        protected boolean done;
        protected long visited;
        protected long total;

        @Override
        public boolean isDone() { return done; }

        @Override
        public long totalWork() { return total; }

        @Override
        public long doneWork() { return visited; }
    }

    private static final Deque<Job> JOBS = new ArrayDeque<>();

    /** Chunks this build has touched: which chunks the build's end relights (writes no longer send, see {@code RoomPlacer.PLACE_FLAGS}) and what the NEXT build must clear instead of wiping the whole grid. */
    private static final Set<Long> touchedChunks = new HashSet<>();

    /** Records a written position's chunk; called per block. */
    static void touched(int x, int z) {
        long key = (((long) (x >> 4)) << 32) ^ ((z >> 4) & 0xffffffffL);
        // A paste walks z fastest, so nearly every call repeats the last chunk: skip it (no boxed Long per block). Safe across a clear(): an emptied set always takes the add.
        if (key == lastTouched && !touchedChunks.isEmpty()) return;
        lastTouched = key;
        touchedChunks.add(key);
    }

    private static long lastTouched = Long.MIN_VALUE;

    /**
     * The region those chunks cover, or null when nothing has been built yet: the UNION of the live set and the last
     * finished build, because writes after the queue finishes ({@code SimSecrets.place}, doors, restored secrets) must
     * add to the box, not replace it.
     */
    public static synchronized int[] touchedBounds() { return union(boundsOf(touchedChunks), lastBuiltBounds); }

    private static int[] union(int[] a, int[] b) {
        if (a == null) return b;
        return b == null ? a : new int[]{Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[2], b[2]), Math.max(a[3], b[3])};
    }

    /** What the last finished build covered, so the next one knows what to clear. */
    private static int[] lastBuiltBounds;

    private static int[] boundsOf(Set<Long> chunks) {
        if (chunks.isEmpty()) return null;
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (long k : chunks) {
            int cx = (int) (k >> 32);
            int cz = (int) k;
            minX = Math.min(minX, cx << 4);
            minZ = Math.min(minZ, cz << 4);
            maxX = Math.max(maxX, (cx << 4) + 15);
            maxZ = Math.max(maxZ, (cz << 4) + 15);
        }
        return new int[]{minX, minZ, maxX, maxZ};
    }

    /** Relights the built chunks a few at a time (each costs a server light pass), counted as work so the loading screen stays up. */
    private static final class FinishJob implements Job {

        /** Chunks per tick; each costs a relight. */
        private static final int CHUNKS_PER_TICK = 6;

        private final net.minecraft.server.MinecraftServer server;
        private final java.util.List<Long> chunks;
        private int index;
        /** Done once the light thread has run every task queued for these chunks; null until the first is queued. */
        private java.util.concurrent.CompletableFuture<?> lit;
        private int litWait;
        private boolean finished;

        FinishJob(net.minecraft.server.MinecraftServer server, java.util.List<Long> chunks) {
            this.server = server;
            this.chunks = chunks;
        }

        @Override
        public boolean isDone() { return finished; }

        @Override
        public long totalWork() { return chunks.size(); }

        @Override
        public long doneWork() { return index; }

        @Override
        public String stage() { return "Lighting the new chunks"; }

        @Override
        public int step(int budget) {
            var level = server.overworld();
            if (index >= chunks.size()) {
                // The job is not over until the light thread is done: propagateLightSources reads the chunk LIVE, and the next
                // paste writes into the sections with no light bookkeeping, which would leave the light executor dead.
                // holdChunks keeps the chunks loaded meanwhile.
                if (lit == null || lit.isDone()) {
                    finished = true;
                    LOGGER.info("[SimPhase] light engine done with the build's {} chunks after {} tick(s)", chunks.size(),
                            litWait);
                } else if (++litWait > 20 * 10) {
                    LOGGER.warn("[SimPhase] the light engine had not finished the build's {} chunks after 10 s - going on",
                            chunks.size());
                    finished = true;
                }
                return 0;
            }
            int did = 0;
            while (did < CHUNKS_PER_TICK && index < chunks.size()) {
                long k = chunks.get(index++);
                int cx = (int) (k >> 32);
                int cz = (int) k;
                var chunk = level.getChunk(cx, cz);   // held since it was written, so this never loads (holdChunks)
                did++;
                var lights = level.getChunkSource().getLightEngine();
                var chunkPos = new net.minecraft.world.level.ChunkPos(cx, cz);
                var sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    // A section written directly does not know its non-air count (one believing it is empty is not sent)...
                    sections[i].recalcBlockCounts();

                    // ...and the light engine must be told it stopped being empty, or propagateLightSources below hits a
                    // null DataLayer, kills the light thread and the server can never save.
                    lights.updateSectionStatus(
                            net.minecraft.core.SectionPos.of(chunkPos, chunk.getSectionYFromSectionIndex(i)),
                            sections[i].hasOnlyAir());
                }
                lights.setLightEnabled(chunkPos, true);
                lights.propagateLightSources(chunkPos);
                var wait = lights.waitForPendingTasks(cx, cz);
                lit = lit == null ? wait : java.util.concurrent.CompletableFuture.allOf(lit, wait);
                lighting = lit;
                chunk.markUnsaved();
                // No chunk packet here on purpose: sending them caused the client mesh freeze. The player is held elsewhere
                // during the build (SimBuilder.holdPlayer), so vanilla streams the chunks normally when he lands.
            }
            // One unit of write budget per chunk (pacing is CHUNKS_PER_TICK); the real block count would starve later jobs.
            return did;
        }
    }

    /**
     * Keeps every chunk of the running build loaded until the light thread is done with it. Server thread, every tick of a
     * build. A chunk that unloads first tells the light engine its sections are empty ahead of the queued
     * propagateLightSources, which then hits a null DataLayer and kills the light thread. PLAYER_SPAWN tickets end by
     * themselves a second after the last renewal.
     */
    private static void holdChunks(net.minecraft.server.MinecraftServer server) {
        var source = server.overworld().getChunkSource();
        touchedChunks.forEach(k -> hold(source, k));
        for (Job job : JOBS) {
            if (job instanceof FinishJob finish) finish.chunks.forEach(k -> hold(source, k));
        }
    }

    private static void hold(net.minecraft.server.level.ServerChunkCache source, long k) {
        source.addTicketWithRadius(net.minecraft.server.level.TicketType.PLAYER_SPAWN,
                new net.minecraft.world.level.ChunkPos((int) (k >> 32), (int) k), 0);
    }

    /** The light work the last {@link FinishJob} queued, for {@link #finishLight}. */
    private static volatile java.util.concurrent.CompletableFuture<?> lighting;

    /** The world is closing: closing drops every ticket at once (the unload {@link #holdChunks} prevents), so queued light work runs first. */
    private static void finishLight(net.minecraft.server.MinecraftServer server) {
        var pending = lighting;
        lighting = null;
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (pending != null && !pending.isDone() && System.nanoTime() < deadline) {
            if (!server.overworld().getChunkSource().pollTask()) {
                java.util.concurrent.locks.LockSupport.parkNanos(200_000L);
            }
        }
    }

    private static Runnable onDone;
    private static int placedTotal;
    private static int jobsTotal;

    private SimBuildQueue() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(SimBuildQueue::tick);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(SimBuildQueue::finishLight);
    }

    /** Whether anything is still being placed. */
    public static synchronized boolean isBusy() { return !JOBS.isEmpty(); }

    /**
     * How many builds have RUN TO COMPLETION since the game started. {@link #isBusy} cannot tell "finished" from "not
     * started yet", and {@code progress()} reads 0 both before and after a build; snapshot this, ask for the floor, wait for a change.
     */
    public static synchronized long buildsFinished() { return buildsFinished; }

    private static long buildsFinished;

    /** How far through the whole build we are, 0 to 1 (finished jobs count as complete, so the bar never jumps back). */
    public static synchronized float progress() {
        long total = finishedWork;
        long done = finishedWork;
        for (Job j : JOBS) {
            total += j.totalWork();
            done += j.doneWork();
        }
        return total <= 0 ? 0f : Math.min(1f, (float) ((double) done / total));
    }

    /** Work from jobs that have already finished and left the queue. */
    private static long finishedWork;

    /** Queues a room, nothing of it inside {@code skip} ({@code {minX, minZ, maxX, maxZ}} or null). Safe to call from the server thread while the queue is already running. */
    public static synchronized void submit(ServerLevel level, RoomLibrary.Room room, int gridX, int gridZ,
                                           int rotation, int[] skip) {
        markStart();
        submitJob(new RoomPlacer.PasteJob(level, room, gridX, gridZ, rotation, skip));
    }

    /** Queues any job (the boss arena is one), so it shares the budget, the bar and the stage timings. */
    public static synchronized void submitJob(Job job) {
        markStart();
        JOBS.add(job);
        jobsTotal++;
    }

    /** The loading screen's second line: the running job's stage and how many jobs are left, or null when idle. Read once a frame. */
    public static synchronized String detail() {
        Job head = JOBS.peek();
        if (head == null) return null;
        int left = JOBS.size();
        return left > 1 ? head.stage() + " (" + left + " steps left)" : head.stage();
    }

    /**
     * Queues the section-count and light pass ({@link FinishJob}) for a box written straight into its sections, WITHOUT
     * adding it to the box the next floor's wipe clears (the boss arena stays standing beside the floor).
     */
    public static synchronized void submitRelight(net.minecraft.server.MinecraftServer server, int minX, int minZ,
                                                  int maxX, int maxZ) {
        java.util.List<Long> chunks = new ArrayList<>();
        for (int cx = minX >> 4; cx <= (maxX >> 4); cx++) {
            for (int cz = minZ >> 4; cz <= (maxZ >> 4); cz++) {
                chunks.add((((long) cx) << 32) ^ (cz & 0xffffffffL));
            }
        }
        submitJob(new FinishJob(server, chunks));
    }

    /** Milliseconds per stage this build, logged at its end. */
    private static final java.util.Map<String, long[]> STAGE_NANOS = new java.util.LinkedHashMap<>();

    /** Starts the clock if this is the first job of a build; every submit path calls it (a clear can be queued before the paste). */
    private static void markStart() {
        if (JOBS.isEmpty()) {
            startedAtMs = System.currentTimeMillis();
        }
    }

    /** When the current build began. */
    private static long startedAtMs;

    /** Queues a region to be wiped to air, ahead of the rooms (the sim world is flat and a paste writes only captured columns). */
    public static synchronized void submitClear(ServerLevel level, int minX, int minZ, int maxX, int maxZ) {
        markStart();
        JOBS.addFirst(new ClearJob(level, minX, minZ, maxX, maxZ));
    }

    /**
     * Seals a room's doorways so a single-room test cannot be walked out of: fills the perimeter ring only where it is
     * already air (no doorway detection needed) with an unmistakable block. The ring inside {@code skip}
     * ({@code {minX, minZ, maxX, maxZ}}, or null) is left out (an L room's cleared quarter).
     */
    public static synchronized void submitSeal(ServerLevel level, int minX, int minZ, int maxX, int maxZ, int[] skip) {
        markStart();
        JOBS.add(new SealJob(level, minX, minZ, maxX, maxZ, skip));
    }

    /** Clears a box AFTER everything already queued (unlike {@link #submitClear}), to take something back out of a paste (an L room's fourth quarter). */
    public static synchronized void submitClearAfter(ServerLevel level, int minX, int minZ, int maxX, int maxZ) {
        markStart();
        JOBS.add(new ClearJob(level, minX, minZ, maxX, maxZ));
    }

    /** Fills the air in a box's outer ring with an obvious block. */
    private static final class SealJob extends CountedJob {

        private final ServerLevel level;
        private final int minX;
        private final int minZ;
        private final int maxX;
        private final int maxZ;
        private final int[] skip;
        private final net.minecraft.core.BlockPos.MutableBlockPos cursor =
                new net.minecraft.core.BlockPos.MutableBlockPos();
        private final net.minecraft.world.level.block.state.BlockState fill =
                net.minecraft.world.level.block.Blocks.DIAMOND_BLOCK.defaultBlockState();

        private int x;
        private int z;
        private int y = SimAltitude.minWorldY();

        SealJob(ServerLevel level, int minX, int minZ, int maxX, int maxZ, int[] skip) {
            this.skip = skip;
            // only the ring is visited, not the whole box
            long w = maxX - minX + 1, d = maxZ - minZ + 1;
            this.total = (w * d - Math.max(0, w - 2) * Math.max(0, d - 2))
                    * (SimAltitude.maxWorldY() - SimAltitude.minWorldY() + 1);
            this.level = level;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
            this.x = minX;
            this.z = minZ;
        }

        @Override
        public int step(int budget) {
            int written = 0;
            // A scan budget as well as a write budget (as in ClearJob): few positions write, so the write budget alone never ends the tick.
            int scanned = 0;
            while (written < budget && scanned < SCAN_BUDGET) {
                scanned++;
                if (y > SimAltitude.maxWorldY()) {
                    done = true;
                    return written;
                }
                visited++;
                boolean onRing = x == minX || x == maxX || z == minZ || z == maxZ;
                if (onRing && skip != null && x >= skip[0] && x <= skip[2] && z >= skip[1] && z <= skip[3]) {
                    onRing = false;
                }
                if (onRing) {
                    cursor.set(x, y, z);
                    if (level.getBlockState(cursor).isAir()) {
                        level.setBlock(cursor, fill, RoomPlacer.CLEAR_FLAGS);
                        touched(x, z);
                        written++;
                    }
                }
                if (++z > maxZ) {
                    z = minZ;
                    if (++x > maxX) {
                        x = minX;
                        y++;
                    }
                } else if (x != minX && x != maxX) {
                    z = maxZ;   // inside the box: straight to the far side of the ring
                }
            }
            return written;
        }

        @Override
        public String stage() { return "Sealing the room"; }
    }

    /** Positions a clear may LOOK at in one tick (much larger than the write budget, but finite: a full grid wipe takes a couple of seconds). */
    private static final int SCAN_BUDGET = 250_000;

    /**
     * Fills a box with air a CHUNK SECTION at a time: an all-air section is skipped in one {@code hasOnlyAir} call and
     * writes go straight into the section like {@code RoomPlacer.SectionWriter}'s; {@code FinishJob} restores block
     * counts and light for every chunk touched.
     */
    private static final class ClearJob extends CountedJob {

        private final ServerLevel level;
        private final int minX;
        private final int minZ;
        private final int maxX;
        private final int maxZ;
        /** The WHOLE world height, not the last floor's band: blocks left by an older build at another altitude must be reachable; all-air sections are cheap to skip. */
        private final int minY;
        private final int maxY;
        private final java.util.List<Long> chunks = new ArrayList<>();
        private final net.minecraft.world.level.block.state.BlockState air =
                net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();

        private int chunkIndex;
        private int sectionIndex;
        private net.minecraft.world.level.chunk.LevelChunk chunk;

        ClearJob(ServerLevel level, int minX, int minZ, int maxX, int maxZ) {
            this.level = level;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
            this.minY = level.getMinY();
            this.maxY = level.getMaxY();
            this.total = (long) (maxX - minX + 1) * (maxZ - minZ + 1)
                    * Math.max(0, maxY - minY + 1);
            for (int cx = minX >> 4; cx <= (maxX >> 4); cx++) {
                for (int cz = minZ >> 4; cz <= (maxZ >> 4); cz++) {
                    chunks.add((((long) cx) << 32) ^ (cz & 0xffffffffL));
                }
            }
        }

        @Override
        public int step(int budget) {
            int written = 0;
            int scanned = 0;
            // Two budgets: in a void world nearly every position is already air, so a write budget alone would let one tick scan millions.
            while (written < budget && scanned < SCAN_BUDGET) {
                if (chunkIndex >= chunks.size()) {
                    done = true;
                    return written;
                }
                long key = chunks.get(chunkIndex);
                int cx = (int) (key >> 32);
                int cz = (int) key;
                if (chunk == null) {
                    chunk = level.getChunk(cx, cz);
                    sectionIndex = 0;
                }
                var sections = chunk.getSections();
                if (sectionIndex >= sections.length) {
                    chunk = null;
                    chunkIndex++;
                    continue;
                }
                int index = sectionIndex++;
                int sectionBottom = chunk.getSectionYFromSectionIndex(index) << 4;
                int y0 = Math.max(minY, sectionBottom);
                int y1 = Math.min(maxY, sectionBottom + 15);
                int x0 = Math.max(minX, cx << 4);
                int x1 = Math.min(maxX, (cx << 4) + 15);
                int z0 = Math.max(minZ, cz << 4);
                int z1 = Math.min(maxZ, (cz << 4) + 15);
                if (y1 < y0 || x1 < x0 || z1 < z0) {
                    continue;   // this section is outside the band, or the chunk outside the box
                }
                long cells = (long) (y1 - y0 + 1) * (x1 - x0 + 1) * (z1 - z0 + 1);
                visited += cells;
                scanned++;
                var section = sections[index];
                if (section.hasOnlyAir()) {
                    continue;   // the whole section answered in one call
                }
                for (int y = y0; y <= y1; y++) {
                    for (int x = x0; x <= x1; x++) {
                        for (int z = z0; z <= z1; z++) {
                            var old = section.getBlockState(x & 15, y & 15, z & 15);
                            if (old.isAir()) continue;
                            section.setBlockState(x & 15, y & 15, z & 15, air, false);
                            // Take the old block entity with it, as the paste does: a stale ChestBlockEntity over air makes vanilla throw.
                            if (old.hasBlockEntity()) {
                                chunk.removeBlockEntity(new net.minecraft.core.BlockPos(x, y, z));
                            }
                            touched(x, z);
                            written++;
                        }
                    }
                }
                scanned += (int) Math.min(SCAN_BUDGET, cells);
                chunk.markUnsaved();
            }
            return written;
        }

        @Override
        public String stage() { return "Clearing the old map"; }
    }

    /** What to run on the server thread once every queued room has landed; a second build request replaces it on purpose. */
    public static synchronized void whenDone(Runnable action) { onDone = action; }

    /** Throws everything away - for leaving the sim mid-build. */
    public static synchronized void clear() {
        JOBS.clear();
        onDone = null;
        placedTotal = 0;
        jobsTotal = 0;
        finishedWork = 0;
        STAGE_NANOS.clear();
        touchedChunks.clear();
    }

    /** Forgets which chunks were touched, without canceling anything - for starting a fresh build. */
    public static synchronized void forgetTouched() {
        touchedChunks.clear();
        lastBuiltBounds = null;
    }

    private static void tick(net.minecraft.server.MinecraftServer server) {
        Runnable done = null;
        synchronized (SimBuildQueue.class) {
            if (JOBS.isEmpty()) return;
            int budget = BLOCKS_PER_TICK;
            while (budget > 0 && !JOBS.isEmpty()) {
                Job job = JOBS.peek();
                long t0 = System.nanoTime();
                int placed = job.step(budget);
                STAGE_NANOS.computeIfAbsent(job.stage(), k -> new long[1])[0] += System.nanoTime() - t0;
                budget -= Math.max(1, placed);
                placedTotal += placed;
                if (job.isDone()) {
                    finishedWork += job.totalWork();
                    JOBS.poll();
                } else if (placed == 0) {
                    // A job that wrote nothing hit its SCAN budget: end the tick, or a clear over a void world would loop
                    // here thousands of times holding the monitor while progress() waits on the render thread.
                    break;
                }
            }
            if (JOBS.isEmpty() && !touchedChunks.isEmpty()) {
                // The finishing pass goes through the queue as paced work (one burst relights hundreds of chunks in a tick).
                // Bounds are kept BEFORE the set is emptied (the next build clears them instead of the whole grid), unioned.
                lastBuiltBounds = union(boundsOf(touchedChunks), lastBuiltBounds);
                JOBS.add(new FinishJob(server, new ArrayList<>(touchedChunks)));
                touchedChunks.clear();
            }
            if (JOBS.isEmpty()) {
                long ms = System.currentTimeMillis() - startedAtMs;
                LOGGER.info("Sim build took {} ms for {} block(s) across {} job(s)", ms, placedTotal, jobsTotal);
                finishedWork = 0;
                buildsFinished++;
                done = onDone;
                onDone = null;
                LOGGER.info("Sim build finished: {} block(s) across {} room(s)", placedTotal, jobsTotal);
                StringBuilder stages = new StringBuilder();
                STAGE_NANOS.forEach((k, v) -> stages.append(stages.isEmpty() ? "" : ", ").append(k).append(' ')
                        .append(v[0] / 1_000_000).append(" ms"));
                LOGGER.info("[SimPhase] build stages: {}", stages);
                STAGE_NANOS.clear();
                placedTotal = 0;
                jobsTotal = 0;
            } else {
                holdChunks(server);
            }
        }
        if (done != null) {
            long t0 = System.currentTimeMillis();
            done.run();
            LOGGER.info("[SimPhase] after-build work (doors, secrets, puzzles, spawn) took {} ms",
                    System.currentTimeMillis() - t0);
        }
    }
}
