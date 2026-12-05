package com.killer560.hub.thorn;

import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

/**
 * Spirit Bear kill counter + spawn timer + overkill counter for the Thorn fight.
 * <p>
 * <b>Kill counter / timer</b>: the arena has a ring of blocks at y=77 that turns from {@code COAL_BLOCK} to
 * {@code SEA_LANTERN} one block per spirit-animal kill; when the ring is full the Spirit Bear spawns. Thresholds:
 * <b>F4 = 25 kills (25 ring blocks), M4 = 30 kills (30 ring blocks)</b>. The last block to light is always
 * {@code (7, 77, 34)}; it lighting starts a 68-tick spawn timer; it going back to coal means the bear cycle is over
 * (timer back to "not spawned").
 * <p>
 * This polls the 25/30 fixed positions once per client tick (no mixin, and a mid-fight join/relog picks up the ring's
 * current state). Kills = number of lit ring blocks. The timer counts client ticks, so it can drift slightly under
 * lag (as Tick Timers).
 * <p>
 * <b>Overkill</b>: once the ring is full it can't show further kills, so overkill counts
 * spirit-animal deaths directly: a non-player, non-armor-stand, non-Ghast living entity that goes into its death state
 * ({@link LivingEntity#isDeadOrDying()} - vanilla sets health 0 on the client when the server sends the death entity
 * event) while the fight is active. Each ring block that lights is paired with one observed death (either order, within
 * {@link #PAIR_WINDOW_TICKS}) so the kill that fills the ring is never counted as overkill; a death with no ring block
 * left to pair with while the ring is full is overkill. The count for a bear cycle is kept as "last overkill" once the
 * ring resets.
 */
public final class SpiritBearTracker {

    private static final Logger LOGGER = ModLog.get("killer560smod-thorn");

    public static final int F4_KILLS = 25;
    public static final int M4_KILLS = 30;
    /** Spawn time after the last ring block lights: 68 ticks. */
    public static final int BEAR_SPAWN_TICKS = 68;
    private static final int PAIR_WINDOW_TICKS = 40;

    /** The final ring block to light in both F4 and M4. */
    private static final BlockPos LAST_BLOCK = new BlockPos(7, 77, 34);

    /** The F4 ring block locations (25). */
    private static final BlockPos[] F4_RING = {
            new BlockPos(-3, 77, 33), new BlockPos(-9, 77, 31), new BlockPos(-16, 77, 26), new BlockPos(-20, 77, 20), new BlockPos(-23, 77, 13),
            new BlockPos(-24, 77, 6), new BlockPos(-24, 77, 0), new BlockPos(-22, 77, -7), new BlockPos(-18, 77, -13), new BlockPos(-12, 77, -19),
            new BlockPos(-5, 77, -22), new BlockPos(1, 77, -24), new BlockPos(8, 77, -24), new BlockPos(14, 77, -23), new BlockPos(21, 77, -19),
            new BlockPos(27, 77, -14), new BlockPos(31, 77, -8), new BlockPos(33, 77, -1), new BlockPos(34, 77, 5), new BlockPos(33, 77, 12),
            new BlockPos(31, 77, 19), new BlockPos(27, 77, 25), new BlockPos(20, 77, 30), new BlockPos(14, 77, 33), new BlockPos(7, 77, 34)
    };

    /** The M4 ring block locations (30). */
    private static final BlockPos[] M4_RING = {
            new BlockPos(-2, 77, 33), new BlockPos(-7, 77, 32), new BlockPos(-13, 77, 28), new BlockPos(-17, 77, 24), new BlockPos(-21, 77, 18),
            new BlockPos(-23, 77, 13), new BlockPos(-24, 77, 7), new BlockPos(-24, 77, 2), new BlockPos(-23, 77, -4), new BlockPos(-21, 77, -9),
            new BlockPos(-17, 77, -14), new BlockPos(-12, 77, -19), new BlockPos(-6, 77, -22), new BlockPos(-1, 77, -23), new BlockPos(5, 77, -24),
            new BlockPos(10, 77, -24), new BlockPos(16, 77, -22), new BlockPos(21, 77, -19), new BlockPos(27, 77, -15), new BlockPos(30, 77, -10),
            new BlockPos(32, 77, -5), new BlockPos(34, 77, 1), new BlockPos(34, 77, 7), new BlockPos(33, 77, 12), new BlockPos(31, 77, 18),
            new BlockPos(28, 77, 23), new BlockPos(23, 77, 28), new BlockPos(18, 77, 31), new BlockPos(12, 77, 33), new BlockPos(7, 77, 34)
    };

