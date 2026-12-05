package com.killer560.hub.roomsim;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Dungeonbreaker charges, and putting the broken blocks back.
 */
public final class SimBreakerState {

    /** Charges held at once. */
    private static final int MAX_CHARGES = 20;

    /** Charges come back two at a time, three times a second: the party rate (alone it is 2 a second). */
    private static final int RECHARGES_A_SECOND = 3;
    private static final int RECHARGE_STEP = 2;

    /** Server ticks before a broken block comes back: ten seconds, as on Hypixel. */
    private static final int RESTORE_TICKS = 200;

    private static int charges = MAX_CHARGES;
    private static int rechargeCounter;

    /** A block waiting to be put back, with the state it had. */
    private record Broken(ServerLevel level, BlockPos pos, BlockState state, int dueAtTick) {
    }

    private static final Deque<Broken> PENDING = new ArrayDeque<>();
    private static int tickCounter;

    private SimBreakerState() {
    }

    public static void register() { ServerTickEvents.END_SERVER_TICK.register(SimBreakerState::tick); }

    /** Wipes charges and pending restores - for a new room or leaving the sim. */
    public static synchronized void reset() {
        charges = MAX_CHARGES;
        rechargeCounter = 0;
        PENDING.clear();
    }

    /** A boss-sim section or phase reset: back to max charges; blocks waiting to regrow stay. */
    public static synchronized void refill() {
        charges = MAX_CHARGES;
        rechargeCounter = 0;
    }

    public static synchronized int charges() { return charges; }

    /** Spends a charge if there is one; returns whether the break may go ahead. */
    public static synchronized boolean trySpend() {
        if (charges <= 0) return false;
        charges--;
        return true;
    }

    /** The highest "Echoes of the Lost" (Wither Essence Shop) level, which is also the most charges a secret gives back. */
    public static final int MAX_SECRET_CHARGES = 5;

    /** The sim defaults to the maxed shop. */
    public static final int DEFAULT_SECRET_CHARGES = MAX_SECRET_CHARGES;

    private static final java.nio.file.Path SECRET_FILE =
            com.killer560.hub.util.ModPaths.config("killer560smod-sim-breaker-secret-charges.txt");

    /** -1 until read. Guarded by the class monitor, like the charge count. */
    private static int secretCharges = -1;

    /** A profile load replaced the file: read it again on next use. */
    public static synchronized void forgetSecretCharges() { secretCharges = -1; }

    /** Charges a secret gives back: the sim's "Echoes of the Lost" level, 0 (off) to {@link #MAX_SECRET_CHARGES}. */
    public static synchronized int secretCharges() {
        if (secretCharges < 0) {
            int v = SimIntFile.read(SECRET_FILE, Integer.MIN_VALUE);
            secretCharges = v == Integer.MIN_VALUE ? DEFAULT_SECRET_CHARGES : Math.max(0, Math.min(MAX_SECRET_CHARGES, v));
        }
        return secretCharges;
    }

    public static synchronized void setSecretCharges(int level) {
        int clamped = Math.max(0, Math.min(MAX_SECRET_CHARGES, level));
        if (clamped == secretCharges) {
            // the slider calls this on every drag event
            return;
        }
        secretCharges = clamped;
        SimIntFile.write(SECRET_FILE, secretCharges);
    }

    /** A secret was found (every path that reaches {@code SimScore}'s secret count): {@link #secretCharges()} charges back, up to the maximum. */
    public static synchronized void secretFound() {
        int before = charges;
        charges = Math.min(MAX_CHARGES, charges + secretCharges());
        if (charges != before) {
            com.killer560.hub.util.ModLog.get("killer560smod-sim").info("Sim Dungeonbreaker: secret found, charges {} -> {}",
                    before, charges);
        }
    }

    /**
     * Remembers a block (its state BEFORE the break) so it can be put back later. A newer break of the same block replaces
     * an older pending restore, which would otherwise refill the new hole early after a room rebuild.
     */
    public static synchronized void remember(ServerLevel level, BlockPos pos, BlockState state) {
        BlockPos at = pos.immutable();
        PENDING.removeIf(b -> b.level() == level && b.pos().equals(at));
        PENDING.add(new Broken(level, at, state, tickCounter + RESTORE_TICKS));
    }

    private static void tick(net.minecraft.server.MinecraftServer server) {
        // Allocated only when a block is due: this runs every tick of every singleplayer world.
        java.util.List<Broken> due = java.util.List.of();
        int chargesNow;
        synchronized (SimBreakerState.class) {
            tickCounter++;
            if (charges < MAX_CHARGES && (rechargeCounter += RECHARGES_A_SECOND) >= 20) {
                rechargeCounter -= 20;
                charges = Math.min(MAX_CHARGES, charges + RECHARGE_STEP);
            }
            while (!PENDING.isEmpty() && PENDING.peek().dueAtTick() <= tickCounter) {
                if (due.isEmpty()) {
                    due = new java.util.ArrayList<>();
                }
                due.add(PENDING.poll());
            }
            chargesNow = charges;
        }
        if (SimState.isActive() && (chargesNow != loreCharges || tickCounter % 20 == 0)) {
            loreCharges = chargesNow;
            writeChargesToLore(server, chargesNow);
        }
        // Restored outside the lock: setBlock can run arbitrary block logic.
        for (Broken b : due) {
            if (b.level().getBlockState(b.pos()).isAir()) {
                // only if nothing has taken its place
                b.level().setBlockAndUpdate(b.pos(), b.state());
            }
        }
    }

    /** The charge count last written into the item's lore, or -1 before the first write. Server thread. */
    private static int loreCharges = -1;

    private static final java.util.regex.Pattern CHARGES_LINE = java.util.regex.Pattern.compile("Charges: \\d+/\\d+");

    /** Keeps the "Charges: N/M" lore line of every held Dungeon Breaker equal to the real count (Auto Routes and Zero Ping read it); the server's stack syncs normally. */
    private static void writeChargesToLore(net.minecraft.server.MinecraftServer server, int count) {
        net.minecraft.network.chat.Component line = com.killer560.hub.profileviewer.item.LegacyText.parse(
                "§8Charges: " + count + "/" + MAX_CHARGES);
        String want = line.getString();
        for (net.minecraft.server.level.ServerPlayer sp : server.getPlayerList().getPlayers()) {
            for (net.minecraft.world.item.ItemStack stack : sp.getInventory().getNonEquipmentItems()) {
                if (stack.isEmpty() || !"DUNGEONBREAKER".equals(
                        com.killer560.hub.cheatutils.CheatUtils.skyblockId(stack))) {
                    continue;
                }
                var lore = stack.get(net.minecraft.core.component.DataComponents.LORE);
                if (lore == null) continue;
                java.util.List<net.minecraft.network.chat.Component> lines = new java.util.ArrayList<>(lore.lines());
                boolean changed = false;
                for (int i = 0; i < lines.size(); i++) {
                    String text = lines.get(i).getString();
                    if (CHARGES_LINE.matcher(text).find() && !text.equals(want)) {
                        lines.set(i, line);
                        changed = true;
                    }
                }
                if (changed) {
                    stack.set(net.minecraft.core.component.DataComponents.LORE,
                            new net.minecraft.world.item.component.ItemLore(lines, lines));
                }
            }
        }
    }
}
