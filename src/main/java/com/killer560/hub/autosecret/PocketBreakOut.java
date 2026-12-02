package com.killer560.hub.autosecret;

import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.autoroutes.RouteExecutor;
import com.killer560.hub.dungeonbreaker.BreakerCharges;
import com.killer560.hub.dungeonbreaker.BreakerGuard;
import com.killer560.hub.util.BlockHits;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ModScreens;
import com.killer560.hub.util.ServerLag;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * The way out of a closed pocket (melon-pocket-1201, his yes 12-01: Melon's blood/mob spot can be a cavity no warp
 * leaves). Auto Secret has already tried what a look can do (the warp chain, the walk out of a post, the warp back);
 * when he still stands in a sealed cavity it opens ONE thin wall block: the Dungeon Breaker when he carries it with
 * charges, else a Superboom. The run decides again the tick the block is gone, and the planner finds the warps through
 * the hole. The dig goes through {@link RouteExecutor#digBlock} (Auto Routes' own breaker packets, behind the movement
 * packet's head) and the boom through {@link RouteExecutor#sendBoomTap}; the body turns a tick first, the hotbar swap
 * goes through {@link HotbarSelect}.
 */
final class PocketBreakOut {

    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");
    private static final BodyAim BODY = new BodyAim(() -> { });
    /** A cavity with more cells than this is a room, not a pocket. */
    private static final int MAX_POCKET = 300;
    /** Digs or taps on the one block before it is given up. */
    private static final int MAX_SENDS = 3;
    /** Pocket exits tried in one run. */
    private static final int MAX_RUNS = 3;
    private static final double REACH = 4.4;

    static final int DONE_NOT = 0;
    static final int DONE_DECIDE = 1;
    static final int DONE_FAILED = 2;

    private static boolean active;
    private static int runs;
    private static int started;
    private static BlockPos wall;
    private static boolean breaker;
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
    }

    private static boolean open(Level level, BlockPos b) {
        return level.getBlockState(b).getCollisionShape(level, b).isEmpty();
    }

    /** Starts the break-out when he stands in a sealed pocket with a tool for it. False otherwise. */
    static boolean begin(Minecraft mc) {
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (p == null || level == null || active || runs >= MAX_RUNS || !p.onGround()) {
            return false;
        }
        boolean hasBreaker = breakerSlot(p) >= 0;
        if (!hasBreaker && RouteExecutor.superboomSlot(p) < 0) {
            return false;
        }
        Vec3 eye = p.getEyePosition();
        Set<BlockPos> pocket = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        BlockPos start = p.blockPosition();
        pocket.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            BlockPos c = queue.poll();
            for (Direction d : Direction.values()) {
                BlockPos n = c.relative(d);
                if (open(level, n) && pocket.add(n)) {
                    if (pocket.size() > MAX_POCKET) {
                        return false;   // a room: not a closed pocket
                    }
                    queue.add(n);
                }
            }
        }
        BlockPos best = null;
        double bestSq = Double.MAX_VALUE;
        for (BlockPos c : pocket) {
            for (Direction d : Direction.values()) {
                BlockPos w = c.relative(d);
                if (pocket.contains(w) || open(level, w) || level.getBlockState(w).getDestroySpeed(level, w) < 0
                        || BreakerGuard.protects(level, w)) {
                    continue;
                }
                double sq = BlockHits.boxDistanceSq(eye, w);
                if (sq >= bestSq || sq > REACH * REACH || !leadsOut(level, pocket, w)
                        || BlockHits.exposedSurface(level, w, eye) == null) {
                    continue;
                }
                best = w;
                bestSq = sq;
            }
        }
        if (best == null) {
            LOGGER.info("[AutoSecret] pocket of {} cell(s) at {}: no wall block within reach opens it", pocket.size(),
                    start.toShortString());
            return false;
        }
        runs++;
        started++;
        active = true;
        wall = best.immutable();
        breaker = hasBreaker;
        sends = 0;
        waiting = -1;
        LOGGER.info("[AutoSecret] no warp leaves {}: a closed pocket of {} cell(s) - opening {} with the {}", start.toShortString(),
                pocket.size(), wall.toShortString(), breaker ? "Dungeon Breaker" : "Superboom");
        return true;
    }

    /** Whether the wall block has open space behind it that is not this pocket (a thin wall, 1 or 2 blocks). */
    private static boolean leadsOut(Level level, Set<BlockPos> pocket, BlockPos w) {
        for (Direction d : Direction.values()) {
            BlockPos n = w.relative(d);
            if (!pocket.contains(n) && open(level, n)) {
                return true;
            }
        }
        return false;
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
        if (ModScreens.blocksAutomation(mc)) {
            end(p, "a screen opened");
            return DONE_FAILED;
        }
        BODY.tick(p, true);
        if (open(mc.level, wall)) {
            end(p, "the block at " + wall.toShortString() + " is gone");
            return DONE_DECIDE;
        }
        if (waiting >= 0) {
            if (waiting++ <= RouteExecutor.boomSettleTicks() + ServerLag.ticksSince(lag)) {
                return DONE_NOT;
            }
            waiting = -1;
            LOGGER.info("[AutoSecret] pocket: {} {} changed nothing at {}", breaker ? "dig" : "Superboom", sends,
                    wall.toShortString());
            if (sends >= MAX_SENDS) {
                if (!breaker || RouteExecutor.superboomSlot(p) < 0) {
                    end(p, "the block at " + wall.toShortString() + " did not break");
                    return DONE_FAILED;
                }
                breaker = false;   // the Dungeon Breaker did not open it: a Superboom
                sends = 0;
            }
        }
        int slot = breaker ? breakerSlot(p) : RouteExecutor.superboomSlot(p);
        if (slot < 0) {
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
            end(p, "the block at " + wall.toShortString() + " is out of reach");
            return DONE_FAILED;
        }
        var r = com.killer560.hub.livemap.autoclear.TeleportUtils.getDirection(eye, hit.getLocation());
        float yaw = p.getYRot() + Mth.wrapDegrees(r.yaw() - p.getYRot());
        float pitch = Mth.clamp(r.pitch(), -90f, 90f);
        if (Math.abs(yaw - p.getYRot()) > 0.5f || Math.abs(pitch - p.getXRot()) > 0.5f) {
            BODY.turn(p, yaw, pitch);   // the tap goes a tick later, from a body a movement packet has reported
            return DONE_NOT;
        }
        if (breaker) {
            RouteExecutor.digBlock(mc, p, wall);
        } else {
            RouteExecutor.sendBoomTap(mc, p, hit.getBlockPos(), hit.getDirection());
            com.killer560.hub.compat.McCompat.swingAttack(p);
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
        waiting = -1;
        if (p != null) {
            BODY.giveBack(p);
        }
        LOGGER.info("[AutoSecret] pocket break-out ended - {}", why);
    }
}
