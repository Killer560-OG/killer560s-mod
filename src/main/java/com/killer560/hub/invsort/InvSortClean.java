package com.killer560.hub.invsort;

import com.killer560.hub.autosell.AutoSellConfig;
import com.killer560.hub.autosell.AutoSellFeature;
import com.killer560.hub.autosell.QuickDropFeature;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;

import java.util.HashSet;
import java.util.Set;

/**
 * Sell/Drop Listed Items Before Sorting (invsort-selldrop-1204, killer560 2026-12-04: "if i do invsort with something in my
 * inventory that is a sell item or drop item thing then have it sell/drop it before it sorts"). The step between the start of
 * a run and its loadout, storage and sort. Selling is Auto Sell's own: this opens {@code /trades}, Auto Sell sells the sell
 * list in that menu by itself, and the menu is closed again. Listed items are thrown only with Auto Sell off and Quick Drop
 * on (its own helper, one whole-stack throw per tick through {@link ActionGate}): a sale that fails never throws anything.
 * Item Protect items and the never-sell list are never sold or dropped.
 */
final class InvSortClean {

    private enum Phase { SELL_OPEN, SELL_WAIT, CLOSE, DROP }

    private static final int OPEN_TICKS = 60;
    private static final int SELL_TICKS = 400;

    private Phase phase;
    private int ticks;
    private int quiet;
    private boolean seenRunning;
    private final Set<Integer> thrown = new HashSet<>();

    private InvSortClean(Phase phase) {
        this.phase = phase;
    }

    /** A step for this inventory, or null when nothing in it is on a list (no sell menu is opened for nothing). */
    static InvSortClean create(Minecraft client) {
        AbstractContainerMenu menu = client.player.inventoryMenu;
        boolean sell = false;
        for (Slot slot : menu.slots) {
            sell |= AutoSellFeature.isOwnInventorySlot(slot) && AutoSellFeature.isSellListed(slot.getItem());
        }
        if (!sell) {
            return null;
        }
        AutoSellConfig cfg = AutoSellConfig.getInstance();
        if (cfg.isEnabled()) {
            return new InvSortClean(Phase.SELL_OPEN);
        }
        if (cfg.isQuickDropEnabled()) {
            QuickDropFeature.reset();
            return new InvSortClean(Phase.DROP);
        }
        say("Auto Sell is off, so nothing was sold before the sort.");
        return null;
    }

    private static void say(String text) {
        ModChat.send(InventorySorterCommands.FEATURE, ModChat.text(text));
    }

    /** @return true when this step is finished; {@code mayAct}: the executor's pacing says a command or click may go out now */
    boolean tick(Minecraft client, boolean mayAct) {
        ticks++;
        var screen = McCompat.screen(client);
        switch (phase) {
            case SELL_OPEN -> {
                if (screen instanceof AbstractContainerScreen<?> c && AutoSellFeature.isSellScreen(c, AutoSellConfig.getInstance())) {
                    go(Phase.SELL_WAIT);
                } else if (ticks > OPEN_TICKS) {
                    say("Could not open the Trades menu (it needs a Booster Cookie), so nothing was sold before the sort.");
                    go(Phase.CLOSE);
                } else if (screen == null && ticks == 1 && mayAct) {
                    client.player.connection.sendCommand("trades");
                    ModChat.log(InventorySorterCommands.FEATURE, ModChat.text("Opening /trades to sell listed items first"));
                } else if (screen == null && ticks == 1) {
                    ticks = 0; // not still yet: ask again next tick
                }
            }
            case SELL_WAIT -> {
                boolean running = Activities.isRunning("autosell");
                seenRunning |= running;
                quiet = running ? 0 : quiet + 1;
                if (!(screen instanceof AbstractContainerScreen<?>) || quiet >= (seenRunning ? 10 : 30) || ticks > SELL_TICKS) {
                    go(Phase.CLOSE);
                }
            }
            case CLOSE -> {
                if (screen == null) {
                    return true;
                } else if (ActionGate.tryAct(ActionGate.Actor.INVENTORY_SORTER, screen)) {
                    client.player.closeContainer();
                }
            }
            case DROP -> {
                if (screen != null) {
                    return ticks > OPEN_TICKS; // let a screen close first, then give up
                }
                AbstractContainerMenu menu = client.player.inventoryMenu;
                if (!QuickDropFeature.recheck(menu, thrown)) {
                    return false;
                }
                Slot slot = menu.getCarried().isEmpty() ? QuickDropFeature.nextListed(menu, thrown) : null;
                if (slot == null) {
                    return !QuickDropFeature.awaiting(); // sorting now would move a stack the server is still to refuse
                }
                if (mayAct && ActionGate.tryActHeadless(ActionGate.Actor.INVENTORY_SORTER, menu)) {
                    QuickDropFeature.throwSlot(client, menu, slot, thrown);
                    InventorySorterExecutor.paced();
                }
            }
        }
        return false;
    }

    /** The next throw is the second press of a double tap: it goes out without the sorter's wait between moves. */
    boolean tapDue(Minecraft client) {
        return phase == Phase.DROP && QuickDropFeature.tapDue(client.player.inventoryMenu, thrown);
    }

    private void go(Phase next) {
        phase = next;
        ticks = 0;
    }
}