    /** Per ring position: null = not seen yet (unloaded / unexpected block), else lit (sea lantern) or not (coal). */
    private static Boolean[] ringState = new Boolean[M4_RING.length];
    private static BlockPos[] activeRing = null;
    private static int kills = 0;
    /** The state: -1 = not spawned, 0 = alive, 1+ = spawning in N ticks. */
    private static int timer = -1;
    private static final com.killer560.hub.util.PerTickServerClock.Step STEP = new com.killer560.hub.util.PerTickServerClock.Step();
    private static boolean ringFull = false;

    private static int overkill = 0;
    private static int lastOverkill = -1;
    private static int bearCycle = 1;
    private static boolean bearSeenAlive = false;
    private static boolean bearAliveNow = false;

    private static long tickCount = 0;
    private static final ArrayDeque<Long> pendingLights = new ArrayDeque<>();
    private static final ArrayDeque<Long> pendingDeaths = new ArrayDeque<>();
    private static final Set<Integer> countedDeaths = new HashSet<>();

    private SpiritBearTracker() {
    }

    public static void reset(String reason) {
        // State changes only inside tick(); ThornFeature calls this each tick, so no fresh ring array per tick.
        if (tickCount == 0 && activeRing == null) return;
        ringState = new Boolean[M4_RING.length];
        activeRing = null;
        kills = 0;
        timer = -1;
        ringFull = false;
        overkill = 0;
        lastOverkill = -1;
        bearCycle = 1;
        bearSeenAlive = false;
        bearAliveNow = false;
        tickCount = 0;
        pendingLights.clear();
        pendingDeaths.clear();
        countedDeaths.clear();
    }

    public static int maxKills() { return ThornFeature.isMasterMode() ? M4_KILLS : F4_KILLS; }

