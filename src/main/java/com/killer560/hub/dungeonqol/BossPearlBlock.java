package com.killer560.hub.dungeonqol;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Block Ender Pearls In Boss: his own right click with a pearl in hand does nothing while {@link DungeonState#isBossPhaseActive()}.
 *  Called from {@code mixin/BossPearlMixin} on {@code Minecraft.startUseItem}, the path of real input only: the mod's own pearls
 *  (Walk With Pearls, Auto Gfs, AP3) call {@code MultiPlayerGameMode.useItem} and never pass here; Auto Routes and Auto Clear
 *  holding the use key do, and are let through. Only a plain Ender Pearl is blocked, never a leap item. */
public final class BossPearlBlock {

    private BossPearlBlock() {
    }

    public static boolean shouldBlock(Minecraft mc) {
        if (mc.player == null || !DungeonQolConfig.getInstance().isBlockBossPearls() || !DungeonState.isBossPhaseActive()) {
            return false;
        }
        boolean pearl = plainPearl(mc.player.getMainHandItem())
                || mc.player.getMainHandItem().isEmpty() && plainPearl(mc.player.getOffhandItem());
        if (!pearl || Activities.isRunning("autoroutes")
                || Activities.isRunning("autoclear")) {
            return false;
        }
        return true;
    }

    /** Only a regular Ender Pearl: Spirit Leap and Infinileap (and any other Skyblock item on a pearl) are never blocked. */
    private static boolean plainPearl(ItemStack stack) {
        if (!stack.is(Items.ENDER_PEARL)) {
            return false;
        }
        String id = com.killer560.hub.cheatutils.CheatUtils.skyblockId(stack);
        return id == null || "ENDER_PEARL".equals(id);
    }
}
