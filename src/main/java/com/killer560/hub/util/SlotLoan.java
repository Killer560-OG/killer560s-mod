package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * A feature's swap to its own item and back. A slot he picks himself meanwhile (hotbar key, scroll) wins: that one is his
 * from then on, so the swap back never takes him off it.
 */
public final class SlotLoan {

    /** The slot he held before the feature's first swap, -1 while nothing is lent. */
    private int back = -1;
    private int picks;

    /** Remembers the held slot as his; for a caller that swaps by itself. A feature's further swaps change nothing. */
    public void mark(LocalPlayer player) {
        if (back < 0) {
            picks = HotbarSelect.hisPicks(player);
            back = player.getInventory().getSelectedSlot();
        }
    }

    public void take(Minecraft client, LocalPlayer player, int slot) {
        mark(player);
        HotbarSelect.select(client, player, slot);
    }

    /** True once he has picked a slot himself since the swap. */
    public boolean overruled(LocalPlayer player) {
        return back >= 0 && picks != HotbarSelect.hisPicks(player);
    }

    /** The slot to give back: the last one he picked since the swap, else the one he held before it; -1 for none. */
    public int slot(LocalPlayer player) {
        return overruled(player) ? HotbarSelect.hisSlot() : back;
    }

    /** True while his slot still has to come back into his hand. */
    public boolean owed(LocalPlayer player) {
        return back >= 0 && slot(player) != player.getInventory().getSelectedSlot();
    }

    public void giveBack(Minecraft client, LocalPlayer player) {
        if (player != null && back >= 0) {
            HotbarSelect.select(client, player, slot(player));
        }
        back = -1;
    }

    public void forget() {
        back = -1;
    }
}
