package com.killer560.hub.roomsim;

import com.killer560.hub.livemap.DungeonLayout;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The prince: a golden crypt that already exists in specific rooms, found by scanning the pasted floor (never built).
 * Each becomes a prince that can be blown once for a crypt and a zombie; a floor with none has none. Signatures: gold
 * touching a smooth stone slab (a plinth), a sea lantern walled in polished andesite, a smooth stone lid, an obsidian
 * top. Gold alone is no signature (decoration in nearly every room). Skull's prince matches none of them.
 */
public final class SimPrince {

    /** The plinth's two blocks: a gold crown with a smooth stone slab beside it. */
    private static final net.minecraft.world.level.block.Block CROWN = Blocks.GOLD_BLOCK;
    private static final net.minecraft.world.level.block.Block PLINTH = Blocks.SMOOTH_STONE_SLAB;

    /**
     * Second signature: a sea lantern with polished andesite on all four horizontal sides (a 3x3 ring, Leaves). Looser
     * ("andesite anywhere beside a lantern") matches 23 rooms. A crown needs air above it ({@code CryptScanner.isPrinceCrown}),
     * which excludes Stairs' carpeted lantern and Pirate's tables, so Leaves is the only lantern prince.
     */
    private static final net.minecraft.world.level.block.Block LANTERN = Blocks.SEA_LANTERN;
    private static final net.minecraft.world.level.block.Block LANTERN_WALL = Blocks.POLISHED_ANDESITE;

    /**
     * Third signature: a lid of full smooth stone ringed by bottom smooth stone slabs (Big Red Flag): a connected run of 2
     * to {@value #LID_MAX} lid blocks, air above each, every horizontal neighbor a lid block or a bottom slab. The lid and
     * its ring are the prince's blocks.
     */
    private static final net.minecraft.world.level.block.Block LID = Blocks.SMOOTH_STONE;

    /**
     * Fourth signature: obsidian with air above and a bottom smooth stone slab beside it
     * ({@code CryptScanner.obsidianPrince}): a raised tomb (Supertall's two, Withermancer, Grass Ruin, Pirate, Waterfall).
     * Obsidian alone is the gold-alone trap again (12 rooms hold it); the slab makes it a tomb.
     */
    private static final net.minecraft.world.level.block.Block OBSIDIAN = Blocks.OBSIDIAN;

    /** Which prince each block belongs to - a floor can hold more than one. */
    private static final Map<BlockPos, Integer> BLOCKS = new HashMap<>();

    /** Princes already blown, by index, so each scores once and only once. */
    private static final Set<Integer> CLAIMED = new HashSet<>();

    /** Where each prince is, for the build log and for tests. */
    private static final List<BlockPos> PRINCES = new ArrayList<>();

    /** The prince point is once per run, not per prince: every prince still opens, only the first scores. */
    private static boolean scored;

    private SimPrince() {
    }

    public static void reset() {
        BLOCKS.clear();
        CLAIMED.clear();
        PRINCES.clear();
        scored = false;
    }

    /** Where the first prince on this floor is, or null when the floor has none. */
    public static BlockPos position() { return PRINCES.isEmpty() ? null : PRINCES.get(0); }

    /** Where every prince on this floor is (one block of each), for the build log and for tests. */
    public static List<BlockPos> positions() { return new ArrayList<>(PRINCES); }

    /** How many princes this floor has. Usually none, occasionally one. */
    public static int count() { return PRINCES.size(); }

    /** How many blocks all of this floor's princes are made of, for the build log and for tests. */
    public static int size() { return BLOCKS.size(); }

    /** Whether a block is part of a prince that has not been blown yet. */
    public static boolean isPrince(BlockPos pos) {
        Integer which = BLOCKS.get(pos);
        return which != null && !CLAIMED.contains(which);
    }

    /** Whether a block is part of any prince, blown or not - so its slabs are never also counted as a crypt. */
    public static boolean isPart(BlockPos pos) { return BLOCKS.containsKey(pos); }

