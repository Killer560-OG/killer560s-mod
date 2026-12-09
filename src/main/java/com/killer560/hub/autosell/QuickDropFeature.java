package com.killer560.hub.autosell;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.HashSet;
import java.util.Set;

/**
 * Quick Drop (killer560, 2026-11-30: "a quick drop option ... if i open my inventory then it will drop them ... only works if
 * my inventory is open and no other action happens for x amount of time ... a slider bar from 0 to 5 seconds").
 * <p>
 * While the player's OWN inventory screen is open and he has not clicked, pressed a key or scrolled for the Quick Drop Delay,
 * it throws the stacks whose identity is on the Auto Sell list (one list for both; Quick Drop has none of its own) out, one
 * throw click (button 1, the whole stack) per tick through {@link ActionGate}. Any click, key press or scroll of his resets
 * the wait and so stops it on the next tick; mouse movement does not. Only the 36 main and hotbar slots are touched, never
 * armor, the crafting grid or the off hand; the held hotbar slot is included. The never-sell list always wins. Each slot is
 * thrown once per opening, and a "cannot drop" line from the server marks that identity skipped until the next join; "cannot drop items yet" only holds throws 2 s and retries.
 */
public final class QuickDropFeature {

    private static int idleTicks;
    /** The inventory screen the state below belongs to. */
    private static InventoryScreen screenSeen;
    private static final Set<Integer> thrown = new HashSet<>();
    private static final Set<String> refused = new HashSet<>();
    private static String lastThrown;
    private static int lastThrownTick;
    /** A client tick that runs right after a stalled one must not put a second throw into the same server tick. */
    private static long lastThrowNanos;
    private static int tickNo;
    private static int lastThrownSlot = -1;
    /** "You cannot drop items yet!" is temporary: no throws until this tick. */
    private static int holdUntilTick;
    /** Throws the server may have silently refused: slot index to the tick it was thrown; a slot still full a few ticks later is thrown again. */
    private static final java.util.Map<Integer, Integer> pending = new java.util.HashMap<>();
    private static final java.util.Map<Integer, Integer> retries = new java.util.HashMap<>();
    /** Stacks thrown since the screen opened, for the testkit. */
    private static int thrownCount;

    private QuickDropFeature() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("QuickDropFeature.tick", QuickDropFeature::tick));
        // Only his own input resets the wait: our throws go through handleContainerInput, not these screen events.
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof InventoryScreen)) {
                return;
            }
            ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> touch());
            ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> touch());
            ScreenMouseEvents.allowMouseScroll(screen).register((s, mx, my, sx, sy) -> touch());
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> refused.clear());
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (lastThrown == null || tickNo - lastThrownTick >= 60) {
                return;
            }
            String text = ChatFormatting.stripFormatting(message.getString()).toLowerCase(java.util.Locale.ROOT);
            if (text.contains("cannot drop items yet")) {
                thrown.remove(lastThrownSlot);
                holdUntilTick = tickNo + 40;
            } else if (text.contains("cannot drop")) {
                refused.add(lastThrown);
            }
        });
    }

    private static boolean touch() {
        idleTicks = 0;
        return true;
    }

    public static int thrownCount() {
        return thrownCount;
    }

    /** The next own-inventory stack to throw out: its identity is on the Auto Sell list, is
     *  not on the never-sell list, was not refused by the server and is not an Item Protect item (only when {@code honorProtect}: Quick Drop itself never asked, and the extra check made its throws bunch up on 26.2); null when none is left. */
    public static Slot nextListed(AbstractContainerMenu menu, Set<Integer> skip, boolean honorProtect) {
        AutoSellConfig cfg = AutoSellConfig.getInstance();
        Set<String> sell = cfg.getSellIdentities();
        boolean keep = cfg.isKeepMaxSkeletonMaster();
        for (Slot slot : menu.slots) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || !AutoSellFeature.isOwnInventorySlot(slot) || skip.contains(slot.index)) {
                continue;
            }
            String id = AutoSellFeature.keepOrIdentity(stack, keep);
            if (id != null && !refused.contains(id) && !cfg.getNeverSellIdentities().contains(id)
                    && sell.contains(id)
                    && !(honorProtect && com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(stack))) {
                return slot;
            }
        }
        return null;
    }

    /** Throws the whole stack in {@code slot} (one click, the caller holds the {@link ActionGate} turn) and marks it done in {@code skip}. */
    public static void throwSlot(Minecraft client, AbstractContainerMenu menu, Slot slot, Set<Integer> skip) {
        skip.add(slot.index);
        lastThrown = AutoSellFeature.keepOrIdentity(slot.getItem(), AutoSellConfig.getInstance().isKeepMaxSkeletonMaster());
        lastThrownTick = tickNo;
        lastThrownSlot = slot.index;
        pending.put(slot.index, tickNo);
        thrownCount++;
        lastThrowNanos = System.nanoTime();
        client.gameMode.handleContainerInput(menu.containerId, slot.index, 1, ContainerInput.THROW, client.player);
    }

    private static void tick(Minecraft client) {
        tickNo++;
        if (!(McCompat.screen(client) instanceof InventoryScreen screen)) {
            screenSeen = null;
            return;
        }
        AutoSellConfig cfg = AutoSellConfig.getInstance();
        if (screen != screenSeen) {
            screenSeen = screen;
            idleTicks = 0;
            thrown.clear();
            pending.clear();
            retries.clear();
        }
        if (!cfg.isQuickDropEnabled() || client.player == null || client.gameMode == null) {
            return;
        }
        if (idleTicks++ < cfg.getQuickDropDelayTenths() * 2 || tickNo < holdUntilTick) {
            return;
        }
        AbstractContainerMenu menu = screen.getMenu();
        pending.entrySet().removeIf(e -> {
            int age = tickNo - e.getValue();
            if (age < 4) {
                return false;
            }
            if (menu.getSlot(e.getKey()).getItem().isEmpty()) {
                return age >= 20;
            }
            if (retries.merge(e.getKey(), 1, Integer::sum) <= 3) {
                thrown.remove(e.getKey());
            }
            return true;
        });
        if (!menu.getCarried().isEmpty() || System.nanoTime() - lastThrowNanos < 60_000_000L) {
            return;
        }
        Slot slot = nextListed(menu, thrown, false);
        if (slot != null && ActionGate.tryAct(ActionGate.Actor.QUICK_DROP, screen)) {
            throwSlot(client, menu, slot, thrown);
        }
    }
}