    /** Called every client tick while the Thorn fight is active (see {@link ThornFeature}). */
    static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null) return;
        BlockPos[] ring = ThornFeature.isMasterMode() ? M4_RING : F4_RING;
        boolean baseline = activeRing != ring;
        if (baseline) {
            activeRing = ring;
            ringState = new Boolean[ring.length];
        }
        tickCount++;
        int step = STEP.take();
        if (timer > 0) {
            timer = Math.max(0, timer - step);
            if (timer == 0) {
                com.killer560.hub.util.TickAudit.predict("Spirit Bear", 0);
            }
        }

        int lights = 0;
        int lit = 0;
        for (int i = 0; i < ring.length; i++) {
            BlockPos pos = ring[i];
            Boolean now = null;
            if (level.isLoaded(pos)) {
                Block block = level.getBlockState(pos).getBlock();
                if (block == Blocks.SEA_LANTERN) {
                    now = Boolean.TRUE;
                } else if (block == Blocks.COAL_BLOCK) {
                    now = Boolean.FALSE;
                }
            }
            if (now == null) {
                // Unknown this tick: keep the last state so a chunk hiccup is not a change.
                if (Boolean.TRUE.equals(ringState[i])) {
                    lit++;
                }
                continue;
            }
            Boolean before = ringState[i];
            ringState[i] = now;
            if (now) {
                lit++;
            }
            boolean isLast = pos.equals(LAST_BLOCK);
            if (before == null) {
                if (isLast && now && timer < 0) {
                    // Joined/relogged with the ring already full: the bear is already out (or about to be).
                    timer = 0;
                }
                continue;
            }
            if (!before && now) {
                lights++;
                if (isLast) {
                    timer = BEAR_SPAWN_TICKS;
                    com.killer560.hub.util.TickAudit.predict("Spirit Bear", BEAR_SPAWN_TICKS);
                }
            } else if (before && !now && isLast) {
                timer = -1;
            }
        }
        kills = Math.min(lit, ring.length);
        boolean fullNow = kills >= ring.length || Boolean.TRUE.equals(ringState[ring.length - 1]);

        int deaths = 0;
        boolean bearNow = false;
        Set<Integer> present = new HashSet<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity instanceof Player p && isSpiritBear(p)) {
                if (p.isAlive() && !p.isDeadOrDying()) {
                    bearNow = true;
                }
                continue;
            }
            if (!isKillableSpiritMob(entity)) continue;
            present.add(entity.getId());
            if (((LivingEntity) entity).isDeadOrDying() && countedDeaths.add(entity.getId())) {
                deaths++;
                if (!ThornEspFeature.isKnownSpiritAnimal(entity)) {
                    LOGGER.info("[Thorn] Death of unlisted mob type {} (\"{}\") counted as a spirit kill",
                            entity.getType().toShortString(), entity.getName().getString());
                }
            }
        }
        countedDeaths.retainAll(present);
        if (bearNow) {
            if (!bearAliveNow) {
                com.killer560.hub.util.TickAudit.truth("Spirit Bear", "Spirit Bear player entity alive");
            }
            bearSeenAlive = true;
        }
        bearAliveNow = bearNow;

        expire(pendingLights);
        expire(pendingDeaths);
        for (int i = 0; i < lights; i++) {
            if (!pendingDeaths.isEmpty()) {
                pendingDeaths.pollFirst();
            } else {
                pendingLights.addLast(tickCount);
            }
        }
        for (int i = 0; i < deaths; i++) {
            if (!pendingLights.isEmpty()) {
                pendingLights.pollFirst();
            } else if (fullNow) {
                overkill++;
            } else {
                pendingDeaths.addLast(tickCount);
            }
        }
        if (fullNow && !pendingDeaths.isEmpty()) {
            // A full ring lights no more blocks, so deaths still waiting for one were beyond the threshold.
            overkill += pendingDeaths.size();
            pendingDeaths.clear();
        }

        // ---- Cycle end: ring stops being full ----
        if (ringFull && !fullNow) {
            finishCycle(client);
        }
        ringFull = fullNow;
    }

    private static void finishCycle(Minecraft client) {
        lastOverkill = overkill;
        ThornConfig cfg = ThornConfig.getInstance();
        if (cfg.isOverkillChatEnabled() && client.player != null) {
            ModChat.send("Thorn", ModChat.text("Spirit Bear #" + bearCycle + " overkill: "),
                    ModChat.value(String.valueOf(overkill)));
        }
        if (cfg.isOverkillToPartyEnabled() && client.player != null) {
            sendOverkillToParty(bearCycle, overkill);
        }
        overkill = 0;
        bearCycle++;
        bearSeenAlive = false;
        pendingLights.clear();
        pendingDeaths.clear();
    }

    /** One short party line per bear cycle, via {@code /pc <text>} like {@code BlessingTracker#sendPartyMessage}, so
     *  Translate/Auto Correct can't rewrite it. Never sent solo: empty {@link PartyTracker#teammates()} means no party. */
    private static void sendOverkillToParty(int cycle, int overkillCount) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !SkyblockGate.allows() || PartyTracker.teammates().isEmpty()) return;
        com.killer560.hub.util.OutgoingChat.command("pc Spirit Bear #" + cycle + " overkill: " + overkillCount);
    }

    private static void expire(ArrayDeque<Long> queue) {
        for (Iterator<Long> it = queue.iterator(); it.hasNext(); ) {
            if (tickCount - it.next() > PAIR_WINDOW_TICKS) {
                it.remove();
            }
        }
    }

    /** A Player entity whose name starts with "spirit bear" (case-insensitive). */
    static boolean isSpiritBear(Entity entity) {
        return entity instanceof Player p && p.getName().getString().regionMatches(true, 0, "spirit bear", 0, 11);
    }

    /** Anything in the arena that can die and isn't a player (bear / teammates), a name-tag stand, or Thorn (a Ghast). */
    static boolean isKillableSpiritMob(Entity entity) {
        return entity instanceof LivingEntity && !(entity instanceof Player) && !(entity instanceof ArmorStand)
                && !(entity instanceof Ghast);
    }


    /** HUD states: "§d17/25", "§e3.40s", "§eSpawning...", "§aAlive!" (+ "§7Killed" once a seen bear is gone).
     * <p>
     * The countdown is {@link #timer} ticks times 0.05 s, two decimals; it drifts with client ticks under lag (see class
     * doc). "Alive!" waits for {@link #bearAliveNow}, the real entity-spawn signal, not the countdown hitting zero;
     * "Spawning..." covers the gap if the guess was early. */
    static String stateText() {
        if (timer < 0) return "§d" + kills + "/" + maxKills();
        if (timer > 0) return "§e" + String.format(Locale.US, "%.2f", timer * 0.05) + "s";
        if (bearAliveNow) return "§aAlive!";
        return bearSeenAlive ? "§7Killed" : "§eSpawning...";
    }

    /** Current cycle's overkill while the ring is full, otherwise the last finished cycle's (or 0). */
    static String overkillText() {
        if (ringFull) return "§6Overkill: §e" + overkill;
        return lastOverkill >= 0 ? "§6Last Overkill: §e" + lastOverkill : "§6Overkill: §70";
    }

}
