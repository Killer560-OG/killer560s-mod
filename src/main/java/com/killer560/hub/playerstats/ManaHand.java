package com.killer560.hub.playerstats;

import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.HotbarSelect;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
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
     * Asked in the tick a warp with the item in hand would go. @return true while it waits for mana; on false the warp item
     * is in hand (put back this tick if the sword was) and its use may follow, in vanilla's order: slot, then use.
     */
    public static boolean waits(Minecraft client, LocalPlayer player) {
        Inventory inv = player.getInventory();
        boolean held = holds(player);
        boolean wait = PlayerStatsFeature.manaTooLowForAotv(held ? inv.getItem(warpSlot) : player.getMainHandItem());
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
            int best = inv.getSelectedSlot();
            for (int i = 0; i < 9; i++) {
                if (intelligence(inv.getItem(i)) > intelligence(inv.getItem(best))) best = i;
            }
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
