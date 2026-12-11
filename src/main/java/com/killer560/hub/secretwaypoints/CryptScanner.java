package com.killer560.hub.secretwaypoints;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds the crypts and princes in one room by their blocks.
 *
 * <p>The room database only has a crypt COUNT, and the Crypt Undead and Prince spawn only when a Superboom opens
 * their tomb, so the tomb's blocks are the only thing to point at.
 *
 * <p><b>A crypt</b> is the tomb's lid: a horizontal run of smooth stone slabs, mostly bottom slabs, at least two
 * wide both ways, 6 to 20 slabs, filling at least three quarters of its bounding box. Not a lid: a slab staircase
 * ({@link #isStaircase}), a run with full blocks on top ({@link #isCovered}), a wall ledge with no floor within two
 * blocks ({@link #isLedge}), a run flush into a walkway ({@link #isWalkway}) or laid flat on the floor
 * ({@link #isFloorMat}); a one-row bench is ({@link #isBench}). Checked against 134 real room captures: crypts plus
 * princes equal the database count in 126. {@code killer560s-mod-logs/crypt-census/} holds the census port.
 *
 * <p><b>A prince</b> is the golden crypt: a gold block with a smooth stone slab beside it, a sea lantern walled in by
 * polished andesite, a full smooth stone lid ringed by bottom slabs ({@link #lidPrince}), an obsidian top with a bottom
 * slab rim ({@link #obsidianPrince}), bottom slabs on a polished andesite tomb with a head beside them
 * ({@link #sarcophagusPrince}), or a lid between two braziers on anvils ({@link #brazierPrince}). A slab run touching
 * a prince's blocks is the prince, not a crypt as well.
 *
 * <p>{@code SimPrince} asks {@link #isPrinceCrown} too, so the sim and Hypixel share one answer.
 */
public final class CryptScanner {

    /** What was found: a crypt lid or a prince, as the blocks it is made of. */
    public enum Type { CRYPT, PRINCE }

    /**
     * One crypt or prince.
     *
     * @param anchor the smallest member block (x, then z, then y) - stable from scan to scan, so it is the key
     * @param blocks every block it is made of; when they are gone, it has been opened
     */
    public record Found(Type type, BlockPos anchor, List<BlockPos> blocks,
                        int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    }

    private static final Direction[] HORIZONTAL = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST};

    static final int MIN_LID = 6;
    static final int MAX_LID = 20;

    /** Most full smooth stone blocks a prince lid may have (Big Red Flag's is 6). */
    static final int LID_MAX = 16;

    private CryptScanner() {
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-secretwaypoints");

    /** Last verdict logged per candidate anchor, so a run is logged only when it changes. Cleared past {@link #NOTED_CAP}. */
    private static final java.util.Map<String, String> NOTED = new java.util.HashMap<>();
    private static final int NOTED_CAP = 4096;
    private static String lastScanSummary;
    /** This scan's last verdict per anchor (any rule, logged or not), for {@link #logGold}. */
    private static final java.util.Map<BlockPos, String> SCAN_VERDICT = new java.util.HashMap<>();

    /** Logs {@code detail} for a candidate at {@code anchor} when its {@code verdict} differs from the last one logged. */
    private static void note(BlockPos anchor, String verdict, String detail) { note(anchor, "", verdict, detail); }

    /** As {@link #note(BlockPos, String, String)}, with {@code slot} keeping two rules on one anchor apart. */
    private static void note(BlockPos anchor, String slot, String verdict, String detail) {
        if (anchor == null) return;
        if (NOTED.size() > NOTED_CAP) {
            NOTED.clear();
        }
        if (slot.isEmpty()) {
            SCAN_VERDICT.put(anchor, verdict);
        }
        if (verdict.equals(NOTED.put(slot + anchor.toShortString(), verdict))) return;
        if (verdict.startsWith("prince crown rejected")) return; // too repetitive to log
        LOGGER.info("[CryptScan] {} at {}: {}", verdict, anchor.toShortString(), detail);
    }

    /** {@code seeds} plus every bottom smooth stone slab joined to them on the same layer, capped at {@code 4 * LID_MAX}. */
    private static Set<BlockPos> slabRing(Level level, Set<BlockPos> seeds) {
        ArrayDeque<BlockPos> walk = new ArrayDeque<>(seeds);
        Set<BlockPos> all = new HashSet<>(seeds);
        while (!walk.isEmpty() && all.size() < 4 * LID_MAX) {
            BlockPos here = walk.poll();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = here.relative(dir).immutable();
                if (!all.contains(next) && isLidSlab(level.getBlockState(next))) {
                    all.add(next);
                    walk.add(next);
                }
            }
        }
        return all;
    }

    /** A bottom smooth stone slab - what a crypt lid is made of. */
    static boolean isLidSlab(BlockState state) {
        return state.is(Blocks.SMOOTH_STONE_SLAB) && state.hasProperty(SlabBlock.TYPE)
                && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM;
    }

    /**
     * Whether this block is a prince's crown: a gold block with a smooth stone slab beside it, or a sea lantern
     * with polished andesite on all four sides. Either way it must have air directly above (the tomb's open top);
     * carpeted lantern tables and stacked gold are not crowns.
     */
    public static boolean isPrinceCrown(Level level, BlockPos at) {
        BlockState state = level.getBlockState(at);
        if ((state.is(Blocks.GOLD_BLOCK) || state.is(Blocks.SEA_LANTERN)) && !level.getBlockState(at.above()).isAir()) {
            return false;
        }
        if (state.is(Blocks.GOLD_BLOCK)) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                if (level.getBlockState(at.relative(dir)).is(Blocks.SMOOTH_STONE_SLAB)) return true;
            }
            return false;
        }
        if (state.is(Blocks.SEA_LANTERN)) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                if (!level.getBlockState(at.relative(dir)).is(Blocks.POLISHED_ANDESITE)) return false;
            }
            return true;
        }
        return false;
    }

    /** Whether a member block of a {@link Found} is still standing. */
    public static boolean stillThere(Level level, Type type, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (type == Type.CRYPT) return state.is(Blocks.SMOOTH_STONE_SLAB);
        return state.is(Blocks.GOLD_BLOCK) || state.is(Blocks.SEA_LANTERN) || state.is(Blocks.POLISHED_ANDESITE)
                || state.is(Blocks.SMOOTH_STONE) || state.is(Blocks.SMOOTH_STONE_SLAB) || state.is(Blocks.OBSIDIAN);
    }

    /**
     * The prince LID rule (see {@code roomsim.SimPrince}) from one smooth stone block: its horizontal run (members go
     * into {@code checked}, so each run is judged once); when it is a lid, returns the lid and its whole slab ring,
     * else empty. Capped at {@value #LID_MAX} + 1 so a smooth stone floor fails fast.
     */
    public static List<BlockPos> lidPrince(Level level, BlockPos start, Set<BlockPos> checked) {
        List<BlockPos> crowns = new ArrayList<>();
        List<BlockPos> lid = new ArrayList<>();
        Set<BlockPos> ring = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        queue.add(start);
        seen.add(start);
        boolean ok = true;
        while (!queue.isEmpty()) {
            BlockPos here = queue.poll();
            lid.add(here);
            checked.add(here);
            if (lid.size() > LID_MAX) {
                ok = false;
                break;
            }
            if (!level.getBlockState(here.above()).isAir()) {
                ok = false;
            }
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = here.relative(dir).immutable();
                var state = level.getBlockState(next);
                if (state.is(Blocks.SMOOTH_STONE)) {
                    if (seen.add(next)) {
                        queue.add(next);
                    }
                } else if (state.is(Blocks.SMOOTH_STONE_SLAB)
                        && state.getValue(SlabBlock.TYPE) == SlabType.BOTTOM) {
                    ring.add(next);
                } else {
                    ok = false;
                }
            }
        }
        if (ok && lid.size() >= 2) {
            crowns.addAll(lid);
            // The whole ring: the slabs touching the lid plus the corner slabs on the same layer.
            crowns.addAll(slabRing(level, ring));
        }
        return crowns;
    }

    /**
     * The prince OBSIDIAN rule (see {@code roomsim.SimPrince}) from one obsidian block: its horizontal run (members go
     * into {@code checked}, capped at {@value #LID_MAX} + 1), a prince when any member has air above and a bottom
     * smooth stone slab beside it. Returns the run, every smooth stone slab touching it and the whole bottom-slab
     * ring on that layer, or nothing.
     */
    public static List<BlockPos> obsidianPrince(Level level, BlockPos start, Set<BlockPos> checked) {
        List<BlockPos> crowns = new ArrayList<>();
        List<BlockPos> run = new ArrayList<>();
        Set<BlockPos> touching = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        queue.add(start);
        seen.add(start);
        boolean rimmed = false;
        while (!queue.isEmpty()) {
            BlockPos here = queue.poll();
            run.add(here);
            checked.add(here);
            if (run.size() > LID_MAX) return crowns;
            boolean open = level.getBlockState(here.above()).isAir();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = here.relative(dir).immutable();
                BlockState state = level.getBlockState(next);
                if (state.is(Blocks.OBSIDIAN)) {
                    if (seen.add(next)) {
                        queue.add(next);
                    }
                } else if (state.is(Blocks.SMOOTH_STONE_SLAB)) {
                    touching.add(next);
                    if (open && isLidSlab(state)) {
                        rimmed = true;
                    }
                }
            }
        }
        if (!rimmed) return crowns;
        crowns.addAll(run);
        crowns.addAll(slabRing(level, touching));
        return crowns;
    }

    /**
     * The prince SARCOPHAGUS rule (see {@code roomsim.SimPrince}) from one smooth stone slab: its horizontal run of
     * slabs (members go into {@code checked}, capped at {@value #LID_MAX} + 1), a prince when it is 2 or more bottom
     * slabs, every one on polished andesite, with a player head touching the run on its own layer. Returns the run and
     * the polished andesite body under it (joined to the footprint, at most two blocks out), or nothing. Walkways and
     * ledges also lie on andesite; only the head tells the tomb apart.
     */
    public static List<BlockPos> sarcophagusPrince(Level level, BlockPos start, Set<BlockPos> checked) {
        List<BlockPos> crowns = new ArrayList<>();
        List<BlockPos> run = new ArrayList<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        queue.add(start);
        seen.add(start);
        boolean ok = true;
        boolean head = false;
        while (!queue.isEmpty()) {
            BlockPos here = queue.poll();
            run.add(here);
            checked.add(here);
            if (run.size() > LID_MAX) return crowns;
            if (!isLidSlab(level.getBlockState(here)) || !level.getBlockState(here.below()).is(Blocks.POLISHED_ANDESITE)) {
                ok = false;
            }
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockState n = level.getBlockState(here.offset(dx, 0, dz));
                    if (n.is(Blocks.PLAYER_HEAD) || n.is(Blocks.PLAYER_WALL_HEAD)) {
                        head = true;
                    }
                }
            }
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = here.relative(dir).immutable();
                if (level.getBlockState(next).is(Blocks.SMOOTH_STONE_SLAB) && seen.add(next)) {
                    queue.add(next);
                }
            }
        }
        if (!ok || !head || run.size() < 2) return crowns;
        crowns.addAll(run);
        // The tomb's body: the polished andesite on the layer under the slabs, joined to the run's footprint.
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        for (BlockPos p : run) {
            x0 = Math.min(x0, p.getX());
            x1 = Math.max(x1, p.getX());
            z0 = Math.min(z0, p.getZ());
            z1 = Math.max(z1, p.getZ());
        }
        ArrayDeque<BlockPos> walk = new ArrayDeque<>();
        Set<BlockPos> body = new HashSet<>();
        for (BlockPos p : run) {
            BlockPos under = p.below().immutable();
            if (body.add(under)) {
                walk.add(under);
            }
        }
        while (!walk.isEmpty() && body.size() < 4 * LID_MAX) {
            BlockPos here = walk.poll();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = here.relative(dir).immutable();
                if (next.getX() < x0 - 2 || next.getX() > x1 + 2 || next.getZ() < z0 - 2 || next.getZ() > z1 + 2
                        || body.contains(next) || !level.getBlockState(next).is(Blocks.POLISHED_ANDESITE)) {
                    continue;
                }
                body.add(next);
                walk.add(next);
            }
        }
        crowns.addAll(body);
        return crowns;
    }

    /** How far (across and up or down) from a lid a brazier may stand for {@link #brazierPrince}. */
    static final int BRAZIER_REACH = 3;

    /**
     * The prince BRAZIER rule from one smooth stone slab: its horizontal run (members go into {@code checked}, capped
     * at {@value #MAX_LID} + 1), a prince when it has an ordinary crypt lid's shape ({@link #lidShaped}) and two or
     * more braziers (a hopper on an anvil) within {@value #BRAZIER_REACH} blocks. Returns the run, or nothing. The
     * fire on the hopper is not required: a player can knock it out, so it is unreliable ({@code roomsim.RoomBraziers}).
     */
    public static List<BlockPos> brazierPrince(Level level, BlockPos start, Set<BlockPos> checked) {
        List<BlockPos> run = new ArrayList<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty()) {
            BlockPos here = queue.poll();
            run.add(here);
            checked.add(here);
            if (run.size() > MAX_LID) return new ArrayList<>();
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = here.relative(dir).immutable();
                if (level.getBlockState(next).is(Blocks.SMOOTH_STONE_SLAB) && seen.add(next)) {
                    queue.add(next);
                }
            }
        }
        if (!lidShaped(level, run)) return new ArrayList<>();
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        for (BlockPos p : run) {
            x0 = Math.min(x0, p.getX());
            x1 = Math.max(x1, p.getX());
            z0 = Math.min(z0, p.getZ());
            z1 = Math.max(z1, p.getZ());
        }
        int y = start.getY();
        int braziers = 0;
        for (int x = x0 - BRAZIER_REACH; x <= x1 + BRAZIER_REACH; x++) {
            for (int z = z0 - BRAZIER_REACH; z <= z1 + BRAZIER_REACH; z++) {
                for (int yy = y - BRAZIER_REACH; yy <= y + BRAZIER_REACH; yy++) {
                    BlockPos p = new BlockPos(x, yy, z);
                    if (level.getBlockState(p).is(Blocks.HOPPER)
                            && level.getBlockState(p.below()).is(net.minecraft.tags.BlockTags.ANVIL)) {
                        braziers++;
                    }
                }
            }
        }
        return braziers >= 2 ? run : new ArrayList<>();
    }

    /** Whether a horizontal slab run has an ordinary crypt lid's shape: mostly bottom slabs, {@value #MIN_LID} to
     *  {@value #MAX_LID} of them, at least two wide both ways, filling three quarters of its bounding box. */
    private static boolean lidShaped(Level level, List<BlockPos> run) {
        int n = run.size();
        int bottom = 0;
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        for (BlockPos p : run) {
            if (isLidSlab(level.getBlockState(p))) {
                bottom++;
            }
            x0 = Math.min(x0, p.getX());
            x1 = Math.max(x1, p.getX());
            z0 = Math.min(z0, p.getZ());
            z1 = Math.max(z1, p.getZ());
        }
        int w = x1 - x0 + 1;
        int d = z1 - z0 + 1;
        return bottom * 2 > n && n >= MIN_LID && n <= MAX_LID && Math.min(w, d) >= 2 && n * 4 >= w * d * 3;
    }


    /**
     * Every crypt and prince inside {@code [minX, minZ, maxX, maxZ]}, at any height. Sections whose palette cannot
     * hold the tomb blocks are skipped; a find reaching into an unloaded chunk is left out until it can be read
     * whole ({@link #whole}).
     */
    public static List<Found> scan(Level level, int[] bounds) {
        if (level == null || bounds == null) return new ArrayList<>();
        return new Job(level, bounds).step(Long.MAX_VALUE);
    }

    /** {@link #scan} in pieces, for a caller on the tick: a room read cold can take tens of milliseconds. */
    static final class Job {
        final Level level;
        final int[] bounds;
        private final Set<BlockPos> slabs = new HashSet<>();
        private final Set<BlockPos> bottoms = new HashSet<>();
        private final List<BlockPos> crowns = new ArrayList<>();
        private final Set<BlockPos> lidChecked = new HashSet<>();
        private final Set<BlockPos> brazierChecked = new HashSet<>();
        private final List<BlockPos> lidPrinces = new ArrayList<>();
        private final List<BlockPos> goldSeen = new ArrayList<>();
        private int cx, cz, section;

        Job(Level level, int[] bounds) {
            this.level = level;
            this.bounds = bounds;
            this.cx = bounds[0] >> 4;
            this.cz = bounds[1] >> 4;
            SCAN_VERDICT.clear();
        }

        /** Reads for about {@code budgetNanos}; the finds once the whole room is read, else null (call again). */
        List<Found> step(long budgetNanos) {
            long start = System.nanoTime();
            while (cx <= (bounds[2] >> 4)) {
                if (cz > (bounds[3] >> 4)) {
                    cx++;
                    cz = bounds[1] >> 4;
                    continue;
                }
                if (com.killer560.hub.util.ClientChunks.isLoaded(level, cx, cz)) {
                    var chunk = level.getChunk(cx, cz);
                    var sections = chunk.getSections();
                    while (section < sections.length) {
                        read(chunk, sections[section], section++);
                        if (System.nanoTime() - start >= budgetNanos) return null;
                    }
                }
                section = 0;
                cz++;
            }
            return finish(level, bounds, slabs, bottoms, crowns, lidPrinces, goldSeen);
        }

        private void read(net.minecraft.world.level.chunk.LevelChunk chunk,
                          net.minecraft.world.level.chunk.LevelChunkSection section, int i) {
            if (section == null || section.hasOnlyAir() || !section.maybeHas(st ->
                    st.is(Blocks.SMOOTH_STONE_SLAB) || st.is(Blocks.GOLD_BLOCK) || st.is(Blocks.SEA_LANTERN)
                            || st.is(Blocks.SMOOTH_STONE) || st.is(Blocks.OBSIDIAN))) {
                return;
            }
            int x0 = Math.max(bounds[0], cx << 4);
            int x1 = Math.min(bounds[2], (cx << 4) + 15);
            int z0 = Math.max(bounds[1], cz << 4);
            int z1 = Math.min(bounds[3], (cz << 4) + 15);
            int baseY = chunk.getSectionYFromSectionIndex(i) << 4;
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    for (int ly = 0; ly < 16; ly++) {
                        BlockState state = section.getBlockState(x & 15, ly, z & 15);
                        if (state.is(Blocks.SMOOTH_STONE_SLAB)) {
                            BlockPos at = new BlockPos(x, baseY + ly, z);
                            slabs.add(at);
                            if (isLidSlab(state)) {
                                bottoms.add(at);
                            }
                            if (lidChecked.add(at)) {
                                List<BlockPos> hit = sarcophagusPrince(level, at, lidChecked);
                                if (!hit.isEmpty()) {
                                    note(at, "prince rule sarcophagus matched",
                                            "blocks=" + hit.size() + " (bottom slabs on polished andesite with a head beside)");
                                }
                                lidPrinces.addAll(hit);
                            }
                            if (brazierChecked.add(at)) {
                                List<BlockPos> hit = brazierPrince(level, at, brazierChecked);
                                if (!hit.isEmpty()) {
                                    note(at, "brazier:", "prince rule brazier matched",
                                            "lid slabs=" + hit.size() + " (lid shape with 2+ hopper-on-anvil braziers within "
                                                    + BRAZIER_REACH + ")");
                                }
                                lidPrinces.addAll(hit);
                            }
                        } else if (state.is(Blocks.SMOOTH_STONE)) {
                            BlockPos at = new BlockPos(x, baseY + ly, z);
                            if (lidChecked.add(at)) {
                                List<BlockPos> hit = lidPrince(level, at, lidChecked);
                                if (!hit.isEmpty()) {
                                    note(at, "prince rule smooth-stone lid matched",
                                            "blocks=" + hit.size() + " (open smooth stone lid ringed by bottom slabs)");
                                }
                                lidPrinces.addAll(hit);
                            }
                        } else if (state.is(Blocks.OBSIDIAN)) {
                            BlockPos at = new BlockPos(x, baseY + ly, z);
                            if (lidChecked.add(at)) {
                                List<BlockPos> hit = obsidianPrince(level, at, lidChecked);
                                if (!hit.isEmpty()) {
                                    note(at, "prince rule obsidian matched",
                                            "blocks=" + hit.size() + " (obsidian run with an open top beside a bottom slab)");
                                }
                                lidPrinces.addAll(hit);
                            }
                        } else if (state.is(Blocks.GOLD_BLOCK) || state.is(Blocks.SEA_LANTERN)) {
                            BlockPos at = new BlockPos(x, baseY + ly, z);
                            if (state.is(Blocks.GOLD_BLOCK) && goldSeen.size() < 64) {
                                goldSeen.add(at);
                            }
                            if (isPrinceCrown(level, at)) {
                                crowns.add(at);
                                note(at, "prince crown found", state.is(Blocks.GOLD_BLOCK)
                                        ? "gold block with a smooth stone slab beside, air above"
                                        : "sea lantern walled by polished andesite, air above");
                            } else if (state.is(Blocks.GOLD_BLOCK)) {
                                // Sea lanterns are room lighting: only a rejected gold block is logged.
                                note(at, "prince crown rejected",
                                        "gold block: covered above or no smooth stone slab beside");
                            }
                        }
                    }
                }
            }
        }
    }

    private static List<Found> finish(Level level, int[] bounds, Set<BlockPos> slabs, Set<BlockPos> bottoms,
                                      List<BlockPos> crowns, List<BlockPos> lidPrinces, List<BlockPos> goldSeen) {
        List<Found> out = new ArrayList<>();
        // Princes: one per connected group of crown blocks, with a lantern's andesite ring as part of it.
        Set<BlockPos> princeBlocks = new HashSet<>(lidPrinces);
        for (BlockPos c : crowns) {
            princeBlocks.add(c);
            if (level.getBlockState(c).is(Blocks.SEA_LANTERN)) {
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos ring = c.offset(dx, 0, dz);
                        if (level.getBlockState(ring).is(Blocks.POLISHED_ANDESITE)) {
                            princeBlocks.add(ring);
                        }
                    }
                }
            }
        }
        int princeCount = 0;
        // Each prince group's drawn extent, widened below by any lid it sits in.
        List<List<BlockPos>> princeGroups = groups(princeBlocks, false);
        List<int[]> princeExtent = new ArrayList<>();
        for (List<BlockPos> group : princeGroups) {
            Found f = found(Type.PRINCE, group);
            princeExtent.add(new int[]{f.minX(), f.minY(), f.minZ(), f.maxX(), f.maxY(), f.maxZ()});
        }

        // Crypts: lid-shaped slab runs that do not belong to a prince.
        int runCount = 0;
        int cryptCount = 0;
        java.util.Map<BlockPos, BlockPos> runOf = new java.util.HashMap<>();
        for (List<BlockPos> run : groups(slabs, true)) {
            runCount++;
            Found f = found(Type.CRYPT, run);
            for (BlockPos p : run) {
                runOf.put(p, f.anchor());
            }
            int w = f.maxX() - f.minX() + 1;
            int d = f.maxZ() - f.minZ() + 1;
            int n = run.size();
            int bottom = 0;
            for (BlockPos p : run) {
                if (bottoms.contains(p)) {
                    bottom++;
                }
            }
            // Runs under four slabs are steps and trims: too many to log.
            boolean loggable = n >= 4;
            String counts = "slabs=" + n + " bottom=" + bottom + " size=" + w + "x" + d + " y=" + f.minY();
            if (bottom * 2 <= n) {
                if (loggable) {
                    note(f.anchor(), "crypt rejected (mostly top/double slabs)", counts);
                }
                continue; // mostly top or double slabs: a ledge or a ceiling, not a lid
            }
            if (n < MIN_LID || n > MAX_LID || Math.min(w, d) < 2 || n * 4 < w * d * 3) {
                if (isBench(level, run) && !touchesAny(run, princeBlocks) && whole(level, f)) {
                    note(f.anchor(), "CRYPT found (bench)", counts);
                    cryptCount++;
                    out.add(f);
                    continue;
                }
                if (loggable) {
                    note(f.anchor(), "crypt rejected (shape)", counts + " needs " + MIN_LID + ".." + MAX_LID
                            + " slabs, 2+ wide both ways, 3/4 of its box filled");
                }
                continue;
            }
            if (touchesAny(run, princeBlocks)) {
                // The lid is the prince's tomb: it widens the prince's drawn box, while the prince's own blocks
                // still decide when it is opened.
                for (int g = 0; g < princeGroups.size(); g++) {
                    if (touchesAny(run, new HashSet<>(princeGroups.get(g)))) {
                        int[] e = princeExtent.get(g);
                        e[0] = Math.min(e[0], f.minX());
                        e[1] = Math.min(e[1], f.minY());
                        e[2] = Math.min(e[2], f.minZ());
                        e[3] = Math.max(e[3], f.maxX());
                        e[4] = Math.max(e[4], f.maxY());
                        e[5] = Math.max(e[5], f.maxZ());
                    }
                }
                note(f.anchor(), "crypt rejected (part of a prince)", counts + " - the prince's box takes in this lid");
                continue;
            }
            String why = isStaircase(level, run) ? "staircase"
                    : isCovered(level, run) ? "covered (wall panel)"
                    : isLedge(level, run) ? "ledge (no floor within " + LEDGE_DROP + " beside it)"
                    : isWalkway(level, run) ? "walkway (flush floor around it)"
                    : isFloorMat(level, run) ? "floor mat (lies flat on the floor)"
                    : isRedstoneFrame(level, run) ? "redstone frame (slabs round redstone blocks)"
                    : null;
            if (why != null) {
                note(f.anchor(), "crypt rejected (" + why + ")", counts);
                continue;
            }
            if (!whole(level, f)) {
                note(f.anchor(), "crypt held", counts + " reaches into an unloaded chunk");
                continue;
            }
            List<BlockPos> gold = goldBeside(level, run);
            if (!gold.isEmpty()) {
                List<BlockPos> tomb = new ArrayList<>(run);
                tomb.addAll(gold);
                List<String> at = new ArrayList<>();
                for (BlockPos g : gold) {
                    at.add(g.toShortString());
                }
                note(f.anchor(), "PRINCE found (gold beside a lid)", counts + " gold=" + gold.size() + " at " + at
                        + " box=" + f.minX() + "," + f.minY() + "," + f.minZ() + ".." + f.maxX() + "," + f.maxY() + ","
                        + f.maxZ());
                princeCount++;
                out.add(found(Type.PRINCE, tomb));
                continue;
            }
            note(f.anchor(), "CRYPT found", counts);
            cryptCount++;
            out.add(f);
        }
        for (int g = 0; g < princeGroups.size(); g++) {
            List<BlockPos> group = princeGroups.get(g);
            int[] e = princeExtent.get(g);
            Found crown = found(Type.PRINCE, group);
            Found f = new Found(Type.PRINCE, crown.anchor(), crown.blocks(), e[0], e[1], e[2], e[3], e[4], e[5]);
            if (whole(level, f)) {
                out.add(f);
                princeCount++;
                note(f.anchor(), "PRINCE found", "blocks=" + group.size() + " box=" + f.minX() + "," + f.minY() + ","
                        + f.minZ() + ".." + f.maxX() + "," + f.maxY() + "," + f.maxZ());
            } else {
                note(f.anchor(), "prince held", "blocks=" + group.size()
                        + " reaches into an unloaded chunk - judged when the whole tomb can be read");
            }
        }
        logGold(level, goldSeen, runOf, crowns);
        String summary = "bounds=" + bounds[0] + "," + bounds[1] + ".." + bounds[2] + "," + bounds[3]
                + " slabRuns=" + runCount + " crowns=" + crowns.size() + " rulePrinceBlocks=" + lidPrinces.size()
                + " princes=" + princeCount + " crypts=" + cryptCount;
        if (!summary.equals(lastScanSummary)) {
            lastScanSummary = summary;
            LOGGER.info("[CryptScan] scan result changed: {}", summary);
        }
        return out;
    }

    /**
     * Logs every gold block a scan meets: whether it is a crown ({@link #isPrinceCrown}) and the nearest slab run
     * within three blocks with its verdict, once per block and verdict ({@link #note}). Logging only.
     */
    private static void logGold(Level level, List<BlockPos> goldSeen, java.util.Map<BlockPos, BlockPos> runOf,
                                List<BlockPos> crowns) {
        for (BlockPos g : goldSeen) {
            BlockPos nearest = null;
            int best = Integer.MAX_VALUE;
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    for (int dy = -1; dy <= 3; dy++) {
                        BlockPos q = g.offset(dx, dy, dz);
                        if (!runOf.containsKey(q)) continue;
                        int d = Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz)));
                        if (d < best) {
                            best = d;
                            nearest = q;
                        }
                    }
                }
            }
            String rule = crowns.contains(g) ? "crown" : "not a crown";
            if (nearest == null) {
                note(g, "gold:", "gold block, " + rule + ", no slab run within 3",
                        "air above=" + level.getBlockState(g.above()).isAir());
                continue;
            }
            BlockPos anchor = runOf.get(nearest);
            String verdict = SCAN_VERDICT.getOrDefault(anchor, "no verdict (run under 4 slabs)");
            note(g, "gold:", "gold block, " + rule + ", nearest slab run " + anchor.toShortString() + ": " + verdict,
                    "slab " + nearest.toShortString() + " " + best + " block(s) off (goldBeside reaches 1 out, 2 down, 1 up)"
                            + " air above=" + level.getBlockState(g.above()).isAir());
        }
    }

    /**
     * Whether every chunk this find (and the block ring around it) lies in is loaded. A tomb cut off by an unloaded
     * chunk has the wrong shape and anchor and would later arrive again as a second find, so it counts as unknown.
     */
    private static boolean whole(Level level, Found f) {
        return com.killer560.hub.util.ClientChunks.allLoaded(level, f.minX() - 1, f.minZ() - 1, f.maxX() + 1,
                f.maxZ() + 1);
    }

    /** Whether a slab run is one step of a slab STAIRCASE: a double slab of the run with a smooth stone slab beside it one block up. A lid has nothing stacked beside it. */
    private static boolean isStaircase(Level level, List<BlockPos> run) {
        for (BlockPos p : run) {
            BlockState state = level.getBlockState(p);
            if (!state.hasProperty(SlabBlock.TYPE) || state.getValue(SlabBlock.TYPE) != SlabType.DOUBLE) continue;
            for (Direction dir : HORIZONTAL) {
                if (level.getBlockState(p.relative(dir).above()).is(Blocks.SMOOTH_STONE_SLAB)) return true;
            }
        }
        return false;
    }

    /** How far below a lid the floor beside it may lie before the run is a wall ledge ({@link #isLedge}). */
    static final int LEDGE_DROP = 3;

    /** Whether a slab run is a panel set INTO a wall: more than half its slabs have a full block directly on top (a lid is a tomb's open top). */
    private static boolean isCovered(Level level, List<BlockPos> run) {
        int covered = 0;
        for (BlockPos p : run) {
            BlockPos up = p.above();
            if (level.getBlockState(up).isCollisionShapeFullBlock(level, up)) {
                covered++;
            }
        }
        return covered * 2 > run.size();
    }

    /**
     * Whether a slab run is a LEDGE hung on a wall rather than a tomb on a floor: beside every open side of the run
     * (a horizontal neighbor with nothing to collide with), the nearest floor is {@value #LEDGE_DROP} or more blocks below.
     */
    private static boolean isLedge(Level level, List<BlockPos> run) {
        Set<BlockPos> cells = new HashSet<>(run);
        int nearest = Integer.MAX_VALUE;
        for (BlockPos p : run) {
            for (Direction dir : HORIZONTAL) {
                BlockPos side = p.relative(dir);
                if (cells.contains(side) || !level.getBlockState(side).getCollisionShape(level, side).isEmpty()) {
                    continue; // part of the run, or a wall / step beside it: not an open side
                }
                int drop = 0;
                BlockPos under = side.below();
                while (drop < LEDGE_DROP && level.getBlockState(under).getCollisionShape(level, under).isEmpty()) {
                    drop++;
                    under = under.below();
                }
                nearest = Math.min(nearest, drop);
                if (nearest < LEDGE_DROP) return false;
            }
        }
        return nearest != Integer.MAX_VALUE && nearest >= LEDGE_DROP;
    }

    /**
     * Whether a slab run is a stretch of WALKWAY rather than a lid: a third or more of the cells round it (horizontal
     * neighbors on its own layer) are full blocks with air on top, floor flush with the slabs. A tomb stands proud of the
     * floor, so what touches its lid is air or wall.
     */
    private static boolean isWalkway(Level level, List<BlockPos> run) {
        Set<BlockPos> cells = new HashSet<>(run);
        Set<BlockPos> around = new HashSet<>();
        int flush = 0;
        for (BlockPos p : run) {
            for (Direction dir : HORIZONTAL) {
                BlockPos side = p.relative(dir);
                if (cells.contains(side) || !around.add(side)) continue;
                if (level.getBlockState(side).isCollisionShapeFullBlock(level, side)
                        && level.getBlockState(side.above()).isAir()) {
                    flush++;
                }
            }
        }
        return !around.isEmpty() && flush * 3 >= around.size();
    }

    /**
     * Whether a slab lid lies flat ON the floor rather than standing on a tomb: more than half the cells round its
     * footprint one layer down are full blocks with air on top, so the floor carries on at the height the slabs rest on.
     */
    private static boolean isFloorMat(Level level, List<BlockPos> run) {
        Set<Long> cells = new HashSet<>();
        int y = run.get(0).getY() - 1;
        for (BlockPos p : run) {
            cells.add(BlockPos.asLong(p.getX(), 0, p.getZ()));
        }
        Set<Long> around = new HashSet<>();
        int flat = 0;
        for (BlockPos p : run) {
            for (Direction dir : HORIZONTAL) {
                int x = p.getX() + dir.getStepX();
                int z = p.getZ() + dir.getStepZ();
                long key = BlockPos.asLong(x, 0, z);
                if (cells.contains(key) || !around.add(key)) continue;
                BlockPos side = new BlockPos(x, y, z);
                if (level.getBlockState(side).isCollisionShapeFullBlock(level, side)
                        && level.getBlockState(side.above()).isAir()) {
                    flat++;
                }
            }
        }
        return !around.isEmpty() && flat * 2 > around.size();
    }

    /**
     * The one-row BENCH crypt: a single row of 3 to 5 bottom smooth stone slabs, each on polished andesite with air
     * above, free-standing at both ends, with no floor flush with it beside (that would be a walkway).
     */
    private static boolean isBench(Level level, List<BlockPos> run) {
        int n = run.size();
        if (n < 3 || n > 5) return false;
        Set<Integer> xs = new HashSet<>();
        Set<Integer> zs = new HashSet<>();
        for (BlockPos p : run) {
            xs.add(p.getX());
            zs.add(p.getZ());
            if (!isLidSlab(level.getBlockState(p)) || !level.getBlockState(p.below()).is(Blocks.POLISHED_ANDESITE)
                    || !level.getBlockState(p.above()).isAir()) {
                return false;
            }
        }
        if (Math.min(xs.size(), zs.size()) != 1) return false;
        Set<BlockPos> cells = new HashSet<>(run);
        for (BlockPos p : run) {
            for (Direction dir : HORIZONTAL) {
                BlockPos side = p.relative(dir);
                if (!cells.contains(side) && level.getBlockState(side).isCollisionShapeFullBlock(level, side)
                        && level.getBlockState(side.above()).isAir()) {
                    return false;
                }
            }
        }
        // Free-standing at both ends: a row that runs wall to wall is a catwalk edge, not a tomb.
        boolean alongX = xs.size() > 1;
        BlockPos lo = run.get(0);
        BlockPos hi = run.get(0);
        for (BlockPos p : run) {
            if (p.getX() + p.getZ() < lo.getX() + lo.getZ()) {
                lo = p;
            }
            if (p.getX() + p.getZ() > hi.getX() + hi.getZ()) {
                hi = p;
            }
        }
        BlockPos endLo = alongX ? lo.offset(-1, 0, 0) : lo.offset(0, 0, -1);
        BlockPos endHi = alongX ? hi.offset(1, 0, 0) : hi.offset(0, 0, 1);
        return !level.getBlockState(endLo).isCollisionShapeFullBlock(level, endLo)
                && !level.getBlockState(endHi).isCollisionShapeFullBlock(level, endHi);
    }

    /**
     * The gold blocks touching a crypt lid or the layers just under and over it (one block out, two down, one up): the
     * golden crypt, which is the prince. {@link #isPrinceCrown} wants air above its gold, so a lid with gold set into its
     * body needs this rule.
     */
    private static List<BlockPos> goldBeside(Level level, List<BlockPos> run) {
        Set<BlockPos> gold = new HashSet<>();
        for (BlockPos p : run) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    for (int dy = -2; dy <= 1; dy++) {
                        BlockPos q = p.offset(dx, dy, dz);
                        if (!gold.contains(q) && level.getBlockState(q).is(Blocks.GOLD_BLOCK)) {
                            gold.add(q.immutable());
                        }
                    }
                }
            }
        }
        return new ArrayList<>(gold);
    }

    /**
     * The box a find's waypoint is drawn as, {minX, minY, minZ, maxX, maxY, maxZ}: its blocks as they stand, down through
     * the layer it stands on and up to the top of its tallest block. The bottom is the layer under the find (legs or
     * body) when more than half its footprint has a block there; the top is the highest shape among its blocks (half a
     * block over bottom slabs, a whole block for double slabs, gold or full blocks).
     */
    public static double[] tombBox(Level level, Found f) {
        // The tomb's lowest slab layer (a gold block beside a lid can sit lower), else its lowest block.
        int baseY = Integer.MAX_VALUE;
        for (BlockPos p : f.blocks()) {
            if (level.getBlockState(p).is(Blocks.SMOOTH_STONE_SLAB)) {
                baseY = Math.min(baseY, p.getY());
            }
        }
        if (baseY == Integer.MAX_VALUE) {
            baseY = f.minY();
        }
        double top = baseY + 0.5;
        Set<Long> footprint = new HashSet<>();
        for (BlockPos p : f.blocks()) {
            if (p.getY() == baseY) {
                footprint.add(BlockPos.asLong(p.getX(), 0, p.getZ()));
            }
            BlockState state = level.getBlockState(p);
            if (state.isAir()) continue;
            var shape = state.getShape(level, p);
            double t = shape.isEmpty() ? p.getY() + 1.0 : p.getY() + shape.max(Direction.Axis.Y);
            top = Math.max(top, t);
        }
        int bottom = baseY;
        int held = 0;
        for (long key : footprint) {
            BlockPos under = new BlockPos(BlockPos.getX(key), baseY - 1, BlockPos.getZ(key));
            if (!level.getBlockState(under).getShape(level, under).isEmpty()) {
                held++;
            }
        }
        if (held * 2 > footprint.size()) {
            bottom = baseY - 1;
        }
        bottom = Math.min(bottom, f.minY());
        return new double[]{f.minX(), bottom, f.minZ(), f.maxX() + 1, top, f.maxZ() + 1};
    }

    private static boolean touchesAny(List<BlockPos> run, Set<BlockPos> others) {
        if (others.isEmpty()) return false;
        for (BlockPos p : run) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (others.contains(p.offset(dx, dy, dz))) return true;
                    }
                }
            }
        }
        return false;
    }

    /** A ring of slabs with redstone blocks inside it on its own layer (Redstone Crypt's centerpiece): a block frame, not a tomb. */
    private static boolean isRedstoneFrame(Level level, List<BlockPos> run) {
        Set<Long> cells = new HashSet<>();
        int y = run.get(0).getY();
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : run) {
            cells.add(BlockPos.asLong(p.getX(), 0, p.getZ()));
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
        }
        for (int x = minX + 1; x < maxX; x++) {
            for (int z = minZ + 1; z < maxZ; z++) {
                if (!cells.contains(BlockPos.asLong(x, 0, z)) && level.getBlockState(new BlockPos(x, y, z)).is(Blocks.REDSTONE_BLOCK)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Connected groups: horizontal neighbors only for a slab lid (one layer), all six for a prince. */
    private static List<List<BlockPos>> groups(Set<BlockPos> cells, boolean horizontalOnly) {
        List<List<BlockPos>> out = new ArrayList<>();
        Set<BlockPos> left = new HashSet<>(cells);
        while (!left.isEmpty()) {
            BlockPos seed = left.iterator().next();
            left.remove(seed);
            List<BlockPos> group = new ArrayList<>();
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            queue.add(seed);
            while (!queue.isEmpty()) {
                BlockPos here = queue.poll();
                group.add(here);
                for (Direction dir : horizontalOnly ? HORIZONTAL : Direction.values()) {
                    BlockPos next = here.relative(dir);
                    if (left.remove(next)) {
                        queue.add(next);
                    }
                }
            }
            out.add(group);
        }
        return out;
    }

    private static Found found(Type type, List<BlockPos> blocks) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        BlockPos anchor = null;
        for (BlockPos p : blocks) {
            minX = Math.min(minX, p.getX());
            minY = Math.min(minY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX());
            maxY = Math.max(maxY, p.getY());
            maxZ = Math.max(maxZ, p.getZ());
            if (anchor == null || p.getX() < anchor.getX()
                    || (p.getX() == anchor.getX() && (p.getZ() < anchor.getZ()
                    || (p.getZ() == anchor.getZ() && p.getY() < anchor.getY())))) {
                anchor = p;
            }
        }
        return new Found(type, anchor, List.copyOf(blocks), minX, minY, minZ, maxX, maxY, maxZ);
    }
}
