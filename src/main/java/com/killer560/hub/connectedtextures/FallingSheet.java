package com.killer560.hub.connectedtextures;

import com.google.common.collect.MapMaker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;

/**
 * Falling blocks that started side by side (a dungeon door dropping) stay one sheet: each is told which of its 26 places
 * are filled by the same block. Places are compared by start position, so interpolation and mounting cannot break it.
 * Client thread only.
 */
public final class FallingSheet {

    /** The entity's cached mask and the spawn count it was read at. */
    public interface Cache {
        int killer560smod$mask();

        int killer560smod$stamp();

        void killer560smod$cache(int mask, int stamp);
    }

    /** The render state's mask: bit (dx+1)*9 + (dy+1)*3 + dz+1. */
    public interface Masked {
        int killer560smod$mask();

        void killer560smod$mask(int mask);
    }

    private static final int MAX = 512;
    /** Weak: an entity holds its whole world, and this fills with the switch off too. */
    private static final Map<BlockPos, FallingBlockEntity> FALLING = new MapMaker().weakValues().makeMap();
    private static final BlockPos.MutableBlockPos PROBE = new BlockPos.MutableBlockPos();
    private static int stamp = 1;

    private FallingSheet() {
    }

    public static void spawned(FallingBlockEntity e) {
        if (FALLING.size() >= MAX) {
            FALLING.values().removeIf(f -> f.isRemoved() || f.level() != e.level());
            if (FALLING.size() >= MAX) {
                FALLING.clear();
            }
        }
        FALLING.put(e.getStartPos(), e);
        stamp++;
    }

    public static int bit(int dx, int dy, int dz) {
        return 1 << (dx + 1) * 9 + (dy + 1) * 3 + dz + 1;
    }

    /** 0 while the switch is off or the block does not connect; re-read only after another falling block spawned. */
    public static int mask(FallingBlockEntity e) {
        BlockState state = e.getBlockState();
        if (!ConnectedTexturesConfig.on || ConnectedTextures.rule(state.getBlock()) == null) {
            return 0;
        }
        Cache c = (Cache) e;
        if (c.killer560smod$stamp() == stamp) {
            return c.killer560smod$mask();
        }
        BlockPos at = e.getStartPos();
        int mask = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    FallingBlockEntity n = FALLING.get(PROBE.setWithOffset(at, dx, dy, dz));
                    if (n != null && n != e && !n.isRemoved() && n.level() == e.level()
                            && n.getBlockState().getBlock() == state.getBlock()) {
                        mask |= bit(dx, dy, dz);
                    }
                }
            }
        }
        c.killer560smod$cache(mask, stamp);
        return mask;
    }
}
