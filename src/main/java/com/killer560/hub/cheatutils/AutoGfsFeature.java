package com.killer560.hub.cheatutils;

import com.killer560.hub.scoreboard.ScoreboardData;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.SackCommands;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.Set;

/**
 * Auto GFS - refills sack items with {@code /gfs <sack_id> <amount>} on Hypixel Skyblock only (p3sim has no /gfs;
 * every send goes through {@link SackCommands}, which waits for the answer).
 * <ul>
 * <li>Counts inventory stacks by Skyblock id (ENDER_PEARL / SPIRIT_LEAP / SUPERBOOM_TNT / INFLATABLE_JERRY, max 16/16/64/64).
 * <li>Refills when count &lt; threshold% of max, pulling {@code max - count}; the {@code needed >= 4} floor and
 * {@code current == 0 -> skip} (a toggle) are kept.
 * <li>Checked every N seconds (default 20s), commands spaced &gt;= 3s apart, never with a container screen open.
 * <li>"You have no X in your Sacks!" marks that item empty until world change.
 * <li>{@code gfsDungeonKuudraOnly} (off by default) gates on {@link ScoreboardData#inIsland}.
 * </ul>
 */
public final class AutoGfsFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-autogfs");
    private static final long COMMAND_SPACING_MS = 3000;

    private enum RefillItem {
        PEARL("ENDER_PEARL", "ender_pearl", 16, "Ender Pearls"),
        LEAP("SPIRIT_LEAP", "spirit_leap", 16, "Spirit Leaps"),
        BOOM("SUPERBOOM_TNT", "superboom_tnt", 64, "Superboom TNT"),
        JERRY("INFLATABLE_JERRY", "inflatable_jerry", 64, "Inflatable Jerries");

        final String itemId;
        final String sackName;
        final int maxStack;
        final String emptyName;

        RefillItem(String itemId, String sackName, int maxStack, String emptyName) {
            this.itemId = itemId;
            this.sackName = sackName;
            this.maxStack = maxStack;
            this.emptyName = emptyName;
        }

        boolean enabled(CheatUtilsConfig cfg) {
            return switch (this) {
                case PEARL -> cfg.isGfsPearls();
                case LEAP -> cfg.isGfsLeaps();
                case BOOM -> cfg.isGfsSuperbooms();
                case JERRY -> cfg.isGfsJerries();
            };
        }
    }

    /** Sends of one item that brought nothing back before it is left alone for the rest of the world. */
    static final int MAX_TRIES = 3;
    /** No refill for fewer than this. */
    private static final int MIN_REFILL = 4;

    private static final Set<RefillItem> emptySacks = EnumSet.noneOf(RefillItem.class);
    private static final Deque<RefillItem> pending = new ArrayDeque<>();
    private static final int[] misses = new int[RefillItem.values().length];
    private static long lastCheckMs = 0;
    private static long lastCommandMs = 0;
    private static Object lastLevel = null;
    /** The item whose /gfs is out and unanswered, and how many of it were held when it was sent. */
    private static RefillItem sent = null;
    private static int countAtSend = 0;
    private static int asked = 0;
    /** The sack gave fewer Superbooms than asked: it is empty now, though the game never said so. */
    private static boolean boomSackShort;
    /** Logging only: the gate last logged (null = running). */
    private static String lastGateLogged = "init";

    private AutoGfsFeature() {
    }

    static void onChat(String plain) {
        if (!plain.startsWith("You have no ")) {
            return; // every line below starts so; skips building one string per item for every chat line
        }
        for (RefillItem item : RefillItem.values()) {
            if (plain.equals("You have no " + item.emptyName + " in your Sacks!")) {
                LOGGER.info("[AutoGfs] sack empty: {} (awaitingThisItem={}) - left alone until world change tick={}",
                        item.sackName, sent == item, com.killer560.hub.util.SessionRecorderSink.tick());
                if (emptySacks.add(item)) {
                    pending.remove(item);
                }
                if (sent == item) {
                    sent = null;
                    SackCommands.answered();
                }
            }
        }
    }

    static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            if (sent != null || !pending.isEmpty() || !emptySacks.isEmpty()) {
                LOGGER.info("[AutoGfs] world change: reset (sent={} pending={} empty={})", sent, pending, emptySacks);
            }
            lastLevel = client.level;
            emptySacks.clear();
            boomSackShort = false;
            pending.clear();
            java.util.Arrays.fill(misses, 0);
            sent = null;
            lastCheckMs = System.currentTimeMillis(); // give the new world one interval before the first check
        }
        // One /gfs at a time, none until it is answered: the items arriving is the answer; the sack-empty line and an
        // unknown-command reply are handled in onChat/SackCommands; silence until the timeout counts as a miss, and
        // MAX_TRIES misses leave that item alone until the next world.
        if (sent != null) {
            if (client.player != null && count(client, sent) > countAtSend) {
                LOGGER.info("[AutoGfs] refill arrived: {} {} -> {} after {} ms", sent.sackName, countAtSend,
                        count(client, sent), System.currentTimeMillis() - lastCommandMs);
                misses[sent.ordinal()] = 0;
                if (sent == RefillItem.BOOM) {   // a few may have been used while it came
                    boomSackShort = count(client, sent) - countAtSend < asked - MIN_REFILL;
                }
                sent = null;
                SackCommands.answered();
            } else if (!SackCommands.awaiting()) {
                LOGGER.info("[AutoGfs] /gfs {} timed out with nothing back: miss {}/{} after {} ms", sent.sackName,
                        misses[sent.ordinal()] + 1, MAX_TRIES, System.currentTimeMillis() - lastCommandMs);
                if (++misses[sent.ordinal()] >= MAX_TRIES && emptySacks.add(sent)) {
                    LOGGER.warn("[AutoGfs] /gfs {} brought nothing back {} times - leaving it until the next world",
                            sent.sackName, MAX_TRIES);
                }
                sent = null;
            } else {
                return;
            }
        }
        CheatUtilsConfig cfg = CheatUtilsConfig.getInstance();
        // Not tied to DungeonState: it never matches Kuudra. Works anywhere on Hypixel/p3sim unless gfsDungeonKuudraOnly is set.
        boolean containerOpen = ActionGate.containerScreenOpen(client);
        String gate = !cfg.isAutoGfsEnabled() ? "disabled"
                : client.player == null ? "no-player"
                : !SackCommands.available(client) ? "no /gfs here (not Hypixel Skyblock, or it answered unknown command)"
                : cfg.isGfsDungeonKuudraOnly() && !ScoreboardData.inIsland("Catacombs", "Kuudra") ? "not in a dungeon or Kuudra"
                : containerOpen ? "a container screen is open" : null;
        // A container screen opening and closing is routine (959 flips a session): logged as "running", not as a gate.
        String logGate = containerOpen && gate != null && gate.startsWith("a container") ? null : gate;
        if (!java.util.Objects.equals(logGate, lastGateLogged)) {
            LOGGER.info("[AutoGfs] gate: {} -> {} (pending={})", lastGateLogged == null ? "running" : lastGateLogged,
                    logGate == null ? "running" : logGate, pending);
            lastGateLogged = logGate;
        }
        if (gate != null) {
            // A screen opening is routine: keep the queue then, wipe it only for other gates.
            if (!containerOpen) {
                pending.clear();
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (pending.isEmpty() && now - lastCheckMs >= cfg.getGfsIntervalSec() * 1000L) {
            lastCheckMs = now;
            for (RefillItem item : RefillItem.values()) {
                if (item.enabled(cfg) && !emptySacks.contains(item) && needed(client, cfg, item) > 0) {
                    pending.add(item);
                }
            }
            if (!pending.isEmpty()) {
                LOGGER.info("[AutoGfs] check: queued {} (thresholdPct={} empty={}) tick={}", pending,
                        cfg.getGfsThresholdPercent(), emptySacks, com.killer560.hub.util.SessionRecorderSink.tick());
            }
        }
        if (pending.isEmpty() || now - lastCommandMs < COMMAND_SPACING_MS) {
            return;
        }
        // Peek, re-verify, drop a stale entry without asking the gate, and claim the tick only when there is something
        // to send: a denial leaves the entry queued for the next tick.
        RefillItem item = pending.peek();
        int amount = needed(client, cfg, item); // re-verify before the gate is asked for anything
        if (amount <= 0) {
            LOGGER.info("[AutoGfs] dropped from queue: {} no longer needs a refill (have={})", item.sackName,
                    count(client, item));
            pending.poll(); // nothing left to pull for this one - not an action, so no gate slot spent
            return;
        }
        if (SackCommands.awaiting() || !ActionGate.tryAct(ActionGate.Actor.AUTO_GFS)) {
            LOGGER.debug("[AutoGfs] send held for {}: sackCommandAwaiting={} (else ActionGate refused)", item.sackName,
                    SackCommands.awaiting());
            return;
        }
        int before = count(client, item);
        String args = item.sackName + " " + amount;
        if (!SackCommands.send(client, args)) {
            LOGGER.info("[AutoGfs] SackCommands refused /gfs {} - kept queued", args);
            return;
        }
        LOGGER.info("[AutoGfs] sent /gfs {}: have={} max={} tick={}", args, before, item.maxStack,
                com.killer560.hub.util.SessionRecorderSink.tick());
        pending.poll();
        lastCommandMs = now;
        sent = item;
        countAtSend = before;
        asked = amount;
    }

    /** @return how many to pull, or 0 if no refill is due. */
    private static int needed(Minecraft client, CheatUtilsConfig cfg, RefillItem item) {
        int current = count(client, item);
        if (current == 0 && cfg.isGfsSkipIfNone()) {
            return 0;
        }
        if (current >= (cfg.getGfsThresholdPercent() / 100.0) * item.maxStack) {
            return 0;
        }
        // Only what tops the stack off, never a full stack - the same amount Legit GFS asks for.
        int missing = com.killer560.hub.gfs.LegitGfs.topOffAmount(item.maxStack, current);
        return missing >= MIN_REFILL ? missing : 0;
    }

    /** Whether Superbooms can still come from the sacks in this world; with {@code held} none the next check is made at once. */
    public static boolean superboomsToCome(int held) {
        CheatUtilsConfig cfg = CheatUtilsConfig.getInstance();
        if (!cfg.isAutoGfsEnabled() || !cfg.isGfsSuperbooms() || boomSackShort || emptySacks.contains(RefillItem.BOOM)
                || held == 0 && cfg.isGfsSkipIfNone() || !SackCommands.available(Minecraft.getInstance())) {
            return false;
        }
        if (held == 0) {
            lastCheckMs = 0;
        }
        return true;
    }

    private static int count(Minecraft client, RefillItem item) {
        if (client.player == null) {
            return 0;
        }
        Inventory inv = client.player.getInventory();
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (item.itemId.equals(CheatUtils.skyblockId(stack))) {
                total += stack.getCount();
            }
        }
        return total;
    }
}
