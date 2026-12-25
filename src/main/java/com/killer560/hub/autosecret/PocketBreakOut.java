package com.killer560.hub.autosecret;

import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.autoroutes.RouteExecutor;
import com.killer560.hub.dungeonbreaker.BreakerCharges;
import com.killer560.hub.dungeonbreaker.BreakerGuard;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.EtherSearch;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.util.BlockHits;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.BoomTap;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModScreens;
import com.killer560.hub.util.ServerLag;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * The way out of a closed pocket (melon-pocket-1201, his yes 12-01: Melon's blood/mob spot can be a cavity no warp
 * leaves). Auto Secret has already tried what a look can do (the warp chain, the walk out of a post, the warp back);
 * when he still stands in a sealed cavity it opens the thinnest spot of its shell: the Dungeon Breaker when he carries it
 * with charges, else a Superboom. The run decides again the tick the block is gone, and the planner finds the warps
 * through the hole. The spot is picked by the warp it makes way for (buttons-strand-1202: the Buttons hall, 603 cells with
 * 1-thick logs 8 blocks from where his route ends, was "a room" and had no thin wall in reach): a sneaking look from some
 * stand in the cavity that, with up to {@link #MAX_WALLS} blocks gone, lands outside it; when that stand is not his own he
 * warps onto it first ({@link #moveTo}). The dig goes through {@link RouteExecutor#digBlock} (Auto Routes' own breaker packets, behind the movement
 * packet's head) and the boom through {@link RouteExecutor#sendBoomTap}; the body turns a tick first, the hotbar swap
 * goes through {@link HotbarSelect}.
 */
final class PocketBreakOut {

    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");
    private static final BodyAim BODY = new BodyAim(() -> { });
    /** A cavity with more cells than this is a room, not a pocket. */
    private static final int MAX_POCKET = 4000;
    /** Stands of the cavity tried, nearest first, and the blocks a way out may cost. */
    private static final int MAX_STANDS = 128;
    private static final int MAX_WALLS = 3;
    /** Client thread time one tick of the search may take, and the looks (of nine a block) that make a hole good enough. */
    private static final long SEARCH_NANOS = 3_000_000L;
    private static final int GOOD_LOOKS = 4;
    /** Digs or taps on the one block before it is given up; a Superboom the server refused is not counted. */
    private static final int MAX_SENDS = 3;
    /** Pocket exits tried in one run. */
    private static final int MAX_RUNS = 6;
    /** Ticks one break-out may take in all. */
    private static final int MAX_TICKS = 200;
    private static final double REACH = 4.4;

    static final int DONE_NOT = 0;
    static final int DONE_DECIDE = 1;
    static final int DONE_FAILED = 2;
    /** The way out opens from another stand: warp onto {@link #moveTo} first. */
    static final int DONE_MOVE = 3;

    private static boolean active;
    private static int runs;
    private static int started;
    private static int ticks;
    private static BlockPos wall;
    /** What is still to open behind {@link #wall}. */
    private static final ArrayDeque<BlockPos> behind = new ArrayDeque<>();
    /** The feet block he must stand on first; null once he does. */
    private static BlockPos moveTo;
    /** Blocks that would not open and stands no warp reached, this run. */
    private static final Set<BlockPos> refused = new HashSet<>();
    private static boolean breaker;
    /** The look for the way out while it goes on, else null. */
    private static Search search;
    private static int most;
    /** Where the last search found nothing, and the pocket's size then. */
    private static BlockPos nothingFrom;
    private static int nothingCells;
    private static int sends;
    /** Ticks since the last send while its answer is awaited, else -1. */
    private static int waiting = -1;
    private static long lag;

    private PocketBreakOut() {}

    static boolean active() { return active; }

    /** Break-outs started (testkit). */
    static int started() { return started; }

    /** A new run of Auto Secret. */
    static void reset() {
        end(Minecraft.getInstance().player, "reset");
        runs = 0;
        moveTo = null;
        refused.clear();
        nothingFrom = null;
    }

    /** The feet block to warp onto before the digging ({@link #DONE_MOVE}), or null. */
    static BlockPos moveTo() { return moveTo; }

    /** The warp onto {@link #moveTo} ended: the digging starts when he stands there. False when nothing was waiting. */
    static boolean landed(LocalPlayer p) {
        if (moveTo == null || p == null) {
            return false;
        }
        boolean there = p.blockPosition().equals(moveTo);
        if (!there) {
            refused.add(moveTo);
        }
        moveTo = null;
        active = there;
        return there;
    }

    private static boolean open(Level level, BlockPos b) {
        return level.getBlockState(b).getCollisionShape(level, b).isEmpty();
    }

    /** Whether another pocket exit may still be tried this run, with a tool for it. */
    static boolean canTry(LocalPlayer p) {
        return !active && runs < MAX_RUNS && (breakerSlot(p) >= 0 || ItemIdentity.superboomSlot(p) >= 0);
    }

    /** Starts the break-out (its search first) when he stands in a sealed pocket with a tool for it. False otherwise. */
    static boolean begin(Minecraft mc) {
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (p == null || level == null || active || runs >= MAX_RUNS || !p.onGround()) {
            return false;
        }
        boolean hasBreaker = breakerSlot(p) >= 0;
        if (!hasBreaker && ItemIdentity.superboomSlot(p) < 0) {
            return false;
        }
        if (moveTo != null) {
            if (!p.blockPosition().equals(moveTo)) {
                refused.add(moveTo);   // the warp onto it failed
            }
            moveTo = null;
        }
        LongOpenHashSet pocket = new LongOpenHashSet();
        List<BlockPos> cells = new ArrayList<>();   // the flood's queue, and every cell of the pocket after it
        BlockPos start = p.blockPosition();
        pocket.add(start.asLong());
        cells.add(start);
        Map<BlockPos, Boolean> shell = new HashMap<>();   // the blocks around it -> thin enough to open
        for (int i = 0; i < cells.size(); i++) {
            for (Direction d : Direction.values()) {
                BlockPos n = cells.get(i).relative(d);
                if (!pocket.contains(n.asLong()) && open(level, n)) {
                    pocket.add(n.asLong());
                    cells.add(n);
                    if (cells.size() > MAX_POCKET) {
                        return false;   // a room: not a closed pocket
                    }
                }
            }
        }
        for (BlockPos c : cells) {
            for (Direction d : Direction.values()) {
                BlockPos w = c.relative(d);
                if (!pocket.contains(w.asLong()) && !Boolean.TRUE.equals(shell.get(w))) {
                    shell.put(w, thin(level, pocket, w, d));
                }
            }
        }
        List<BlockPos> thin = shell.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey).sorted().toList();
        List<BlockPos> stands = new ArrayList<>();
        for (BlockPos c : cells) {
            if (!c.equals(start) && !refused.contains(c) && TeleportUtils.landable(c.below())) {
                stands.add(c);
            }
        }
        stands.sort(Comparator.comparingDouble((BlockPos c) -> c.distSqr(start)).thenComparing(Comparator.naturalOrder()));
        stands.add(0, start);
        most = hasBreaker ? Math.min(MAX_WALLS, BreakerCharges.charges(p.getInventory().getItem(breakerSlot(p)))) : MAX_WALLS;
        if (start.equals(nothingFrom) && cells.size() == nothingCells) {
            return false;   // searched already, and the pocket is as it was
        }
        search = new Search(start, pocket, thin, stands.subList(0, Math.min(stands.size(), MAX_STANDS)), TeleportUtils.grid(level),
                ClearExecutor.hopRange());
        breaker = hasBreaker;
        active = true;
        ticks = 0;
        return true;
    }

    /** The last {@link #beginWall} found the wall but he carries no Superboom. */
    static boolean lackedBoom;

    /**
     * Starts the Superboom on the cracked-stone-brick wall that seals {@code goal} (a start node's feet block) off from
     * him (boomwall-1203: Silver Sword's start node sits behind one, and a warp can only land near it). False, and
     * nothing touched, when the goal is open to him, is not a closed pocket, no block of its shell is cracked brick in
     * his reach, or he carries no Superboom.
     */
    static boolean beginWall(Minecraft mc, BlockPos goal) {
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (p == null || level == null || active || runs >= MAX_RUNS || !p.onGround() || !open(level, goal)) {
            LOGGER.info("[AutoSecret] wall check: no - active {} runs {} ground {} goalOpen {} goal {} state {} above {} below {} me {}", active, runs,
                    p != null && p.onGround(), level != null && open(level, goal), goal,
                    level == null ? null : level.getBlockState(goal), level == null ? null : level.getBlockState(goal.above()),
                    level == null ? null : level.getBlockState(goal.below()), p == null ? null : p.blockPosition());
            return false;
        }
        lackedBoom = false;
        LongOpenHashSet pocket = new LongOpenHashSet();
        List<BlockPos> cells = new ArrayList<>();
        pocket.add(goal.asLong());
        cells.add(goal);
        Vec3 eye = p.getEyePosition();
        Set<BlockPos> shell = new HashSet<>();   // the cracked bricks against the pocket
        for (int i = 0; i < cells.size(); i++) {
            for (Direction d : Direction.values()) {
                BlockPos n = cells.get(i).relative(d);
                if (pocket.contains(n.asLong())) {
                    continue;
                }
                if (open(level, n)) {
                    pocket.add(n.asLong());
                    cells.add(n);
                    if (cells.size() > MAX_POCKET || n.equals(p.blockPosition())) {
                        LOGGER.info("[AutoSecret] wall check: no - pocket open to him or a room: {} cells at {}", cells.size(), n);
                        return false;   // open to him, or a room
                    }
                } else if (level.getBlockState(n).is(Blocks.CRACKED_STONE_BRICKS)) {
                    shell.add(n.immutable());
                }
            }
        }
        // The wall is the cracked bricks joined to the shell, up to its thickness; the tap goes on the one he can see.
        Set<BlockPos> wallBlocks = new HashSet<>(shell);
        for (int layer = 1; layer < MAX_WALLS; layer++) {
            for (BlockPos w : List.copyOf(wallBlocks)) {
                for (Direction d : Direction.values()) {
                    BlockPos n = w.relative(d);
                    if (!pocket.contains(n.asLong()) && level.getBlockState(n).is(Blocks.CRACKED_STONE_BRICKS)) {
                        wallBlocks.add(n);
                    }
                }
            }
        }
        BlockPos best = null;
        for (BlockPos w : wallBlocks) {
            if (!refused.contains(w) && BlockHits.boxDistanceSq(eye, w) <= REACH * REACH
                    && BlockHits.exposedSurface(level, w, eye) != null
                    && (best == null || BlockHits.boxDistanceSq(eye, w) < BlockHits.boxDistanceSq(eye, best))) {
                best = w;
            }
        }
        LOGGER.info("[AutoSecret] wall check: pocket {} cells, shell {}, wallBlocks {}, best {}", pocket.size(), shell.size(), wallBlocks.size(), best);
        boolean boom = ItemIdentity.superboomSlot(p) >= 0;
        moveTo = null;
        if (best == null && boom) {
            best = wallFrom(level, p, pocket, wallBlocks);   // none of it shows from here (he landed beside it): warp to where it does
        }
        lackedBoom = best != null && !boom;
        if (best == null || lackedBoom) {
            moveTo = null;
            return false;
        }
        runs++;
        started++;
        behind.clear();
        shell.remove(best);
        behind.addAll(shell.stream().sorted().toList());   // what the wall's own blast leaves of the bricks against the pocket
        wall = best;
        breaker = false;
        search = null;
        sends = 0;
        ticks = 0;
        waiting = -1;
        active = moveTo == null;   // else the warp onto the stand comes first ({@link #landed})
        LOGGER.info("[AutoSecret] start node {} is shut in by a cracked-brick wall: Superboom on {} from {} (pocket of {} cell(s))",
                goal.toShortString(), best.toShortString(), moveTo == null ? "here" : moveTo.toShortString(), pocket.size());
        return true;
    }

    /** The wall block that shows from a cell next to it, and (in {@link #moveTo}) that cell: the nearest to him; null if none. */
    private static BlockPos wallFrom(Level level, LocalPlayer p, LongOpenHashSet pocket, Set<BlockPos> wallBlocks) {
        BlockPos stand = null;
        BlockPos block = null;
        for (BlockPos w : wallBlocks) {
            for (Direction d : Direction.values()) {
                BlockPos n = w.relative(d);
                for (int dy = 0; dy <= 2 && !pocket.contains(n.asLong()) && open(level, n); dy++) {
                    BlockPos c = n.below(dy);
                    if (refused.contains(c) || pocket.contains(c.asLong()) || !open(level, c) || !open(level, c.above())
                            || !TeleportUtils.landable(c.below())) {
                        continue;
                    }
                    Vec3 eye = new Vec3(c.getX() + 0.5, c.getY() + p.getEyeHeight(), c.getZ() + 0.5);
                    if (BlockHits.boxDistanceSq(eye, w) <= REACH * REACH && BlockHits.exposedSurface(level, w, eye) != null
                            && (stand == null || c.distSqr(p.blockPosition()) < stand.distSqr(p.blockPosition()))) {
                        stand = c.immutable();
                        block = w;
                    }
                }
            }
        }
        moveTo = stand;
        return block;
    }

    /** The look for the way out, a few ms a tick: every stand for one block to open, then for two, then three. */
    private static final class Search {
        final BlockPos start;
        final LongOpenHashSet pocket;
        final List<BlockPos> thin;
        final List<BlockPos> stands;
        final EtherSearch.Grid grid;
        final double range;
        int next;
        int walls = 1;
        int searchTicks;
        long nanos;
        Way best;

        Search(BlockPos start, LongOpenHashSet pocket, List<BlockPos> thin, List<BlockPos> stands, EtherSearch.Grid grid,
                double range) {
            this.start = start;
            this.pocket = pocket;
            this.thin = thin;
            this.stands = stands;
            this.grid = grid;
            this.range = range;
        }

        /** One tick's share; true once it is over ({@link #best} null: nothing opens the pocket). */
        boolean step(Level level, Vec3 at) {
            long t0 = System.nanoTime();
            searchTicks++;
            boolean over = false;
            while (!over && System.nanoTime() - t0 < SEARCH_NANOS) {
                BlockPos c = stands.get(next++);
                Way w = wayFrom(level, this, c, c.equals(start) ? at : Vec3.atBottomCenterOf(c));
                if (w != null && (best == null || w.looks > best.looks)) {
                    best = w;
                }
                if (best != null && best.looks >= GOOD_LOOKS) {
                    over = true;
                } else if (next == stands.size()) {
                    next = 0;
                    // A hole only one look goes through is little use to the planner: kept, but a block more may do better.
                    over = best != null && best.looks > 1 || ++walls > most;
                }
            }
            nanos += System.nanoTime() - t0;
            return over;
        }
    }

    /** The blocks to open from a stand, and how many of the looks tried go out through them. */
    private record Way(BlockPos stand, List<BlockPos> walls, int looks) {}

    /** The search's share of this tick; the tick's answer while it goes on or ended without a dig from here, else -1. */
    private static int searchTick(LocalPlayer p, Level level) {
        Search s = search;
        if (!p.blockPosition().equals(s.start)) {
            end(p, "he moved off " + s.start.toShortString() + " while it looked for a way out");
            return DONE_FAILED;
        }
        if (!s.step(level, p.position())) {
            return DONE_NOT;
        }
        search = null;
        String took = String.format(java.util.Locale.ROOT, "%.1f ms over %d tick(s)", s.nanos / 1e6, s.searchTicks);
        if (s.best == null) {
            nothingFrom = s.start;
            nothingCells = s.pocket.size();
            end(p, "pocket of " + s.pocket.size() + " cell(s) at " + s.start.toShortString() + ": no wall block opens it, " + took);
            return DONE_FAILED;
        }
        runs++;
        started++;
        behind.clear();
        behind.addAll(s.best.walls);
        wall = behind.poll();
        sends = 0;
        ticks = 0;
        waiting = -1;
        moveTo = s.best.stand.equals(s.start) ? null : s.best.stand;
        LOGGER.info("[AutoSecret] no warp leaves {}: a closed pocket of {} cell(s) - opening {} with the {} from {} ({} look(s), {})",
                s.start.toShortString(), s.pocket.size(), s.best.walls.stream().map(BlockPos::toShortString).toList(),
                breaker ? "Dungeon Breaker" : "Superboom", moveTo == null ? "here" : moveTo.toShortString(), s.best.looks, took);
        if (moveTo != null) {
            active = false;   // the warp onto the stand first ({@link #landed})
            return DONE_MOVE;
        }
        return -1;
    }

    /**
     * The {@code s.walls} blocks whose opening gives the most sneaking looks from {@code feet} a landing outside the pocket;
     * null when there are none. Never a block under him.
     */
    private static Way wayFrom(Level level, Search s, BlockPos stand, Vec3 feet) {
        Map<List<BlockPos>, Integer> ways = new HashMap<>();
        Vec3 dig = feet.add(0, 1.62, 0);
        Vec3 eye = feet.add(0, TeleportUtils.sneakEye(), 0);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (BlockPos aim : s.thin) {
            if (BlockHits.boxDistanceSq(dig, aim) > REACH * REACH) {
                continue;
            }
            for (int i = 0; i < 9; i++) {   // its middle and toward each corner
                Vec3 look = i == 8 ? Vec3.atCenterOf(aim).subtract(eye).normalize() : new Vec3(aim.getX()
                        + ((i & 1) == 0 ? 0.2 : 0.8), aim.getY() + ((i & 2) == 0 ? 0.2 : 0.8), aim.getZ()
                        + ((i & 4) == 0 ? 0.2 : 0.8)).subtract(eye).normalize();
                List<BlockPos> walls = new ArrayList<>(MAX_WALLS);
                long last = Long.MIN_VALUE;
                for (double t = 0.2; t <= REACH + 1.5; t += 0.1) {
                    at.set(Mth.floor(eye.x + look.x * t), Mth.floor(eye.y + look.y * t), Mth.floor(eye.z + look.z * t));
                    if (at.asLong() == last) {
                        continue;
                    }
                    last = at.asLong();
                    if (s.pocket.contains(last)) {
                        if (!walls.isEmpty()) {
                            break;   // back into the pocket: a shorter look finds what is behind
                        }
                    } else if (open(level, at)) {
                        if (walls.size() == s.walls && opens(s.grid, stand, s.pocket, walls, eye, look, s.range)) {
                            ways.merge(walls, 1, Integer::sum);
                        }
                        break;
                    } else if (walls.size() >= s.walls || refused.contains(at) || underHim(at, feet)
                            || BlockHits.boxDistanceSq(dig, at) > REACH * REACH
                            || level.getBlockState(at).getDestroySpeed(level, at) < 0 || BreakerGuard.protects(level, at)
                            || walls.isEmpty() && BlockHits.exposedSurface(level, at, dig) == null) {
                        break;
                    } else {
                        walls.add(at.immutable());
                    }
                }
            }
        }
        return ways.entrySet().stream().min(Comparator.comparingInt((Map.Entry<List<BlockPos>, Integer> e) -> -e.getValue())
                .thenComparing(e -> e.getKey().get(0))).map(e -> new Way(stand, e.getKey(), e.getValue())).orElse(null);
    }

    /** Whether open space that is not the pocket lies behind {@code w}, {@link #MAX_WALLS} blocks in at most. */
    private static boolean thin(Level level, LongOpenHashSet pocket, BlockPos w, Direction d) {
        for (int i = 1; i <= MAX_WALLS; i++) {
            BlockPos n = w.relative(d, i);
            if (pocket.contains(n.asLong())) {
                return false;
            }
            if (open(level, n)) {
                return true;
            }
        }
        return false;
    }

    private static boolean underHim(BlockPos b, Vec3 feet) {
        return b.getY() < feet.y && Math.abs(b.getX() + 0.5 - feet.x) < 0.8 && Math.abs(b.getZ() + 0.5 - feet.z) < 0.8;
    }

    /** Whether the look, with {@code walls} gone, lands on a block outside the pocket (and not on a roof under open sky). */
    private static boolean opens(EtherSearch.Grid grid, BlockPos stand, LongOpenHashSet pocket, List<BlockPos> walls, Vec3 eye,
                                 Vec3 look, double range) {
        BlockPos land = TeleportUtils.landingWithout(grid, walls, eye, look, range);
        return land != null && !land.equals(stand.below()) && !pocket.contains(land.above().asLong()) && TeleportUtils.underCover(land);
    }

    private static int breakerSlot(LocalPlayer p) {
        int slot = ItemIdentity.findHotbarSlotById(p, ItemIdentity.BREAKER_ID);
        return slot >= 0 && BreakerCharges.charges(p.getInventory().getItem(slot)) > 0 ? slot : -1;
    }

    /** One START_CLIENT_TICK of the break-out; {@code DONE_DECIDE} once the block is gone, {@code DONE_FAILED} when not. */
    static int tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!active || p == null || mc.level == null) {
            end(p, "no player");
            return DONE_FAILED;
        }
        if (ModScreens.blocksRoute(mc)) {
            end(p, "a screen opened");
            return DONE_FAILED;
        }
        if (search != null) {
            int r = searchTick(p, mc.level);
            if (r >= 0) {
                return r;
            }
        }
        if (++ticks > MAX_TICKS) {
            refused.add(wall);
            end(p, "it took over " + MAX_TICKS + " ticks");
            return DONE_FAILED;
        }
        BODY.tick(p, true);
        while (open(mc.level, wall)) {   // a wall's blast may take the blocks behind it too
            if (behind.isEmpty()) {
                end(p, "the block at " + wall.toShortString() + " is gone");
                return DONE_DECIDE;
            }
            wall = behind.poll();
            sends = 0;
            waiting = -1;
        }
        if (!p.onGround()) {
            return DONE_NOT;   // just landed on his stand: a dig from the air is five times slower
        }
        if (waiting >= 0) {
            boolean tooClose = !breaker && BoomTap.refused();
            if ((breaker || !BoomTap.taken() && !tooClose)
                    && waiting++ <= RouteExecutor.boomSettleTicks() + ServerLag.ticksSince(lag)) {
                return DONE_NOT;
            }
            waiting = -1;
            LOGGER.info("[AutoSecret] pocket: {} {} {} at {}", breaker ? "dig" : "Superboom", sends, tooClose
                    ? "was refused as too close behind the last one" : "changed nothing", wall.toShortString());
            if (tooClose) {
                sends--;
            } else if (sends >= MAX_SENDS) {
                if (!breaker || ItemIdentity.superboomSlot(p) < 0) {
                    refused.add(wall);
                    end(p, "the block at " + wall.toShortString() + " did not break");
                    return DONE_FAILED;
                }
                breaker = false;   // the Dungeon Breaker did not open it: a Superboom
                sends = 0;
            }
        }
        int slot = breaker ? breakerSlot(p) : ItemIdentity.superboomSlot(p);
        if (slot < 0) {
            if (breaker && ItemIdentity.superboomSlot(p) >= 0) {
                breaker = false;   // out of charges with a block still to open
                return DONE_NOT;
            }
            end(p, "the tool is gone");
            return DONE_FAILED;
        }
        if (p.getInventory().getSelectedSlot() != slot) {
            HotbarSelect.select(mc, p, slot);
            return DONE_NOT;
        }
        Vec3 eye = p.getEyePosition();
        BlockHitResult hit = BlockHits.exposedSurface(mc.level, wall, eye);
        if (hit == null || BlockHits.boxDistanceSq(eye, wall) > REACH * REACH) {
            refused.add(wall);
            end(p, "the block at " + wall.toShortString() + " is out of reach");
            return DONE_FAILED;
        }
        var r = TeleportUtils.getDirection(eye, hit.getLocation());
        float yaw = p.getYRot() + Mth.wrapDegrees(r.yaw() - p.getYRot());
        float pitch = Mth.clamp(r.pitch(), -90f, 90f);
        if (Math.abs(yaw - p.getYRot()) > 0.5f || Math.abs(pitch - p.getXRot()) > 0.5f) {
            BODY.turn(p, yaw, pitch);   // the tap goes a tick later, from a body a movement packet has reported
            return DONE_NOT;
        }
        if (com.killer560.hub.util.ActionGate.hisAttackOrSwapQueued(mc)) {
            return DONE_NOT;   // his attack goes after a dig of ours in this tick: experimental GrimAC PacketOrderI
        }
        if (breaker) {
            RouteExecutor.digBlock(mc, p, wall);
        } else if (BoomTap.cooldownLeft() > 0) {
            return DONE_NOT;   // refused this close behind the last one
        } else {
            BoomTap.atMove(mc, p, hit.getBlockPos(), hit.getDirection());
        }
        sends++;
        waiting = 0;
        lag = ServerLag.mark();
        LOGGER.info("[AutoSecret] pocket: {} {} on {} face {}", breaker ? "dig" : "Superboom", sends, wall.toShortString(),
                hit.getDirection());
        return DONE_NOT;
    }

    /** Ends the break-out (Auto Secret stopped, or it is over). */
    static void end(LocalPlayer p, String why) {
        if (!active) {
            return;
        }
        active = false;
        search = null;
        waiting = -1;
        if (p != null) {
            BODY.giveBack(p);
        }
        LOGGER.info("[AutoSecret] pocket break-out ended - {}", why);
    }
}
