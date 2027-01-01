package com.killer560.hub.livemap.autoclear;

import com.killer560.hub.livemap.DungeonLayout;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The closed part of a room a tomb's stand lies in: no line of sight and no landing leads into it from where he stands, so no
 * chain of warps does either, whatever the floor graph has worked out so far. Kept by tomb until a block beside it changes.
 */
public final class SealedPocket {

    /** More cells than this are not walked: nothing is said about the goal then. */
    private static final int MAX_CELLS = 1 << 16;
    /** A part he could dig his way out of: the trip may then go through blocks. */
    private static final int SMALL = CrackedWall.MAX_POCKET;
    private static final int MAX_KEPT = 16;

    /** Client thread, by the tomb's anchor. */
    private static final Map<Long, LongOpenHashSet> KEPT = new HashMap<>();
    private static Level keptIn;

    private SealedPocket() {
    }

    /** The cells of the closed pocket {@code stand} lies in, null when he may get there: never a guess. Any thread. */
    static LongOpenHashSet around(EtherSearch.Grid grid, BlockPos stand, Vec3 from, boolean digs, DungeonLayout layout) {
        BlockPos me = BlockPos.containing(from.x, from.y + EtherSearch.SNEAK_EYE, from.z);
        BlockPos goal = stand.above();
        LongOpenHashSet pocket = closed(grid, goal, me, MAX_CELLS, layout);
        return pocket == null || digs && closed(grid, me, goal, SMALL, layout) != null ? null : pocket;
    }

    /**
     * Every cell a warp to {@code start} can come from, walked backwards; null once that is {@code to}, leaves the room or passes
     * {@code max}. A warp's ray goes from cell to cell through their faces and lands on top of the block it hits, whichever side
     * it hits, so a landing is also reached from beside and below its block.
     */
    private static LongOpenHashSet closed(EtherSearch.Grid grid, BlockPos start, BlockPos to, int max, DungeonLayout layout) {
        int room = layout.roomAtWorld(start.getX(), start.getZ());
        LongOpenHashSet seen = new LongOpenHashSet();
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        BlockPos.MutableBlockPos n = new BlockPos.MutableBlockPos();
        seen.add(start.asLong());
        queue.enqueue(start.asLong());
        while (!queue.isEmpty()) {
            long cell = queue.dequeueLong();
            int x = BlockPos.getX(cell);
            int y = BlockPos.getY(cell);
            int z = BlockPos.getZ(cell);
            boolean landing = !passable(grid, x, y - 1, z) && passable(grid, x, y + 1, z);
            for (int below = 0; below <= (landing ? 1 : 0); below++) {
                for (Direction d : Direction.values()) {
                    n.set(x + d.getStepX(), y - below + d.getStepY(), z + d.getStepZ());
                    if (seen.contains(n.asLong()) || !passable(grid, n.getX(), n.getY(), n.getZ())) {
                        continue;
                    }
                    if (n.equals(to) || seen.size() >= max || layout.roomAtWorld(n.getX(), n.getZ()) != room) {
                        return null;
                    }
                    seen.add(n.asLong());
                    // Toward him first: an open way is found in a few hundred cells.
                    if (d.getStepX() * (to.getX() - x) + d.getStepY() * (to.getY() - y) + d.getStepZ() * (to.getZ() - z) > 0) {
                        queue.enqueueFirst(n.asLong());
                    } else {
                        queue.enqueue(n.asLong());
                    }
                }
            }
        }
        return seen;
    }

    private static boolean passable(EtherSearch.Grid grid, int x, int y, int z) {
        return (grid.flags(x, y, z) & EtherSearch.PASSABLE) != 0;
    }

    /** The tomb at {@code anchor} is shut in {@code pocket}. */
    public static void keep(BlockPos anchor, LongOpenHashSet pocket) {
        sameWorld();
        if (KEPT.size() < MAX_KEPT) {
            KEPT.put(anchor.asLong(), pocket);
        }
    }

    /** Whether the tomb at {@code anchor} is still known to be shut in and he is not in there with it. */
    public static boolean holds(long anchor) {
        sameWorld();
        LongOpenHashSet pocket = KEPT.get(anchor);
        return pocket != null && !pocket.contains(Minecraft.getInstance().player.blockPosition().asLong());
    }

    private static void sameWorld() {
        if (keptIn != Minecraft.getInstance().level) {
            KEPT.clear();
            keptIn = Minecraft.getInstance().level;
        }
    }

    /** A block changed: a pocket it touches may be open now, so its tomb is asked about again. */
    static void changed(BlockPos pos) {
        if (KEPT.isEmpty()) {
            return;
        }
        KEPT.values().removeIf(pocket -> {
            for (Direction d : Direction.values()) {
                if (pocket.contains(pos.relative(d).asLong())) {
                    return true;
                }
            }
            return false;
        });
    }
}
