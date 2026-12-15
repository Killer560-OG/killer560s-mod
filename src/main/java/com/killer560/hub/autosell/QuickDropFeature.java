package com.killer560.hub.autosell;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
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
 * all throws 2 s). A "cannot drop" line skips that identity, and a "double tap" line leaves that stack, until the next join.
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
    /** "You cannot drop items yet!" is temporary: no throws until this tick. */
    private static int holdUntilTick;
    /** Throws awaiting the server's answer, by slot index. */
    private static final java.util.Map<Integer, Throw> pending = new java.util.HashMap<>();
    private static final java.util.Map<Integer, Integer> retries = new java.util.HashMap<>();
    /** Stacks thrown since the screen opened, for the testkit. */
    private static int thrownCount;
    /** Stacks Hypixel wants a double tap for: never thrown again this join, so its protection holds. */
    private static final Set<String> kept = new HashSet<>();
    private static int doubleTapTick = -1;

    private record Throw(int tick, String key) {
    }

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
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            refused.clear();
            kept.clear();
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
                doubleTapTick = tickNo;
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
                    && !kept.contains(key(stack)) && !com.killer560.hub.itemprotect.ItemProtect.isProtectedItem(stack)) {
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
        pending.put(slot.index, new Throw(tickNo, key(slot.getItem())));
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
    }

    /** True while the server may still refuse a throw, or throws are held. */
    public static boolean awaiting() {
        return !pending.isEmpty() || tickNo < holdUntilTick;
    }

    /** Puts the refused throws back up for another try. False while throws are held. */
    public static boolean recheck(AbstractContainerMenu menu, Set<Integer> skip) {
        if (tickNo < holdUntilTick) {
            return false;
        }
        pending.entrySet().removeIf(e -> {
            Throw t = e.getValue();
            if (tickNo - t.tick() < 20) {
                return false;
            }
            ItemStack stack = menu.getSlot(e.getKey()).getItem();
            if (!stack.isEmpty() && doubleTapTick >= t.tick() && t.key().equals(key(stack))) {
                if (kept.add(t.key())) {
                    ModChat.log("AutoSell", ModChat.text("Quick Drop left " + stack.getHoverName().getString()
                            + ": Hypixel wants a double tap to drop it"));
                }
            } else if (!stack.isEmpty() && retries.merge(e.getKey(), 1, Integer::sum) <= 3) {
                skip.remove(e.getKey());
            }
            return true;
        });
        return true;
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
