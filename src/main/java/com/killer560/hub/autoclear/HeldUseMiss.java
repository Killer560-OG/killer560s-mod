package com.killer560.hub.autoclear;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.HitResult;
import org.slf4j.Logger;

/** A held use that must not act on a block that answers a right click: shared by Auto Clear and Auto Routes, owned by legacy. */
public final class HeldUseMiss {

    private static final Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autoclear");

    /** The last secret block a held use was turned away from (logged once per block). */
    private static BlockPos lastSecretMissed = null;

    private HeldUseMiss() {
    }

    /**
     * A held use whose ray meets a block that answers a right click (secret block, button, door, trapdoor, fence gate)
     * becomes a miss there: vanilla's {@code startUseItem} sends only the block click for it and the item never acts.
     * Returns {@code hit} itself when nothing needs changing.
     */
    public static HitResult airOverAnsweringBlock(Minecraft client, HitResult hit) {
        if (!(hit instanceof net.minecraft.world.phys.BlockHitResult bh) || hit.getType() != HitResult.Type.BLOCK) {
            return hit;
        }
        // A block click after a bare use of the same tick is GrimAC PacketOrderN, so the item is used in the air then.
        if (!com.killer560.hub.util.RightClick.useWentThisTick()) {
            if (!answersRightClick(client.level.getBlockState(bh.getBlockPos()))) {
                return hit;
            }
            if (!bh.getBlockPos().equals(lastSecretMissed)) {
                lastSecretMissed = bh.getBlockPos().immutable();
                LOGGER.info("[AutoClear] held use: the look meets {} at {} - used in the air instead, it is left for the route",
                        client.level.getBlockState(bh.getBlockPos()).getBlock(), bh.getBlockPos().toShortString());
            }
        }
        return net.minecraft.world.phys.BlockHitResult.miss(hit.getLocation(), bh.getDirection(), bh.getBlockPos());
    }

    /** A block a right click would take as a secret or a switch: chest, lever, skull, button, door, trapdoor, gate. */
    public static boolean answersRightClick(net.minecraft.world.level.block.state.BlockState st) {
        return isSecretBlock(st.getBlock()) || st.is(net.minecraft.tags.BlockTags.BUTTONS)
                || st.is(net.minecraft.tags.BlockTags.DOORS) || st.is(net.minecraft.tags.BlockTags.TRAPDOORS)
                || st.is(net.minecraft.tags.BlockTags.FENCE_GATES);
    }

    /** A block a right click would take as a secret: chest, trapped chest (the mimic's), lever, skull. */
    static boolean isSecretBlock(net.minecraft.world.level.block.Block b) {
        return b == net.minecraft.world.level.block.Blocks.CHEST || b == net.minecraft.world.level.block.Blocks.TRAPPED_CHEST
                || b == net.minecraft.world.level.block.Blocks.LEVER
                || b == net.minecraft.world.level.block.Blocks.PLAYER_HEAD
                || b == net.minecraft.world.level.block.Blocks.PLAYER_WALL_HEAD;
    }
}
