package com.killer560.hub.autoreclaim;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;

/**
 * Cheat build: reclaims every match in the inventory through Hypixel's /reclaim, then for each storage page with a match
 * pulls what fits, reclaims it and shift-clicks it back into that page (again while the page holds more than fits).
 * What /reclaim hands over stays in the inventory.
 * <p>
 * The /reclaim flow (logger capture): {@code /reclaim} opens "Reclaim Menu"; a shift-click of an inventory item moves it
 * to slot 22; when accepted slot 25 becomes an anvil "Reclaim item"; a PICKUP click there processes the claim and slot 25
 * turns back into a pane; closing the menu returns the item. One item per opening. Nothing but those two slots, storage
 * page items and inventory items is ever clicked. Every send goes through {@link ActionGate}.
 */
public final class ReclaimMenu {

    private enum St { IDLE, PULL_OPEN, PULL_CLICK, RECLAIM_OPEN, ANVIL, BACK_OPEN, BACK_CLICK }

    static final String TITLE = "Reclaim Menu";
    private static final int ITEM_SLOT = 22;
    private static final int ANVIL_SLOT = 25;
    private static final int OPEN_TIMEOUT = 40;
    private static final int SETTLE = 3;
    private static final int ANVIL_TIMEOUT = 20;
    private static final int DONE_TIMEOUT = 40;
    private static final int MAX_PUTS = 200;
    private static final int MAX_ROUNDS = 8;

    private static St st = St.IDLE;
    private static boolean registered;
    private static final List<String> pulls = new ArrayList<>();
    private static String page; // the storage command being worked on, null for the inventory's own items
    private static int ticks;
    private static String invKey;
    private static int invSlot;
    private static boolean claimed;
    private static boolean anvilGone;
    private static int claims;
    private static int pulled;
    private static int reclaimed;
    private static int refused;
    private static int returned;
    private static int puts;
    private static int rounds;
    private static boolean more; // the page holds matches that did not fit
    private static int lastClick;
    private static int backClicks;
    private static final List<String> borrowed = new ArrayList<>(); // keys of what this round pulled
    private static final java.util.BitSet mine = new java.util.BitSet(); // inventory slots filled before this round
    private static final java.util.Set<String> handled = new java.util.HashSet<>(); // uuids never pulled or put again
    private static final java.util.BitSet done = new java.util.BitSet(); // and slots, for items that have no uuid

    private ReclaimMenu() {
    }

    public static boolean isRunning() {
        return st != St.IDLE;
    }

    /** Starts a run over the storage commands in {@code pullCommands} ("enderchest 3", "backpack 2", "accessories"). */
    static void start(List<String> pullCommands) {
        start(pullCommands, false);
    }

    /** The /reclaim menu's "Reclaim Inventory" button: only what the inventory holds right now, in the menu that is open. */
    public static void startInventory() {
        start(List.of(), true);
    }

