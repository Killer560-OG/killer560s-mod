package com.killer560.hub.ap3;

import com.killer560.hub.util.ModLog;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Map;

/**
 * A Breaker Aura pick the running AP3 route LEANS ON: one of its nodes' player boxes touches the block's collision shape
 * side-on and no node's box ever goes into it. Breaking it takes away the wall the recorded walk slid along (ap3-s2s3-1201,
 * killer560 12-01 "I cannot get the S3 to work": his merged picks added the S3 shaft's cobblestone walls -2,111,92/93 from
 * another config; S3 LEVER JUMP's node 15 stops on the post of -2,111,93 at x -0.95, and with it broken he slid to x -1.70,
 * missed the lava bounce's hole and bounced under the ceiling at y 106 every run). Such a pick stays standing while the
 * route runs; a pick any node walks into still breaks. Judged once per pick and block state for the armed chain.
 */
public final class Ap3RouteLean {

    private static final Logger LOGGER = ModLog.get("killer560smod-ap3");
    /** How far apart a node's box and the block may be and still count as touching (node positions carry 4 decimals). */
    private static final double TOUCH = 0.01;
    private static final double EPS = 1.0E-3;
    /** Head room above a node's box within which a block beside it still counts as leaned on. */
    private static final double HEAD = 0.5;

    private static Ap3Chain cachedChain;
    /** Per pick: the block state judged and the answer (bounded by the picks; emptied when the chain changes). */
    private static final Map<BlockPos, Object[]> CACHE = new HashMap<>();

    private Ap3RouteLean() {
    }

    /** True when AP3 is running a route that leans on this (standing) block, so Breaker Aura leaves it. */
    public static boolean keeps(Level level, BlockPos pos) {
        Ap3Chain chain = Ap3Executor.armedChain();
        if (chain == null || !Ap3Executor.isRunning()) {
            return false;
        }
        if (chain != cachedChain) {
            CACHE.clear();
            cachedChain = chain;
        }
        BlockState state = level.getBlockState(pos);
        Object[] hit = CACHE.get(pos);
        if (hit != null && hit[0] == state) {
            return (Boolean) hit[1];
        }
        boolean leans = leans(chain, level, pos, state);
        CACHE.put(pos.immutable(), new Object[]{state, leans});
        if (leans) {
            LOGGER.info("[AP3] Breaker Aura leaves {} standing: the route slides along it and never walks into it",
                    pos.toShortString());
        }
        return leans;
    }

    private static boolean leans(Ap3Chain chain, Level level, BlockPos pos, BlockState state) {
        boolean touched = false;
        java.util.List<Ap3Node> nodes = chain.nodes();
        for (AABB s : state.getCollisionShape(level, pos).toAabbs()) {
            s = s.move(pos);
            for (int i = 0; i < nodes.size(); i++) {
                Ap3Node n = nodes.get(i);
                AABB p = box(n.x, n.y, n.z);
                if (p.deflate(EPS).intersects(s)) {
                    return false; // the route goes into it: it has to go
                }
                if (i + 1 < nodes.size()) {
                    // Between two nodes (a jump, sparse nodes) the walk sweeps the line: going through the block there counts.
                    Ap3Node m = nodes.get(i + 1);
                    int k = (int) Math.min(64, Math.ceil(Math.sqrt((m.x - n.x) * (m.x - n.x) + (m.y - n.y) * (m.y - n.y) + (m.z - n.z) * (m.z - n.z)) / 0.25));
                    for (int j = 1; j < k; j++) {
                        double t = (double) j / k;
                        if (box(n.x + (m.x - n.x) * t, n.y + (m.y - n.y) * t, n.z + (m.z - n.z) * t).deflate(EPS).intersects(s)) {
                            return false;
                        }
                    }
                }
                // A node just under the block's side counts too (HEAD): a jump off it rises along that side.
                if (p.maxY + HEAD > s.minY + EPS && p.minY < s.maxY - EPS
                        && (sideTouch(p.minX, p.maxX, s.minX, s.maxX) && p.minZ < s.maxZ - EPS && p.maxZ > s.minZ + EPS
                        || sideTouch(p.minZ, p.maxZ, s.minZ, s.maxZ) && p.minX < s.maxX - EPS && p.maxX > s.minX + EPS)) {
                    touched = true;
                }
            }
        }
        return touched;
    }

    private static AABB box(double x, double y, double z) {
        return new AABB(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
    }

    /** The two ranges meet face to face (a gap of at most {@link #TOUCH}, no overlap past {@link #EPS}). */
    private static boolean sideTouch(double pMin, double pMax, double sMin, double sMax) {
        double gapLow = pMin - sMax, gapHigh = sMin - pMax;
        return gapLow >= -EPS && gapLow <= TOUCH || gapHigh >= -EPS && gapHigh <= TOUCH;
    }
}
