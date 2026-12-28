package com.killer560.hub.playerstats;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.AutoHooks;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.mixin.MultiPlayerGameModeInvoker;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The hand while an automated warp waits for mana. The server gives back a share of the maximum every second, and the
 * maximum counts the held sword's Intelligence, so the hotbar's sword with the most of it (a Hyperion gives ~40% more a
 * second than an Aspect of the Void) is held until the warp can be paid for. The warp waits either way: no tick is spent.
 * Between the uses of a clear only the server is told to hold it ({@link #idle}).
 */
public final class ManaHand {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-playerstats");

    private static final Pattern INTELLIGENCE = Pattern.compile("^Intelligence: \\+(\\d[\\d,]*)");
    /** A wait nobody asked about for this many ticks is over, whatever is in hand. */
    private static final int STALE_TICKS = 20;

    /** The warp item's slot while the sword is in hand for its mana, -1 when it is not. */
    private static int warpSlot = -1;
    private static int swordSlot = -1;
    private static long askedTick;
    /** The tick the hotbar held no better sword: not searched again for a second. */
    private static long noneTick = Long.MIN_VALUE / 2;
    /** Waits spent with the sword in hand, ever - for the testkit. */
    private static int swaps;

    private ManaHand() {
    }

    /**
     * Asked in the tick a warp with the item in hand would go. @param sneak false for a plain teleport, which costs less. @return true while it waits for mana; on false the warp item
     * is in hand (put back this tick if the sword was) and its use may follow, in vanilla's order: slot, then use.
     */
    public static boolean waits(Minecraft client, LocalPlayer player, boolean sneak) {
        Inventory inv = player.getInventory();
        boolean held = holds(player);
        boolean wait = PlayerStatsFeature.manaTooLowForAotv(held ? inv.getItem(warpSlot) : player.getMainHandItem(), sneak);
        askedTick = ActionGate.currentTick();
        if (wait == held) {
            return wait;
        }
        // His own click this tick goes with the item it was made with.
        boolean free = HotbarSelect.inTick() && !HotbarSelect.swapWouldFlag() && !hisClick(client);
        if (held) {
            if (free) {
                HotbarSelect.select(client, player, warpSlot);
                warpSlot = -1;
            }
            return !free;
        }
        if (free && askedTick - noneTick > STALE_TICKS && PlayerStatsFeature.abilityCost(player.getMainHandItem(), true) > 0) {
            int best = best(inv);
            if (best == inv.getSelectedSlot()) {
                noneTick = askedTick;
                return true;
            }
            warpSlot = inv.getSelectedSlot();
            swordSlot = best;
            swaps++;
            HotbarSelect.select(client, player, best);
        }
        return true;
    }

    /** Whether the sword is in hand for its mana, in the warp item's place. */
    public static boolean holds(LocalPlayer player) {
        if (warpSlot >= 0 && (player.getInventory().getSelectedSlot() != swordSlot
                || ActionGate.currentTick() - askedTick > STALE_TICKS)) {
            warpSlot = -1;   // changed by him or another feature, or the warp was dropped
        }
        return warpSlot >= 0;
    }

    public static boolean hisClick(Minecraft client) {
        return ActionGate.hisClickQueued(client.options.keyUse) || ActionGate.hisClickQueued(client.options.keyAttack);
    }

    /** When the server last had the sword from {@link #idle}: the bar prints the sword's maximum until about a second later. */
    private static long idleAt;
    /** Holds {@link #idle} began, ever - for the testkit. */
    private static int idles;

    /**
     * From {@code MultiPlayerGameMode.tick}, in place of its slot send. The server sizes each second's mana by the item in hand at
     * one moment ({@link PlayerStatsFeature#msToManaPulse}), so while something warps or plays a puzzle for him ({@link #spending}),
     * whatever he holds, only the server is told the sword's slot ahead of that moment. The held item's slot goes ahead of
     * whatever the hand does next in the same tick ({@link HotbarSelect#tellServerOnly}): no tick is spent. Not in the boss,
     * where every hand is planned to the tick.
     * While an auto is armed for the run's start the sword is held all along, at a full bar too: the start raises every maximum, and
     * the mana above the warp item's old one is still there at the first use.
     *
     * @return true while the server keeps the sword
     */
    public static boolean idle(MultiPlayerGameMode mode) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null) return false;
        boolean armed = PlayerStatsFeature.manaMaxNow() > 0 && AutoHooks.armedForStart.getAsBoolean();
        boolean spending = armed || spending();
        long ms = PlayerStatsFeature.msToManaPulse();
        boolean held = HotbarSelect.serverOnly(player);
        String miss = held || !spending ? null : hold(client, mode, player, ms, armed);
        held |= spending && miss == null;
        tally(player, spending, ms, held, miss);
        if (!held || !spending || !HotbarSelect.serverOnly(player)) {
            return false;
        }
        idleAt = System.currentTimeMillis();
        return true;
    }

    /** Ms before and after the read moment in which a hold begins: the bar's clock is good to about this. */
    private static final long EARLY_MS = 170, LATE_MS = 30;

    private static int lastShown = -1;

    /** Tells the server the sword if it may now. @return null when it (or his own hand) has the sword, else why not. */
    private static String hold(Minecraft client, MultiPlayerGameMode mode, LocalPlayer player, long ms, boolean armed) {
        Inventory inv = player.getInventory();
        int shown = inv.getSelectedSlot();
        boolean changed = shown != lastShown;
        lastShown = shown;
        if (changed) return "slot just changed"; // vanilla tells the server his change first
        if (!armed && ms < 0) return "no pulse seen yet";
        if (!armed && ms > EARLY_MS && ms < 1000 - LATE_MS) return "between pulses";
        int best = best(inv);
        if (best == inv.getSelectedSlot()) return intelligence(inv.getItem(best)) > 0 ? null : "no sword in the hotbar";
        // The held item's next pulse alone fills the bar, and the sword's extra is cut off again with the swap back.
        if (!armed && PlayerStatsFeature.manaNow() * 1000 >= PlayerStatsFeature.manaMaxNow() * 978) return "mana full";
        if (!HotbarSelect.inTick() || HotbarSelect.swapWouldFlag() || HotbarSelect.dugInWireTick()) return "hand used that tick";
        if (hisClick(client) || client.options.keyUse.isDown() || client.options.keyAttack.isDown() || mode.isDestroying()
                || player.isUsingItem()) return "a click, dig or draw held";
        if (Activities.isRunning("blinkcharge")) return "Blink charging"; // it keeps a slot back until its next sent move
        if (!(mode instanceof MultiPlayerGameModeInvoker invoker)) return "no game mode hook";
        HotbarSelect.tellServerOnly(invoker, player, best);
        idles++;
        return null;
    }

    /** The puzzle room an auto puzzle last worked in: its waits between steps (a countdown, the water) count too. */
    private static String puzzleRoom;

    /** A clear, a route, a map trip or an auto puzzle runs in the world the mana was read in. */
    private static boolean spending() {
        if (PlayerStatsFeature.manaMaxNow() <= 0 || DungeonState.isBossPhaseActive()) return false;
        var room = DungeonModel.currentRoomEntry();
        String name = room == null ? null : room.name;
        if (Activities.isRunning("autopuzzles")) {
            puzzleRoom = name;
            return true;
        }
        return name != null && name.equals(puzzleRoom) || Activities.isRunning("autoclear")
                || Activities.isRunning("autosecret") || Activities.isRunning("autoroutes") || Activities.isRunning("mapwarps");
    }

    /** This clear's pulses: seen, with the sword, extra mana from it, and why the others went without. */
    private static int pulses, swordPulses, quietTicks, sincePulse;
    private static long extraMana, lastMs = -1;
    private static boolean wasHeld, heldThisWindow;
    private static String lastMiss;
    private static Object tallyLevel;
    private static final Map<String, Integer> MISSED = new LinkedHashMap<>();

    private static void tally(LocalPlayer player, boolean spending, long ms, boolean held, String miss) {
        quietTicks = spending ? 0 : quietTicks + 1;
        if (pulses > 0 && (player.level() != tallyLevel || quietTicks > 100)) {
            LOGGER.info("[ManaHand] this clear: {} mana pulses, {} with the sword (about {} extra mana), missed: {}",
                    pulses, swordPulses, extraMana, MISSED);
            pulses = swordPulses = 0;
            extraMana = 0;
            MISSED.clear();
        }
        if (player.level() != tallyLevel) puzzleRoom = null;
        tallyLevel = player.level();
        sincePulse++;
        // The read moment passed since the last tick: what the server held then.
        if (spending && ms >= 0 && lastMs >= 0 && ms > lastMs + 500 && sincePulse > 10) {
            sincePulse = 0;
            pulses++;
            if (wasHeld) {
                swordPulses++;
                extraMana += PlayerStatsFeature.swordPulseExtra();
            } else {
                MISSED.merge(heldThisWindow ? "a click took the sword back" : String.valueOf(lastMiss), 1, Integer::sum);
            }
            heldThisWindow = false;
        }
        lastMs = ms;
        wasHeld = held;
        heldThisWindow |= held;
        lastMiss = miss;
    }

    /** Whether a maximum on the bar now may be the sword's. */
    static boolean idledLately() {
        return System.currentTimeMillis() - idleAt < 1000;
    }

    public static int idles() {
        return idles;
    }

    /** The hotbar's sword with the most Intelligence, or the slot in hand when none has more. */
    private static int best(Inventory inv) {
        int best = inv.getSelectedSlot();
        for (int i = 0; i < 9; i++) {
            if (intelligence(inv.getItem(i)) > intelligence(inv.getItem(best))) best = i;
        }
        return best;
    }

    /** What a sword's lore says it adds while held; 0 for anything else (armor and pets have the line too, and give nothing in hand). */
    private static long intelligence(ItemStack stack) {
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty() || !text(lore.lines().getLast()).contains("SWORD")) {
            return 0;
        }
        for (Component line : lore.lines()) {
            Matcher m = INTELLIGENCE.matcher(text(line));
            if (m.find()) return Long.parseLong(m.group(1).replace(",", ""));
        }
        return 0;
    }

    private static String text(Component line) {
        return ChatFormatting.stripFormatting(line.getString()).trim();
    }

    public static int swaps() {
        return swaps;
    }
}
