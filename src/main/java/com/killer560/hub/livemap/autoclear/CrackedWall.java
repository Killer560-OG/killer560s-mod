package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.dungeon.BoomWalls;
import com.killer560.hub.util.BlockHits;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * The cracked-stone-brick wall that shuts a closed pocket off from the player: a Superboom opens it, and until then no
 * warp lands inside (Silver Sword's start node, the chamber of Flags' prince).
 *
 * @param pocket the open cells of the pocket
 * @param shell  the cracked bricks against the pocket
 * @param blocks those and the ones joined to them, up to {@link #MAX_WALLS} thick
 */
public record CrackedWall(LongOpenHashSet pocket, Set<BlockPos> shell, Set<BlockPos> blocks) {

    /** A cavity with more cells than this is a room, not a pocket. */
    public static final int MAX_POCKET = 4000;
    public static final int MAX_WALLS = 3;

    /** A stand beside the wall (its feet block) and the wall block that shows from it. */
    public record Stand(BlockPos feet, BlockPos block) {}

    public static boolean open(Level level, BlockPos b) {
        return level.getBlockState(b).getCollisionShape(level, b).isEmpty();
    }

    /** The wall round {@code goal}'s pocket; null when the goal is open to {@code me}, is in a room, or no cracked brick is against it. */
    public static CrackedWall around(Level level, BlockPos goal, BlockPos me) {
        if (!open(level, goal)) {
            return null;
        }
        LongOpenHashSet pocket = new LongOpenHashSet();
        List<BlockPos> cells = new ArrayList<>();
        pocket.add(goal.asLong());
        cells.add(goal);
        Set<BlockPos> shell = new HashSet<>();
        for (int i = 0; i < cells.size(); i++) {
            for (Direction d : Direction.values()) {
                BlockPos n = cells.get(i).relative(d);
                if (pocket.contains(n.asLong())) {
                    continue;
                }
                if (open(level, n)) {
                    pocket.add(n.asLong());
                    cells.add(n);
                    if (cells.size() > MAX_POCKET || n.equals(me)) {
                        return null;
                    }
                } else if (level.getBlockState(n).is(Blocks.CRACKED_STONE_BRICKS)) {
                    shell.add(n.immutable());
                }
            }
        }
        if (shell.isEmpty()) {
            return null;
        }
        // A wall known to open goes before bricks that only look like decoration; those are still tried when nothing else shuts it.
        Set<BlockPos> opening = new HashSet<>(shell);
        opening.removeIf(b -> !BoomWalls.opens(level, b));
        if (!opening.isEmpty()) {
            shell = opening;
        }
        Set<BlockPos> blocks = new HashSet<>(shell);
        for (int layer = 1; layer < MAX_WALLS; layer++) {
            for (BlockPos w : List.copyOf(blocks)) {
                for (Direction d : Direction.values()) {
                    BlockPos n = w.relative(d);
                    if (!pocket.contains(n.asLong()) && level.getBlockState(n).is(Blocks.CRACKED_STONE_BRICKS)
                            && (opening.isEmpty() || BoomWalls.opens(level, n))) {
                        blocks.add(n);
                    }
                }
            }
        }
        return new CrackedWall(pocket, shell, blocks);
    }

    /** The nearest cell to him beside the wall, outside the pocket, that sees one of its blocks within {@code reach}; null if none. */
    public Stand stand(Level level, LocalPlayer p, double reach, Predicate<BlockPos> skipFeet) {
        Stand best = null;
        for (BlockPos w : blocks) {
            for (Direction d : Direction.values()) {
                BlockPos n = w.relative(d);
                for (int dy = 0; dy <= 2 && !pocket.contains(n.asLong()) && open(level, n); dy++) {
                    BlockPos c = n.below(dy);
                    if (skipFeet.test(c) || pocket.contains(c.asLong()) || !open(level, c) || !open(level, c.above())
                            || !TeleportUtils.landable(c.below())) {
                        continue;
                    }
                    Vec3 eye = new Vec3(c.getX() + 0.5, c.getY() + p.getEyeHeight(), c.getZ() + 0.5);
                    if (BlockHits.boxDistanceSq(eye, w) <= reach * reach && BlockHits.exposedSurface(level, w, eye) != null
                            && (best == null || c.distSqr(p.blockPosition()) < best.feet.distSqr(p.blockPosition()))) {
                        best = new Stand(c.immutable(), w);
                    }
                }
            }
        }
        return best;
    }
}
