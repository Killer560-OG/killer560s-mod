package com.killer560.hub.powdermining;

import com.killer560.hub.miningqol.MiningState;
import com.killer560.hub.miningqol.PigeonDrillSwap;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.SlotLoan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Powder Chest Triggerbot (cheat only): while the crosshair is on a chest TreasureChests claimed, right-clicks that hit through
 * ActionGate; with a known lock face only that face is clicked. One click per chest per tick, paced to the Delay setting.
 * Auto Swap holds the drill with the highest Gemstone Powder bonus one tick before the click, waiting out swapWouldFlag().
 */
public final class PowderChestTriggerbot {

    private static final int MAX_CHESTS = 32;
    private static final Pattern GEM_BONUS = Pattern.compile("\\+(\\d{1,3}(?:\\.\\d+)?)% Gemstone Powder");

    /** Chest -> the tick ({@link #ticks}) of its last click. Client thread only. */
    private static final Map<BlockPos, Long> CLICKS = new HashMap<>();
    private static Object level = null;
    private static long ticks = 0L;
    private static double credit = 0.0;
    /** This click's gap in ms, re-rolled inside the Delay range after every click (-1: none yet). */
    private static double rate = -1;
    /** His slot and the stack in it before a chest visit's swap, to hand back on the next dig start. */
    private static final SlotLoan HAND = new SlotLoan();
    private static ItemStack backStack = ItemStack.EMPTY;
    private static int swapBacks = 0;
    private static int clicks = 0;
    private static int swaps = 0;
    private static int lastSwapSlot = -1;

    private PowderChestTriggerbot() {
    }

    static void tick(Minecraft client) {
        if (client.level != level) {
            level = client.level;
            CLICKS.clear();
            HAND.forget();
            rate = -1;
        }
        ticks++;
        LocalPlayer player = client.player;
        if (player == null || client.gameMode == null || !PowderMiningConfig.getInstance().isChestTriggerbot()
                || TreasureChests.chests().isEmpty() || com.killer560.hub.util.ModScreens.blocksAutomation(client)
                || !(client.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        BlockPos pos = hit.getBlockPos();
        if (!TreasureChests.chests().containsKey(pos) || !MiningState.crystalHollows()) return;
        PowderMiningConfig cfg = PowderMiningConfig.getInstance();
        if (rate < 0) rate = rollRate(cfg);
        credit = Math.min(1.0, credit + 50.0 / rate);
        Direction lock = LockpickHelper.lockFace(pos);
        if (lock != null && lock != hit.getDirection()) return; // aimed off the lock
        Long last = CLICKS.get(pos);
        if (credit < 1.0 - 1e-9 || (last != null && last == ticks)) return;
        if (cfg.isChestTriggerbotSwap()) {
            int slot = bestSlot(player);
            int held = player.getInventory().getSelectedSlot();
            if (slot >= 0 && slot != held) {
                if (cfg.isChestTriggerbotNoSwapMining() && client.options.keyAttack.isDown()) return; // mining: keep the tool
                if (!HotbarSelect.swapWouldFlag() && ActionGate.tryAct(ActionGate.Actor.POWDER_CHEST_SWAP)) {
                    if (!HAND.owed(player)) {
                        HAND.forget();
                        backStack = player.getInventory().getItem(held).copy();
                    }
                    HAND.take(client, player, slot);
                    swaps++;
                    lastSwapSlot = slot;
                }
                return; // the click goes next tick
            }
        }
        if (!ActionGate.tryAct(ActionGate.Actor.POWDER_CHEST_TRIGGER)) return;
        client.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        com.killer560.hub.compat.McCompat.swingUse(player);
        if (last == null && CLICKS.size() >= MAX_CHESTS) {
            CLICKS.keySet().retainAll(TreasureChests.chests().keySet());
        }
        CLICKS.put(pos.immutable(), ticks);
        credit -= 1.0;
        rate = rollRate(cfg);
        clicks++;
    }

    /** A random gap in the Delay range, ms. */
    private static double rollRate(PowderMiningConfig cfg) {
        return com.killer560.hub.util.RateMs.roll(cfg.getChestTriggerbotMinDelayMs(), cfg.getChestTriggerbotMaxDelayMs());
    }

    /** Swap Back When Mining: from the attack-block callback before the first dig packet on a non-chest block; waits for the next dig start if swapWouldFlag(). */
    public static void onDigStart(BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !HAND.owed(player) || TreasureChests.chests().containsKey(pos)
                || !PowderMiningConfig.getInstance().isChestTriggerbotSwapBack()) return;
        if (HotbarSelect.swapWouldFlag() || !ActionGate.tryAct(ActionGate.Actor.POWDER_CHEST_SWAP)) return;
        ItemStack now = player.getInventory().getItem(HAND.slot(player));
        if (ItemStack.isSameItem(now, backStack) && now.getHoverName().equals(backStack.getHoverName())) {
            HAND.giveBack(mc, player);
            swapBacks++;
        }
        HAND.forget();
        backStack = ItemStack.EMPTY;
    }

    /** The hotbar slot (0-7) of the drill with the highest Gemstone Powder bonus (the held one on a tie), or -1. */
    static int bestSlot(LocalPlayer player) {
        int held = player.getInventory().getSelectedSlot();
        int best = -1;
        double bestBonus = -1;
        for (int i = 0; i < 8; i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (!PigeonDrillSwap.isDrill(s)) continue;
            double b = gemBonus(s);
            if (b > bestBonus || (b == bestBonus && i == held)) {
                bestBonus = b;
                best = i;
            }
        }
        return best;
    }

    /** The "+N% Gemstone Powder" on the item's lore, or 0. */
    static double gemBonus(ItemStack s) {
        double best = 0;
        for (String line : PigeonDrillSwap.loreLines(s)) {
            Matcher m = line.length() <= 120 ? GEM_BONUS.matcher(line) : null;
            if (m != null && m.find()) {
                best = Math.max(best, Double.parseDouble(m.group(1)));
            }
        }
        return best;
    }


    public static int clicks() { return clicks; }

    public static int swaps() { return swaps; }

    public static int swapBacks() { return swapBacks; }

    public static int lastSwapSlot() { return lastSwapSlot; }

    public static void resetForTest() {
        CLICKS.clear();
        credit = 0.0;
        rate = -1;
        HAND.forget();
        swapBacks = 0;
        clicks = 0;
        swaps = 0;
        lastSwapSlot = -1;
    }
}
