package com.killer560.hub.bazaarflip;

import com.killer560.hub.autosell.AutoSellFeature;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/**
 * One product's stacks shift-clicked into /trades at Auto Sell's pace, without waiting for each sale: a stack still there
 * {@link #RECLICK_MS} after its click is clicked once more, and after that the NPC counts as refusing it. Only stacks of
 * the product are ever clicked, and a different menu ends it, as does one with no sell slot. The client predicts a
 * shift-click (the stack leaves its slot at once), so a stack the server puts back is waited on again.
 */
final class NpcSale {
    static final long RECLICK_MS = 1_500L;
    private static final boolean AUTO_SELL = com.killer560.hub.modules.Modules.installed("autosell");

    enum Result { WORKING, DONE, REFUSED, MENU_CHANGED, NO_SELL_SLOT }

    static final String NO_SELL_SLOT_WHY =
            "the Trades menu has no sell slot - selling from /trades needs an active Booster Cookie";

    /** A clicked stack: its count, when it was last clicked, how often, and whether it has gone. */
    private static final class Click {
        final int count;
        long atMs;
        int tries = 1;
        boolean gone;

        Click(int count, long atMs) {
            this.count = count;
            this.atMs = atMs;
        }
    }

    private final String id;
    private final String name;
    private final long maxUnits;
    private final Map<Integer, Click> clicked = new HashMap<>();
    private int containerId = Integer.MIN_VALUE;
    private int waitTicks;
    private long unitsClicked;
    private long sold;

    NpcSale(String id, String name, long maxUnits) {
        this.id = id;
        this.name = name;
        this.maxUnits = maxUnits;
    }

    /** Units whose stacks left the inventory after a click. */
    long sold() {
        return sold;
    }

    long lastClickMs() {
        return lastClickMs;
    }

    private long lastClickMs;

    boolean started() {
        return !clicked.isEmpty();
    }

    /** A clicked stack is still in the inventory (as of the last tick). */
    boolean pending() {
        return pending;
    }

    private boolean pending;

    /** Called every client tick while the Trades menu is open; {@code mayClick} false holds the next click back. */
    Result tick(Minecraft client, AbstractContainerScreen<?> screen, boolean mayClick, long now) {
        AbstractContainerMenu menu = screen.getMenu();
        if (containerId == Integer.MIN_VALUE) {
            containerId = menu.containerId;
        } else if (menu.containerId != containerId) {
            return Result.MENU_CHANGED;
        }
        if (AutoSellFeature.noSellSlot(menu)) {
            return Result.NO_SELL_SLOT;
        }
        Integer retry = null;
        boolean waiting = false;
        for (Map.Entry<Integer, Click> e : clicked.entrySet()) {
            Click c = e.getValue();
            int slot = e.getKey();
            ItemStack st = slot < menu.slots.size() ? menu.slots.get(slot).getItem() : ItemStack.EMPTY;
            if (!BazaarFlipMenus.isProduct(st, id, name)) {
                if (!c.gone) {
                    c.gone = true;
                    sold += c.count;
                }
                continue;
            }
            if (c.gone) { // the server put it back: the click's prediction was not a sale
                c.gone = false;
                sold -= c.count;
            }
            waiting = true;
            if (now - c.atMs > RECLICK_MS) {
                if (c.tries >= 2 || !mayClick) { // a held-back retry (the daily limit) is a refusal too
                    return Result.REFUSED;
                }
                retry = slot;
            }
        }
        pending = waiting;
        if (waitTicks > 0) {
            waitTicks--;
            return Result.WORKING;
        }
        Slot next = retry != null ? menu.slots.get(retry) : unitsClicked < maxUnits ? nextStack(menu) : null;
        if (next == null) {
            return waiting ? Result.WORKING : Result.DONE;
        }
        int count = next.getItem().getCount(); // before the click: its prediction empties the slot
        if (mayClick && BazaarFlipFeature.sellClick(client, screen, next.index)) {
            lastClickMs = now;
            Click c = clicked.get(next.index);
            if (c == null) {
                clicked.put(next.index, new Click(count, now));
                unitsClicked += count;
            } else {
                c.tries++;
                c.atMs = now;
            }
            waitTicks = AUTO_SELL ? AutoSellFeature.sellGapTicks() : 1;
        }
        return Result.WORKING;
    }

    private Slot nextStack(AbstractContainerMenu menu) {
        for (Slot slot : BazaarFlipMenus.playerSlots(menu)) {
            if (!clicked.containsKey(slot.index) && BazaarFlipMenus.isProduct(slot.getItem(), id, name)
                    && !com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(slot.getItem())) {
                return slot;
            }
        }
        return null;
    }
}
