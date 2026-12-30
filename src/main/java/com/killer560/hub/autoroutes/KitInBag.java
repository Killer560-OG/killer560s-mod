package com.killer560.hub.autoroutes;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;

/**
 * A boom or pearl throw is taken from the hotbar only, while Auto GFS counts the whole inventory: a stack left in the
 * backpack is never used and never refilled. Whoever skips one for that says it here, once a run. Nothing is moved.
 */
public final class KitInBag {

    private static WeakReference<Object> level = new WeakReference<>(null);
    private static int generation;
    private static final Set<String> said = new HashSet<>();

    private KitInBag() {
    }

    /** {@code item} was wanted from the hotbar: one chat line if it is only in the backpack. Superboom and pearls. */
    public static void note(LocalPlayer player, String item) {
        String family = ItemIdentity.family(item);
        boolean boom = "SUPERBOOM".equals(family);
        if (player == null || !boom && !"ENDER_PEARL".equals(family)) {
            return;
        }
        Object world = Minecraft.getInstance().level;
        if (level.get() != world || generation != DungeonModel.resetGeneration()) {
            level = new WeakReference<>(world);
            generation = DungeonModel.resetGeneration();
            said.clear();
        }
        if (said.contains(family) || !onlyInBackpack(player, item)) {
            return;
        }
        said.add(family);
        ModChat.send("Kit", ModChat.bad(boom ? "Superboom TNT is in your backpack, not your hotbar - booms are skipped."
                : "Ender Pearls are in your backpack, not your hotbar - pearl throws are skipped."));
    }

    private static boolean onlyInBackpack(LocalPlayer player, String item) {
        boolean bag = false;
        for (int slot = 0; slot < 36; slot++) {
            if (ItemIdentity.matches(player.getInventory().getItem(slot), item)) {
                if (slot < 9) {
                    return false;
                }
                bag = true;
            }
        }
        return bag;
    }
}
