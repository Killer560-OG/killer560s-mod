package com.killer560.hub.autosell;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PingTracker;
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
 * armor, the crafting grid or the off hand; the held hotbar slot is included. The never-sell list always wins.
 * <p>
 * A stack still there 1 s after its throw was refused and is thrown again, 3 times at most ("cannot drop items yet" also holds
 * all throws 2 s). A "cannot drop" line skips that identity until the next join.
 * <p>
 * Hypixel's "double tap to drop" setting refuses the first drop press on a protected item (its line plus the stack put back)
 * and lets the next press within about a second through, counted per player and not per slot. The refused stack is pressed
 * again as soon as it is back in its slot, in a later tick. Once that line was seen the account is known to want double
 * taps until the next join: a put-back stack is pressed again without waiting for the line, and no other stack starts
 * while a first press is unanswered, so another stack's press never takes the second tap.
 */
public final class QuickDropFeature {

    /** Ticks (or the round trip) no other stack starts after a first tap on a double-tap account: the refusal is due by then. */
    private static final int ANSWER_TICKS = 5;
    /** A press on the same slot this soon after its refused one is the pair's second tap: Hypixel took one 0.68 s after the
     *  first and refused one 1.3 s after. */
    private static final int TAP_WINDOW_TICKS = 15;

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
    /** "You cannot drop items yet!" is temporary: no throws until this tick. */
    private static int holdUntilTick;
    /** Throws awaiting the server's answer, by slot index. */
    private static final java.util.Map<Integer, Throw> pending = new java.util.HashMap<>();
    private static final java.util.Map<Integer, Integer> retries = new java.util.HashMap<>();
    /** Stacks thrown since the screen opened, for the testkit. */
    private static int thrownCount;
    /** This account has Hypixel's "double tap to drop" on: its refusal line was seen this join. */
    private static boolean doubleTap;
    /** The slot whose refused stack is pressed again before any other, and the slot of the last throw; -1 for none. */
    private static int again = -1;
    private static int lastSlot = -1;

    /** @param first a first tap on a double-tap account: no other stack starts until Hypixel has answered it */
    private record Throw(int tick, String key, boolean first) {
    }

    private QuickDropFeature() {
    }

