package com.killer560.hub.dungeonbreaker;

import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.dungeonextras.BreakerAuraFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.state.BlockState;

import java.lang.ref.WeakReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Dungeon Breaker's charges, tracked on the client because the item's lore does not change while digs go out.
 * Every reader (the click guard, Breaker Aura, Auto Routes' breaker node, the HUD) asks here. A new lore object from the
 * server resyncs the count to its "Charges: N/M" line; between resyncs it regenerates +2 every 333 ms in a party and in the sim, +2 a second alone (both measured on Hypixel) up to the lore's
 * max (20 by default) and loses 1 per START_DESTROY_BLOCK the client sends on a block the breaker can break, but only once
 * the run has started (the server spends nothing before). A new world resets it.
 */
public final class BreakerCharges {

    private static final Pattern CHARGES = Pattern.compile("Charges: (\\d+)/(\\d+)");
    private static final long REGEN_MS_PARTY = 333L;
    private static final long REGEN_MS_SOLO = 1000L;
    private static final int REGEN = 2;
    private static final int DEFAULT_MAX = 20;

    private static WeakReference<Object> world = new WeakReference<>(null);
    private static ItemLore lastLore;
    private static boolean lastLoreHasLine;
    private static int charges;
    private static int max = DEFAULT_MAX;
    private static long anchorMs;
    private static long testClockMs = -1;
    private static BlockPos notedPos;
    private static BlockState notedState;

    private BreakerCharges() {
    }

    /** Tracked charges of this stack: 0 when it is not a breaker or its lore has no charges line. */
    public static int charges(ItemStack stack) {
        return sync(stack) ? charges : 0;
    }

    /** The max from the lore of the stack last read; only meaningful after {@link #charges} returned a count for it. */
    public static int max() {
        return max;
    }

    /** Charges that come back a second. */
    public static double perSecond() {
        return REGEN * 1000.0 / regenMs();
    }

    /** True when this stack is a breaker whose lore carries a "Charges: N/M" line. */
    public static boolean hasCharges(ItemStack stack) {
        return sync(stack);
    }

    /** The block a dig is about to start on, noted before the client clears it (an instant break or a zero ping dig sets air
     *  before the packet is built, so the packet tap would see air). One entry. */
    public static void noteDig(BlockPos pos, BlockState state) {
        notedPos = pos.immutable();
        notedState = state;
    }

    /** From the outbound packet tap: a START_DESTROY_BLOCK went out for this block. */
    public static void onDigSent(BlockPos pos, BlockState current) {
        BlockState state = pos.equals(notedPos) ? notedState : current;
        notedPos = null;
        notedState = null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || state.isAir() || ObsidianDig.isObsidian(state) || com.killer560.hub.modules.Modules.installed("dungeonextras")
                && BreakerAuraFeature.BLACKLIST.contains(state.getBlock())
                || !com.killer560.hub.autoclear.ClearHooks.runStarted() || !sync(mc.player.getMainHandItem())) {
            return;
        }
        if (charges > 0) {
            charges--;
        }
    }

    /** Hypixel's "You don't have enough charges" line: it has none, whatever was counted here, and gives the next within a step. */
    public static void onRefused() {
        charges = 0;
        anchorMs = nowMs();
    }

    /** Test hooks: a fixed clock in ms (-1 = real time), and a reset of the tracked state. */
    public static void setTestClock(long ms) {
        testClockMs = ms;
    }

    public static void reset() {
        lastLore = null;
        lastLoreHasLine = false;
        charges = 0;
        max = DEFAULT_MAX;
    }

    private static long regenMs() {
        return com.killer560.hub.dungeon.SimHooks.isActive() || !com.killer560.hub.fastleap.Teammates.noSelf().isEmpty()
                ? REGEN_MS_PARTY : REGEN_MS_SOLO;
    }

    private static long nowMs() {
        return testClockMs >= 0 ? testClockMs : System.nanoTime() / 1_000_000L;
    }

    private static boolean sync(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !ItemIdentity.isDungeonBreaker(stack)) {
            return false;
        }
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) {
            return false;
        }
        Object level = Minecraft.getInstance().level;
        if (world.get() != level) {
            world = new WeakReference<>(level);
            reset();
        }
        long now = nowMs();
        if (lore != lastLore) { // the lore object is replaced whole whenever the server changes it
            lastLore = lore;
            lastLoreHasLine = false;
            for (Component line : lore.lines()) {
                Matcher m = CHARGES.matcher(line.getString());
                if (m.find()) {
                    try {
                        charges = Integer.parseInt(m.group(1));
                        max = Math.max(charges, Integer.parseInt(m.group(2)));
                        lastLoreHasLine = true;
                        anchorMs = now;
                    } catch (NumberFormatException ignored) {
                        // a line that is not a count is no line
                    }
                    break;
                }
            }
        } else if (lastLoreHasLine) {
            if (charges >= max) {
                anchorMs = now;
                return true;
            }
            long step = regenMs();
            long n = Math.max(0L, (now - anchorMs) / step);
            charges = (int) Math.min(max, charges + REGEN * n);
            anchorMs = charges >= max ? now : anchorMs + n * step;
        }
        return lastLoreHasLine;
    }
}