    /** Every block of the prince containing {@code pos}, or nothing when it is not a prince block. */
    public static List<BlockPos> blocksOf(BlockPos pos) {
        Integer which = BLOCKS.get(pos);
        List<BlockPos> out = new ArrayList<>();
        if (which == null) return out;
        for (Map.Entry<BlockPos, Integer> e : BLOCKS.entrySet()) {
            if (e.getValue().equals(which)) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    /**
     * What else goes when the prince containing {@code pos} is opened: any player head touching a prince block (all 26
     * neighbors) and the layer directly under the footprint, minus what a blast never takes (air, block entities other
     * than a head, bedrock, barriers, levers). Asked before anything is broken.
     */
    public static List<BlockPos> extrasOf(ServerLevel level, BlockPos pos) {
        List<BlockPos> blocks = blocksOf(pos);
        Set<BlockPos> out = new java.util.LinkedHashSet<>();
        if (blocks.isEmpty()) return new ArrayList<>(out);
        Set<BlockPos> own = new HashSet<>(blocks);
        int minY = Integer.MAX_VALUE;
        for (BlockPos b : blocks) {
            minY = Math.min(minY, b.getY());
        }
        for (BlockPos b : blocks) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos n = b.offset(dx, dy, dz);
                        if (!own.contains(n) && isHead(level.getBlockState(n))) {
                            out.add(n.immutable());
                        }
                    }
                }
            }
        }
        for (BlockPos b : blocks) {
            BlockPos under = new BlockPos(b.getX(), minY - 1, b.getZ());
            var state = level.getBlockState(under);
            if (own.contains(under) || state.isAir() || (state.hasBlockEntity() && !isHead(state))
                    || state.is(Blocks.BEDROCK) || state.is(Blocks.BARRIER) || state.is(Blocks.LEVER)) {
                continue;
            }
            out.add(under);
        }
        return new ArrayList<>(out);
    }

    /** How far below the lowest smooth stone of a tomb its body may still reach before the floor. */
    private static final int TOMB_DESCENT = 2;

    /** A ceiling on one tomb, so a smooth stone floor can never turn a prince into a crater. */
    private static final int TOMB_MAX = 256;

    /**
     * Everything the prince containing {@code pos} is made of: its blocks, its whole tomb and {@link #extrasOf}. The tomb
     * is the smooth stone / slab joined to the prince (six-way, within 2 across and 3 below); every layer of that footprint
     * from the top down is taken until a fully solid layer (the floor) below the lowest smooth stone, at most
     * {@value #TOMB_DESCENT} layers below it. Never takes what a blast never takes (air, non-head block entities,
     * bedrock, barriers, levers, soul lanterns).
     */
    public static List<BlockPos> tombOf(ServerLevel level, BlockPos pos) {
        List<BlockPos> blocks = blocksOf(pos);
        Set<BlockPos> out = new java.util.LinkedHashSet<>(blocks);
        if (blocks.isEmpty()) return new ArrayList<>(out);
        int bx0 = Integer.MAX_VALUE, bx1 = Integer.MIN_VALUE, bz0 = Integer.MAX_VALUE, bz1 = Integer.MIN_VALUE;
        int by0 = Integer.MAX_VALUE, by1 = Integer.MIN_VALUE;
        for (BlockPos b : blocks) {
            bx0 = Math.min(bx0, b.getX());
            bx1 = Math.max(bx1, b.getX());
            bz0 = Math.min(bz0, b.getZ());
            bz1 = Math.max(bz1, b.getZ());
            by0 = Math.min(by0, b.getY());
            by1 = Math.max(by1, b.getY());
        }
        // The smooth stone skin joined to the prince.
        Set<BlockPos> skin = new HashSet<>(blocks);
        ArrayDeque<BlockPos> queue = new ArrayDeque<>(blocks);
        while (!queue.isEmpty() && skin.size() < TOMB_MAX) {
            BlockPos here = queue.poll();
            for (Direction dir : Direction.values()) {
                BlockPos next = here.relative(dir).immutable();
                if (skin.contains(next) || next.getX() < bx0 - 2 || next.getX() > bx1 + 2 || next.getZ() < bz0 - 2
                        || next.getZ() > bz1 + 2 || next.getY() < by0 - 3 || next.getY() > by1) {
                    continue;
                }
                var state = level.getBlockState(next);
                if (state.is(LID) || state.is(PLINTH)) {
                    skin.add(next);
                    queue.add(next);
                }
            }
        }
        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        int top = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
        for (BlockPos b : skin) {
            x0 = Math.min(x0, b.getX());
            x1 = Math.max(x1, b.getX());
            z0 = Math.min(z0, b.getZ());
            z1 = Math.max(z1, b.getZ());
            top = Math.max(top, b.getY());
            low = Math.min(low, b.getY());
        }
        for (int y = top; y >= low - TOMB_DESCENT && out.size() < TOMB_MAX; y--) {
            boolean solid = true;
            List<BlockPos> layer = new ArrayList<>();
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    var state = level.getBlockState(p);
                    if (state.isAir()) {
                        solid = false;
                        continue;
                    }
                    if ((state.hasBlockEntity() && !isHead(state)) || state.is(Blocks.BEDROCK)
                            || state.is(Blocks.BARRIER) || state.is(Blocks.LEVER) || state.is(Blocks.SOUL_LANTERN)) {
                        continue;
                    }
                    layer.add(p);
                }
            }
            if (y < low && solid) {
                break;   // the floor
            }
            out.addAll(layer);
        }
        out.addAll(extrasOf(level, pos));
        out.addAll(andesiteRing(level, out));
        return new ArrayList<>(out);
    }

    /** Every polished andesite block touching the tomb (all 26 ways), one ring deep, never a flood: a blown prince takes it too. */
    private static List<BlockPos> andesiteRing(ServerLevel level, Set<BlockPos> tomb) {
        Set<BlockPos> ring = new java.util.LinkedHashSet<>();
        for (BlockPos b : tomb) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        BlockPos n = b.offset(dx, dy, dz);
                        if (!tomb.contains(n) && level.getBlockState(n).is(LANTERN_WALL)) {
                            ring.add(n.immutable());
                        }
                    }
                }
            }
        }
        return new ArrayList<>(ring);
    }

    /** Every block of every unblown prince whose {@link #tombOf} has a block satisfying {@code inReach}: one Superboom in reach opens the whole tomb. */
    public static List<BlockPos> tombsInReach(ServerLevel level, BlockPos near,
                                              java.util.function.Predicate<BlockPos> inReach) {
        Set<BlockPos> out = new java.util.LinkedHashSet<>();
        scanNear(level, near);
        for (int i = 0; i < PRINCES.size(); i++) {
            BlockPos seed = PRINCES.get(i);
            // Nearby only: reading a far tomb could load its chunk.
            if (CLAIMED.contains(i) || Math.abs(seed.getX() - near.getX()) > 24 || Math.abs(seed.getZ() - near.getZ()) > 24
                    || Math.abs(seed.getY() - near.getY()) > 24) {
                continue;
            }
            List<BlockPos> tomb = tombOf(level, seed);
            for (BlockPos b : tomb) {
                if (inReach.test(b)) {
                    out.addAll(tomb);
                    break;
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static boolean isHead(net.minecraft.world.level.block.state.BlockState state) {
        return state.is(Blocks.PLAYER_HEAD) || state.is(Blocks.PLAYER_WALL_HEAD);
    }

    /** Marks the prince containing this block as blown; true only the first time, so its zombie appears once. */
    public static boolean blow(BlockPos pos) {
        Integer which = BLOCKS.get(pos);
        return which != null && CLAIMED.add(which);
    }

    /** Takes the run's single prince point: true exactly once per run. */
    public static boolean takeScore() {
        if (scored) return false;
        scored = true;
        return true;
    }

    /** Whether the run has already taken its prince point. For tests. */
    public static boolean hasScored() { return scored; }

    /**
     * Finds the princes in a pasted floor and returns how many. Sections whose palette holds no signature block are
     * skipped (the grid is ~3M blocks), and only already-loaded chunks are read: force-loading the grid froze the client.
     */
    public static int scan(ServerLevel level) {
        reset();
        List<BlockPos> crowns = new ArrayList<>();
        Set<BlockPos> lidChecked = new HashSet<>();
        Set<BlockPos> brazierChecked = new HashSet<>();
        BlockPos min = DungeonLayout.cellCenter(0);
        BlockPos max = DungeonLayout.cellCenter(DungeonLayout.GRID * DungeonLayout.GRID - 1);
        int x0 = Math.min(min.getX(), max.getX()) - RoomLibrary.TILE;
        int x1 = Math.max(min.getX(), max.getX()) + RoomLibrary.TILE;
        int z0 = Math.min(min.getZ(), max.getZ()) - RoomLibrary.TILE;
        int z1 = Math.max(min.getZ(), max.getZ()) + RoomLibrary.TILE;
        for (int cx = x0 >> 4; cx <= (x1 >> 4); cx++) {
            for (int cz = z0 >> 4; cz <= (z1 >> 4); cz++) {
                if (!level.hasChunk(cx, cz)) continue;
                var chunk = level.getChunk(cx, cz);
                var sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    var section = sections[i];
                    if (section == null || section.hasOnlyAir()
                            || !section.maybeHas(st -> st.is(CROWN) || st.is(LANTERN) || st.is(LID) || st.is(OBSIDIAN)
                                    || st.is(PLINTH))) {
                        continue;
                    }
                    int baseY = chunk.getSectionYFromSectionIndex(i) << 4;
                    if (baseY + 15 < SimAltitude.minWorldY() || baseY > SimAltitude.maxWorldY()) continue;
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            for (int ly = 0; ly < 16; ly++) {
                                var state = section.getBlockState(lx, ly, lz);
                                BlockPos at = new BlockPos((cx << 4) + lx, baseY + ly, (cz << 4) + lz);
                                collectCrown(level, state, at, lidChecked, brazierChecked, crowns);
                            }
                        }
                    }
                }
            }
        }

        group(crowns);
        return PRINCES.size();
    }

    /** One prince per connected run of crown blocks; blocks already part of a known prince are left alone. */
    private static void group(List<BlockPos> crowns) {
        Set<BlockPos> unassigned = new HashSet<>();
        for (BlockPos c : crowns) {
            if (!BLOCKS.containsKey(c)) {
                unassigned.add(c.immutable());
            }
        }
        while (!unassigned.isEmpty()) {
            BlockPos seed = unassigned.iterator().next();
            int index = PRINCES.size();
            PRINCES.add(seed);
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            queue.add(seed);
            unassigned.remove(seed);
            BLOCKS.put(seed, index);
            while (!queue.isEmpty()) {
                BlockPos here = queue.poll();
                for (Direction dir : Direction.values()) {
                    BlockPos next = here.relative(dir);
                    if (unassigned.remove(next)) {
                        BLOCKS.put(next, index);
                        queue.add(next);
                    }
                }
            }
        }
    }

    /** Blocks around a Superboom asked again for a prince the floor scan did not register. */
    static final int NEAR_SCAN = 8;

    /**
     * The signatures of {@link #scan} asked of the {@value #NEAR_SCAN}-block cube round {@code center}, before every
     * Superboom decides what it opens (the floor scan reads only loaded chunks and can miss one). Known princes are left
     * as they are; returns how many new ones were found.
     */
    public static int scanNear(ServerLevel level, BlockPos center) {
        int before = PRINCES.size();
        List<BlockPos> crowns = new ArrayList<>();
        Set<BlockPos> lidChecked = new HashSet<>();
        Set<BlockPos> brazierChecked = new HashSet<>();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int dx = -NEAR_SCAN; dx <= NEAR_SCAN; dx++) {
            for (int dy = -NEAR_SCAN; dy <= NEAR_SCAN; dy++) {
                for (int dz = -NEAR_SCAN; dz <= NEAR_SCAN; dz++) {
                    at.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
                    if (BLOCKS.containsKey(at) || !level.isLoaded(at)) continue;
                    var state = level.getBlockState(at);
                    BlockPos p = at.immutable();
                    collectCrown(level, state, p, lidChecked, brazierChecked, crowns);
                }
            }
        }
        group(crowns);
        int found = PRINCES.size() - before;
        if (found > 0) {
            com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                    "Sim prince: {} more found near {} at the Superboom (the floor scan had missed it)", found,
                    center.toShortString());
        }
        return found;
    }

    /** One block of the prince scan: whatever part of a prince structure {@code state} is, its crown blocks join {@code crowns}. */
    private static void collectCrown(ServerLevel level, net.minecraft.world.level.block.state.BlockState state, BlockPos at,
                                     Set<BlockPos> lidChecked, Set<BlockPos> brazierChecked, List<BlockPos> crowns) {
        if (state.is(CROWN)) {
            if (onAPlinth(level, at)) {
                crowns.add(at);
            }
        } else if (state.is(LID)) {
            if (lidChecked.add(at)) {
                ringedLid(level, at, lidChecked, crowns);
            }
        } else if (state.is(OBSIDIAN)) {
            if (lidChecked.add(at)) {
                obsidianTop(level, at, lidChecked, crowns);
            }
        } else if (state.is(PLINTH)) {
            if (lidChecked.add(at)) {
                sarcophagus(level, at, lidChecked, crowns);
            }
            if (brazierChecked.add(at)) {
                braziers(level, at, brazierChecked, crowns);
            }
        } else if (state.is(LANTERN) && walledIn(level, at)) {
            // The lantern and its ring, so a Superboom aimed at any face finds a prince block.
            crowns.add(at);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    BlockPos ring = at.offset(dx, 0, dz);
                    if (level.getBlockState(ring).is(LANTERN_WALL)) {
                        crowns.add(ring);
                    }
                }
            }
        }
    }

    /** The {@link #LID} rule, asked of {@code CryptScanner} so the sim and Secret Waypoints cannot disagree. */
    private static void ringedLid(ServerLevel level, BlockPos start, Set<BlockPos> checked, List<BlockPos> crowns) {
        crowns.addAll(com.killer560.hub.secretwaypoints.CryptScanner.lidPrince(level, start, checked));
    }

    /** The {@link #OBSIDIAN} rule, asked of {@code CryptScanner} for the same reason as {@link #ringedLid}. */
    private static void obsidianTop(ServerLevel level, BlockPos start, Set<BlockPos> checked, List<BlockPos> crowns) {
        crowns.addAll(com.killer560.hub.secretwaypoints.CryptScanner.obsidianPrince(level, start, checked));
    }

    /** The {@link #SARCOPHAGUS} rule, asked of {@code CryptScanner} for the same reason as {@link #ringedLid}. */
    private static void sarcophagus(ServerLevel level, BlockPos start, Set<BlockPos> checked, List<BlockPos> crowns) {
        crowns.addAll(com.killer560.hub.secretwaypoints.CryptScanner.sarcophagusPrince(level, start, checked));
    }

    /** The brazier rule (a crypt lid between two braziers on anvils), asked of {@code CryptScanner.brazierPrince}. */
    private static void braziers(ServerLevel level, BlockPos start, Set<BlockPos> checked, List<BlockPos> crowns) {
        crowns.addAll(com.killer560.hub.secretwaypoints.CryptScanner.brazierPrince(level, start, checked));
    }

    /** Whether a sea lantern is walled in by polished andesite on all four sides ({@link #LANTERN}); asked of {@code CryptScanner}. */
    private static boolean walledIn(ServerLevel level, BlockPos at) {
        return com.killer560.hub.secretwaypoints.CryptScanner.isPrinceCrown(level, at);
    }

    /** Whether a gold block has a smooth stone slab beside it (the plinth); same source as {@link #walledIn}. */
    private static boolean onAPlinth(ServerLevel level, BlockPos at) {
        return com.killer560.hub.secretwaypoints.CryptScanner.isPrinceCrown(level, at);
    }
}