    public static void register() {
        PingTracker.register();
        PingTracker.addDemand(() -> AutoSellConfig.getInstance().isQuickDropEnabled());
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
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            refused.clear();
            doubleTap = false;
        });
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (lastThrown == null || tickNo - lastThrownTick >= 60) {
                return;
            }
            String text = ChatFormatting.stripFormatting(message.getString()).toLowerCase(java.util.Locale.ROOT);
            // Only the server's own line: another player's chat always starts with their name.
            if (text.startsWith("you cannot drop items yet")) {
                holdUntilTick = tickNo + 40;
            } else if (text.startsWith("you cannot drop")) {
                refused.add(lastThrown);
            } else if (text.startsWith("you must double tap the drop button")) {
                doubleTap = true;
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
     *  not on the never-sell list, was not refused by the server and is not an Item Protect item; null when none is left. */
    public static Slot nextListed(AbstractContainerMenu menu, Set<Integer> skip) {
        if (tapDue(menu, skip)) {
            return menu.getSlot(again);
        }
        AutoSellConfig cfg = AutoSellConfig.getInstance();
        for (Slot slot : menu.slots) {
            if (listed(slot, skip, cfg)) {
                return slot;
            }
        }
        return null;
    }

    /** True when the next throw is the second press of a double tap: Hypixel's window does not wait for a caller's own pacing. */
    public static boolean tapDue(AbstractContainerMenu menu, Set<Integer> skip) {
        return again >= 0 && again < menu.slots.size() && listed(menu.getSlot(again), skip, AutoSellConfig.getInstance());
    }

    private static boolean listed(Slot slot, Set<Integer> skip, AutoSellConfig cfg) {
        ItemStack stack = slot.getItem();
        if (stack.isEmpty() || !AutoSellFeature.isOwnInventorySlot(slot) || skip.contains(slot.index)) {
            return false;
        }
        String id = AutoSellFeature.keepOrIdentity(stack, cfg.isKeepMaxSkeletonMaster());
        return id != null && !refused.contains(id) && !cfg.getNeverSellIdentities().contains(id)
                && cfg.getSellIdentities().contains(id) && !com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(stack);
    }

    /** Throws the whole stack in {@code slot} (one click, the caller holds the {@link ActionGate} turn) and marks it done in {@code skip}. */
    public static void throwSlot(Minecraft client, AbstractContainerMenu menu, Slot slot, Set<Integer> skip) {
        skip.add(slot.index);
        // Straight after its own refused press this is the pair's second tap; any other press on a double-tap account is a first.
        boolean second = slot.index == again && slot.index == lastSlot && tickNo - lastThrownTick <= TAP_WINDOW_TICKS;
        again = -1;
        lastSlot = slot.index;
        lastThrown = AutoSellFeature.keepOrIdentity(slot.getItem(), AutoSellConfig.getInstance().isKeepMaxSkeletonMaster());
        lastThrownTick = tickNo;
        pending.put(slot.index, new Throw(tickNo, key(slot.getItem()), doubleTap && !second));
        thrownCount++;
        lastThrowNanos = System.nanoTime();
        client.gameMode.handleContainerInput(menu.containerId, slot.index, 1, ContainerInput.THROW, client.player);
    }

    private static String key(ItemStack stack) {
        net.minecraft.nbt.CompoundTag tag = com.killer560.hub.util.ItemNbt.view(stack);
        String uuid = tag == null ? null : tag.getStringOr("uuid", null);
        return uuid != null ? uuid : AutoSellFeature.identityOf(stack);
    }

    /** Forgets earlier throws: a new inventory opening or sorter run. */
    public static void reset() {
        pending.clear();
        retries.clear();
        again = -1;
        lastSlot = -1;
    }

    /** True while the server may still refuse a throw, or throws are held. */
    public static boolean awaiting() {
        return !pending.isEmpty() || tickNo < holdUntilTick;
    }

    /** Puts the refused throws back up for another press. False while no throw may go out: throws are held, or a first tap is unanswered. */
    public static boolean recheck(AbstractContainerMenu menu, Set<Integer> skip) {
        if (tickNo < holdUntilTick) {
            return false;
        }
        boolean free = true;
        for (var it = pending.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            Throw t = e.getValue();
            int age = tickNo - t.tick();
            ItemStack stack = menu.getSlot(e.getKey()).getItem();
            // The same stack back in its slot on a double-tap account: Hypixel refused that press, the next one drops it.
            boolean tap = doubleTap && !stack.isEmpty() && t.key().equals(key(stack));
            if (!tap && age < 20) {
                free &= !t.first() || age >= PingTracker.answerTicks(ANSWER_TICKS);
                continue;
            }
            it.remove();
            if (stack.isEmpty()) {
                continue;
            }
            if (retries.merge(e.getKey(), 1, Integer::sum) <= 3) {
                skip.remove(e.getKey());
                again = tap ? e.getKey() : again;
            } else if (tap) {
                ModChat.log("AutoSell", ModChat.text("Quick Drop left " + stack.getHoverName().getString()
                        + ": Hypixel refused 4 drop presses"));
            }
        }
        return free;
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
            reset();
        }
        if (!cfg.isQuickDropEnabled() || client.player == null || client.gameMode == null) {
            return;
        }
        AbstractContainerMenu menu = screen.getMenu();
        if (idleTicks++ < cfg.getQuickDropDelayTenths() * 2 || !recheck(menu, thrown)) {
            return;
        }
        if (!menu.getCarried().isEmpty() || System.nanoTime() - lastThrowNanos < 60_000_000L) {
            return;
        }
        Slot slot = nextListed(menu, thrown);
        if (slot != null && ActionGate.tryAct(ActionGate.Actor.QUICK_DROP, screen)) {
            throwSlot(client, menu, slot, thrown);
        }
    }
}
