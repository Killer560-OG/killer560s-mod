package com.killer560.hub.playerstats;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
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

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The hand while an automated warp waits for mana. The server gives back a share of the maximum every second, and the
 * maximum counts the held sword's Intelligence, so the hotbar's sword with the most of it (a Hyperion gives ~40% more a
 * second than an Aspect of the Void) is held until the warp can be paid for. The warp waits either way: no tick is spent.
 * Between the uses of a clear only the server is told to hold it ({@link #idle}).
 */
public final class ManaHand {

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
     * one moment ({@link PlayerStatsFeature#msToManaPulse}), so while something warps for him ({@link #spending}) and the warp item lies
     * in hand, only the server is told the sword's slot, just before that moment. The warp item's slot goes ahead of whatever
     * the hand does next in the same tick ({@link HotbarSelect#tellServerOnly}): no tick is spent. Not in the boss, where every
     * hand is planned to the tick.
     *
     * @return true while the server keeps the sword
     */
    public static boolean idle(MultiPlayerGameMode mode) {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null) return false;
        if (!HotbarSelect.serverOnly(player)) {
            long ms = PlayerStatsFeature.msToManaPulse();
            if (ms < 15 || ms > 95 || !spending() || !HotbarSelect.inTick() || HotbarSelect.swapWouldFlag() || hisClick(client)
                    || client.options.keyUse.isDown() || client.options.keyAttack.isDown() || mode.isDestroying()
                    || Activities.isRunning("blinkcharge")   // it keeps a slot back until its next sent move
                    || PlayerStatsFeature.manaNow() * 20 > PlayerStatsFeature.manaMaxNow() * 19
                    || PlayerStatsFeature.abilityCost(player.getMainHandItem(), true) <= 0
                    || !(mode instanceof MultiPlayerGameModeInvoker invoker)) {
                return false;
            }
            int best = best(player.getInventory());
            if (best == player.getInventory().getSelectedSlot()) return false;
            HotbarSelect.tellServerOnly(invoker, player, best);
            idles++;
        } else if (!spending()) {
            return false;
        }
        idleAt = System.currentTimeMillis();
        return true;
    }

    /** A clear, a route or a map trip runs in the world the mana was read in. */
    private static boolean spending() {
        return PlayerStatsFeature.manaMaxNow() > 0 && !DungeonState.isBossPhaseActive()
                && (Activities.isRunning("autoclear") || Activities.isRunning("autosecret")
                || Activities.isRunning("autoroutes") || Activities.isRunning("mapwarps"));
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