    private static void start(List<String> pullCommands, boolean menuOpen) {
        Minecraft mc = Minecraft.getInstance();
        if (st != St.IDLE || mc.player == null) { // the chat screen is still open here; the first tick finds it closed
            return;
        }
        if (!registered) {
            registered = true;
            ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("ReclaimMenu.tick", ReclaimMenu::tick));
            MacroStop.register("Auto Reclaim", MacroStop.Kind.CLICK, ReclaimMenu::isRunning, why -> stop("you pressed " + why));
        }
        pulls.clear();
        pulls.addAll(pullCommands);
        pulled = reclaimed = refused = returned = puts = rounds = 0;
        handled.clear();
        done.clear();
        borrowed.clear();
        page = null;
        ModChat.send(AutoReclaimFeature.CHAT, ModChat.text("Started."));
        if (find(mc.player.getInventory()) >= 0) {
            st = St.RECLAIM_OPEN;
            ticks = menuOpen ? SETTLE : -1; // an open menu takes the first item on the next tick
        } else if (!pulls.isEmpty()) {
            nextPage();
        } else {
            st = St.PULL_OPEN; // so stop() reports
            stop("nothing in your inventory that /reclaim takes" + protectedNote(mc.player.getInventory()));
        }
    }

    static void stop(String why) {
        if (st == St.IDLE) {
            return;
        }
        st = St.IDLE;
        Minecraft mc = Minecraft.getInstance();
        if (McCompat.screen(mc) instanceof AbstractContainerScreen<?> && mc.player != null) {
            mc.player.closeContainer();
        }
        ModChat.send(AutoReclaimFeature.CHAT, ModChat.text("Stopped: " + why + ". Pulled " + pulled + ", reclaimed "
                + reclaimed + (returned > 0 ? ", put back " + returned : "")
                + (refused > 0 ? ", " + refused + " not accepted by /reclaim" : "")
                + (borrowed.isEmpty() ? "" : ", " + borrowed.size() + " pulled item(s) still in your inventory") + "."));
    }

    private static String protectedNote(Inventory inv) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            if (ReclaimRules.reason(inv.getItem(i)) != null
                    && com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(inv.getItem(i))) {
                n++;
            }
        }
        return n > 0 ? "; " + n + " protected item(s) left alone" : "";
    }

    private static boolean wanted(net.minecraft.world.item.ItemStack stack) {
        return ReclaimRules.reason(stack) != null && !handled.contains(key(stack))
                && !com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(stack);
    }

    /** The item's SkyBlock uuid, else its id, else its name. */
    private static String key(net.minecraft.world.item.ItemStack stack) {
        var tag = com.killer560.hub.util.ItemNbt.view(stack);
        String uuid = tag == null ? "" : tag.getStringOr("uuid", "");
        if (!uuid.isEmpty()) {
            return uuid;
        }
        String id = tag == null ? "" : tag.getStringOr("id", "");
        return "id:" + (id.isEmpty() ? stack.getHoverName().getString() : id);
    }

    private static int find(Inventory inv) {
        for (int i = 0; i < 36; i++) {
            if (!done.get(i) && wanted(inv.getItem(i))) {
                return i;
            }
        }
        return -1;
    }

    private static void nextPage() {
        borrowed.clear();
        mine.clear();
        if (pulls.isEmpty()) {
            stop("done" + protectedNote(Minecraft.getInstance().player.getInventory()));
            return;
        }
        String next = pulls.remove(0);
        rounds = next.equals(page) ? rounds + 1 : 0;
        page = next;
        open(St.PULL_OPEN);
    }

    private static void open(St to) {
        st = to;
        ticks = -1; // the command has not gone out yet
    }

    /** The reclaim phase is over: what was borrowed goes home, else on to the next page. */
    private static void phaseEnd() {
        if (borrowed.isEmpty()) {
            nextPage();
        } else {
            backClicks = 2 * borrowed.size();
            open(St.BACK_OPEN);
        }
    }

    /** The open screen is the storage page this round asked for, never another menu. */
    private static boolean isPage(AbstractContainerScreen<?> c) {
        String title = c.getTitle().getString();
        return com.killer560.hub.storageoverlay.StoragePages.isStoragePageTitle(title)
                || com.killer560.hub.accadvisor.AccessoryAdvisor.page(title) != null;
    }

    private static void tick(Minecraft mc) {
        if (st == St.IDLE) {
            return;
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            st = St.IDLE;
            return;
        }
        var screen = McCompat.screen(mc);
        AbstractContainerScreen<?> c = screen instanceof AbstractContainerScreen<?> a ? a : null;
        if (ticks < 0) { // the command for this step has not gone out yet
            if (screen != null) {
                stop("another screen opened");
            } else if (ActionGate.tryAct(ActionGate.Actor.AUTO_RECLAIM_CMD)) {
                mc.player.connection.sendCommand(st == St.RECLAIM_OPEN ? "reclaim" : page);
                ticks = 0;
            }
            return;
        }
        ticks++;
        switch (st) {
            case PULL_OPEN, BACK_OPEN -> {
                if (c != null && isPage(c) && ticks >= SETTLE) {
                    st = st == St.PULL_OPEN ? St.PULL_CLICK : St.BACK_CLICK;
                    lastClick = -100;
                    more &= st == St.BACK_CLICK; // the put-back must not forget what did not fit
                } else if (ticks > OPEN_TIMEOUT) {
                    if (st == St.BACK_OPEN) {
                        stop("the storage page did not open again");
                    } else {
                        nextPage(); // skipped
                    }
                }
            }
            case PULL_CLICK -> pullOne(mc, c);
            case BACK_CLICK -> putBack(mc, c);
            case RECLAIM_OPEN -> {
                if (c != null && TITLE.equals(c.getTitle().getString()) && ticks >= SETTLE) {
                    putOne(mc, c);
                } else if (ticks > OPEN_TIMEOUT) {
                    stop("/reclaim did not open");
                }
            }
            case ANVIL -> anvil(mc, c);
            default -> {
            }
        }
    }

    private static void pullOne(Minecraft mc, AbstractContainerScreen<?> c) {
        if (c == null) {
            stop("the storage page closed");
            return;
        }
        Inventory inv = mc.player.getInventory();
        int free = 0;
        for (int i = 0; i < 36; i++) {
            if (inv.getItem(i).isEmpty()) {
                free++;
            }
        }
        for (Slot s : c.getMenu().slots) {
            if (s.container instanceof Inventory || !wanted(s.getItem())) {
                continue;
            }
            if (free < (borrowed.isEmpty() ? 1 : 2)) { // one slot stays free for what /reclaim hands over
                more = true;
                break;
            }
            if (ActionGate.tryAct(ActionGate.Actor.AUTO_RECLAIM_MENU, c)) {
                if (borrowed.isEmpty()) {
                    for (int i = 0; i < 36; i++) {
                        mine.set(i, !inv.getItem(i).isEmpty());
                        if (inv.getItem(i).isEmpty()) {
                            done.clear(i);
                        }
                    }
                }
                String name = s.getItem().getHoverName().getString();
                String k = key(s.getItem());
                mc.gameMode.handleContainerInput(c.getMenu().containerId, s.index, 0, ContainerInput.QUICK_MOVE, mc.player);
                borrowed.add(k);
                pulled++;
                lastClick = ticks;
                ModChat.log(AutoReclaimFeature.CHAT, ModChat.text("Pulled " + name));
            }
            return;
        }
        if (ticks - lastClick < SETTLE + 2) {
            return; // a click that landed beside another one may be undone by the server: look again before leaving
        }
        mc.player.closeContainer();
        if (borrowed.isEmpty()) {
            if (more) {
                stop("inventory full");
            } else {
                nextPage();
            }
            return;
        }
        open(St.RECLAIM_OPEN);
    }

    private static void putBack(Minecraft mc, AbstractContainerScreen<?> c) {
        if (c == null) {
            stop("the storage page closed");
            return;
        }
        if (ticks < SETTLE + 2 || ticks - lastClick < SETTLE + 2) {
            return; // let the server answer before looking
        }
        for (Slot s : c.getMenu().slots) {
            if (backClicks > 0 && s.container instanceof Inventory && !mine.get(s.getContainerSlot())
                    && !s.getItem().isEmpty() && borrowed.contains(key(s.getItem()))) {
                if (ActionGate.tryAct(ActionGate.Actor.AUTO_RECLAIM_MENU, c)) {
                    mc.gameMode.handleContainerInput(c.getMenu().containerId, s.index, 0, ContainerInput.QUICK_MOVE, mc.player);
                    backClicks--;
                    lastClick = ticks - SETTLE - 1; // the next one may follow at once
                }
                return;
            }
        }
        Inventory inv = mc.player.getInventory();
        int stuck = 0;
        for (int i = 0; i < 36; i++) {
            if (!mine.get(i) && !inv.getItem(i).isEmpty() && borrowed.contains(key(inv.getItem(i)))) {
                stuck++;
            }
        }
        returned += borrowed.size() - Math.min(stuck, borrowed.size());
        while (borrowed.size() > stuck) {
            borrowed.remove(borrowed.size() - 1);
        }
        mc.player.closeContainer();
        if (stuck > 0) {
            stop("the storage page did not take " + stuck + " item(s) back");
            return;
        }
        if (more && rounds < MAX_ROUNDS) {
            pulls.add(0, page);
        }
        nextPage();
    }

    private static void putOne(Minecraft mc, AbstractContainerScreen<?> c) {
        int want = find(mc.player.getInventory());
        if (want < 0 || puts >= MAX_PUTS) {
            mc.player.closeContainer();
            phaseEnd();
            return;
        }
        Slot slot = null;
        for (Slot s : c.getMenu().slots) {
            if (s.container instanceof Inventory && s.getContainerSlot() == want) {
                slot = s;
            }
        }
        if (slot == null) {
            stop("the /reclaim menu does not show your inventory");
        } else if (ActionGate.tryAct(ActionGate.Actor.AUTO_RECLAIM_MENU, c)) {
            invKey = key(slot.getItem());
            invSlot = want;
            mc.gameMode.handleContainerInput(c.getMenu().containerId, slot.index, 0, ContainerInput.QUICK_MOVE, mc.player);
            puts++;
            claimed = false;
            claims = 0;
            ticks = 0;
            st = St.ANVIL;
        }
    }

    private static boolean anvilShown(AbstractContainerScreen<?> c) {
        return c.getMenu().slots.size() > ANVIL_SLOT && c.getMenu().getSlot(ANVIL_SLOT).getItem().is(Items.ANVIL);
    }

    private static void anvil(Minecraft mc, AbstractContainerScreen<?> c) {
        if (c == null || !TITLE.equals(c.getTitle().getString())) {
            stop("the /reclaim menu closed");
            return;
        }
        boolean shown = anvilShown(c);
        if (!claimed) {
            if (shown && ActionGate.tryAct(ActionGate.Actor.AUTO_RECLAIM_MENU, c)) {
                mc.gameMode.handleContainerInput(c.getMenu().containerId, ANVIL_SLOT, 0, ContainerInput.PICKUP, mc.player);
                claimed = true;
                anvilGone = false;
                ticks = 0;
            } else if (!shown && ticks > ANVIL_TIMEOUT) {
                if (claims == 0) {
                    refused++;
                    handled.add(invKey);
                }
                finishItem(mc, claims == 0 ? "/reclaim did not accept it" : "reclaimed");
            }
        } else if (!shown) {
            if (!anvilGone) {
                anvilGone = true;
                reclaimed++;
                claims++;
            }
            // An item with a second claim gets the button again while it still says it can be reclaimed.
            var in = c.getMenu().getSlot(ITEM_SLOT).getItem();
            if (claims < 4 && ticks <= SETTLE + 2 && ReclaimRules.reason(in) != null) {
                return;
            }
            // Done: it may still read as a match, never again. Without a uuid only its slot can tell it from a twin.
            if (invKey.startsWith("id:")) {
                done.set(invSlot);
            } else {
                handled.add(invKey);
            }
            finishItem(mc, "reclaimed");
        } else if (anvilGone) {
            claimed = false;
            ticks = 0;
        } else if (ticks > DONE_TIMEOUT) {
            stop("the claim did not finish");
        }
    }

    /** Closes the menu (the item comes back) and reopens it while something is left. */
    private static void finishItem(Minecraft mc, String what) {
        ModChat.log(AutoReclaimFeature.CHAT, ModChat.text("Inventory slot " + invSlot + ": " + what));
        mc.player.closeContainer();
        if (find(mc.player.getInventory()) >= 0) {
            open(St.RECLAIM_OPEN);
        } else {
            phaseEnd();
        }
    }

    /** For the testkit. */
    public static int[] counts() {
        return new int[]{pulled, reclaimed, refused};
    }
}
