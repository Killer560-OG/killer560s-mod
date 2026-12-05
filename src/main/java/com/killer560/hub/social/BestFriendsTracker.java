package com.killer560.hub.social;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.players.PlayerNames;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Party Time Tracker: counts any time in the same party (dungeon or not), plus dungeon runs together by floor (Master
 * Mode its own key) and Kuudra runs (a stub, see {@link BestFriendsStore.Record#kuudraRuns}).
 * <p>
 * <b>Party membership</b> comes from {@code leapmenu.PartyTracker}; <b>UUIDs</b> from {@code players.PlayerNames}
 * (cache, tab list, else a background Mojang lookup). A teammate not yet resolved does not accrue until a poll finds
 * it, never keyed by name.
 * <p>
 * <b>Gating.</b> Tracking runs only while {@link BestFriendsConfig#isEnabled()} is on.
 * <p>
 * <b>Crash safety.</b> Each partied player's elapsed time is flushed into {@link BestFriendsStore} every
 * {@link #FLUSH_INTERVAL_NS} (30 s) and on disconnect.
 * <p>
 * <b>Dungeon run crediting.</b> A run finishes when {@link DungeonState#isInDungeon()} falls from true to false
 * (independent of Run Summary's switch). The floor credited is the last non-null {@link DungeonState#getFloor()} seen
 * in the dungeon; every teammate being accrued then gets +1 for it.
 * <p>
 * <b>Clock.</b> Time is the {@link System#nanoTime()} elapsed between the poll that saw a teammate join and the poll
 * that saw them leave, added in whole milliseconds with the sub-millisecond rest kept in the segment's start, so a
 * checkpoint loses nothing. The menu reads {@link #liveTotalMs}, which includes the running segment.
 */
public final class BestFriendsTracker {

    private static final Logger LOGGER = ModLog.get("killer560smod-bestfriends");

    /** A join or leave is seen within this many ticks; the poll is a few map lookups for at most four names. */
    private static final int POLL_INTERVAL_TICKS = 5;
    private static final long FLUSH_INTERVAL_NS = 30_000_000_000L; // checkpoint to disk every 30 s

    /** Currently-partied, resolved teammates: uuid -> accrual segment start ({@link System#nanoTime()}). */
    private static final Map<UUID, Long> SESSION_START = new HashMap<>();
    private static final Map<UUID, String> SESSION_NAMES = new HashMap<>();

    private static int pollCounter = 0;
    private static long lastCheckpointNs = System.nanoTime();
    private static boolean wasInDungeon = false;
    private static String lastFloorWhileInDungeon = null;
    /** Set from the netty thread by DISCONNECT, drained on the client thread. */
    private static volatile boolean pendingDisconnect = false;
    private static volatile long pendingDisconnectNs = 0L;

    private BestFriendsTracker() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BestFriendsTracker.tick", BestFriendsTracker::tick));
        // DISCONNECT runs on the netty thread and a client.execute from it can be dropped: note the moment, flush next tick.
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            pendingDisconnectNs = System.nanoTime();
            pendingDisconnect = true;
        });
        // Closing the game: the daemon writer may never get to run, so flush and write here, on this thread.
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            try {
                if (pendingDisconnect) {
                    onDisconnect();
                } else if (!SESSION_START.isEmpty()) {
                    flushAll(System.nanoTime(), System.currentTimeMillis());
                }
                BestFriendsStore.saveNow();
            } catch (RuntimeException e) {
                LOGGER.warn("[BestFriends] Could not save on exit", e);
            }
        });
    }

    /** Stored time plus the running segment, if this player is partied right now - what the menu shows. */
    public static long liveTotalMs(BestFriendsStore.Record record) {
        if (record == null) return 0L;
        Long start = SESSION_START.get(record.uuid);
        long running = start == null ? 0L : Math.max(0L, (System.nanoTime() - start) / 1_000_000L);
        return record.totalPartyMs + running;
    }

    /** True while time is accruing for this player. */
    public static boolean isAccruing(UUID id) { return id != null && SESSION_START.containsKey(id); }

    private static void tick(Minecraft client) {
        if (pendingDisconnect) {
            onDisconnect();
        }
        if (++pollCounter < POLL_INTERVAL_TICKS) return;
        pollCounter = 0;

        if (client.player == null || !BestFriendsConfig.getInstance().isEnabled()) {
            if (!SESSION_START.isEmpty()) {
                flushAll(System.nanoTime(), System.currentTimeMillis());
                SESSION_START.clear();
                SESSION_NAMES.clear();
            }
            wasInDungeon = false;
            lastFloorWhileInDungeon = null;
            return;
        }

        long nowNs = System.nanoTime();
        long nowMs = System.currentTimeMillis();
        pollParty(nowNs, nowMs);
        if (nowNs - lastCheckpointNs >= FLUSH_INTERVAL_NS) {
            lastCheckpointNs = nowNs;
            flushAll(nowNs, nowMs);
            BestFriendsStore.saveIfDirty();
        }
        pollDungeonCompletion();
    }

    /** Starts accrual for newly-resolved party members, and flushes and stops it for anyone no longer partied. An
     *  unknown name starts a throttled background lookup and accrues once a later poll finds it in the warm cache. */
    private static void pollParty(long nowNs, long nowMs) {
        Set<UUID> current = new LinkedHashSet<>();
        for (String name : PartyTracker.teammates()) {
            // Cache and tab list only; the background lookup's answer would arrive ticks late, so the next poll uses the cache.
            UUID id = PlayerNames.uuidFor(name);
            if (id == null) {
                PlayerNames.resolveAsync(name, ignored -> {
                });
                continue;
            }
            current.add(id);
            SESSION_NAMES.put(id, name);
            SESSION_START.putIfAbsent(id, nowNs);
        }
        SESSION_START.keySet().removeIf(id -> {
            if (current.contains(id)) return false;
            flushOne(id, nowNs, nowMs);
            SESSION_NAMES.remove(id);
            return true;
        });
    }

    /** Adds the segment's whole milliseconds to the record and moves the segment's start forward by exactly that
     *  much, so the sub-millisecond rest stays in the segment instead of being dropped. */
    private static void flushOne(UUID id, long nowNs, long nowMs) {
        Long start = SESSION_START.get(id);
        if (start == null) return;
        long elapsedMs = Math.max(0L, (nowNs - start) / 1_000_000L);
        if (elapsedMs <= 0L) return;
        BestFriendsStore.Record record = BestFriendsStore.getOrCreate(id, SESSION_NAMES.get(id));
        record.totalPartyMs += elapsedMs;
        record.lastPartiedAtMs = nowMs;
        SESSION_START.put(id, start + elapsedMs * 1_000_000L);
    }

    /** The periodic checkpoint: every running segment is added and keeps running. */
    private static void flushAll(long nowNs, long nowMs) {
        for (UUID id : new ArrayList<>(SESSION_START.keySet())) {
            flushOne(id, nowNs, nowMs);
        }
    }

    /** Credits every tracked teammate with a finished run on the floor last seen in the dungeon. */
    private static void pollDungeonCompletion() {
        boolean inDungeonNow = DungeonState.isInDungeon();
        if (inDungeonNow) {
            String floor = DungeonState.getFloor();
            if (floor != null && !floor.isBlank()) {
                lastFloorWhileInDungeon = floor;
            }
        } else if (wasInDungeon && lastFloorWhileInDungeon != null && SESSION_NAMES.isEmpty()) {
            // A solo run credits nobody, so it neither logs nor rewrites the file.
            lastFloorWhileInDungeon = null;
        } else if (wasInDungeon && lastFloorWhileInDungeon != null) {
            String floor = lastFloorWhileInDungeon;
            for (Map.Entry<UUID, String> entry : SESSION_NAMES.entrySet()) {
                BestFriendsStore.Record record = BestFriendsStore.getOrCreate(entry.getKey(), entry.getValue());
                record.dungeonRunsByFloor.merge(floor, 1, Integer::sum);
            }
            LOGGER.info("[BestFriends] Credited a {} run together with {} teammate(s)", floor, SESSION_NAMES.size());
            BestFriendsStore.saveAsync();
            lastFloorWhileInDungeon = null;
        }
        wasInDungeon = inDungeonNow;
    }

    /** A disconnect flushes at once and stops all accrual (rejoining starts fresh segments). */
    private static void onDisconnect() {
        pendingDisconnect = false;
        // Reset even when nobody was partied, or the next hub party would be credited with a run it never played.
        wasInDungeon = false;
        lastFloorWhileInDungeon = null;
        if (SESSION_START.isEmpty()) return;
        long at = pendingDisconnectNs != 0L ? Math.min(pendingDisconnectNs, System.nanoTime()) : System.nanoTime();
        flushAll(at, System.currentTimeMillis());
        SESSION_START.clear();
        SESSION_NAMES.clear();
        BestFriendsStore.saveAsync();
    }
}
