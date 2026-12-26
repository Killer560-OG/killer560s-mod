package com.killer560.hub.autoclear;

import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Once Auto Clear or Auto Secret has grabbed a mob room's secret chest and none of its starred mobs is known to be alive, that
 * room counts as cleared {@link #LEAVE_TICKS} after it. If the map still does not show it cleared {@link #RETURN_TICKS} after,
 * they may come back once per room per run. With a starred mob still alive the chest changes nothing. Client thread.
 */
public final class ChestClearRule {

    private static final Logger LOGGER = ModLog.get("killer560smod-autoclear");

    /** "A few seconds" after the chest before the room counts as cleared. */
    public static final int LEAVE_TICKS = 3 * 20;
    /** Still not cleared on the map this long after the chest: it may be come back to, once (30 seconds). */
    public static final int RETURN_TICKS = 30 * 20;

    /** MOBS_ALIVE: the room's clock ran out with starred mobs left, so it stays the uncleared room the map shows. */
    private enum State { WAITING, CLEARED, RETURNED, MOBS_ALIVE }

    private static final class Entry {
        final String chest;
        final long tick;
        final long lag;
        /** The room's starred mobs in view as the chest was taken. */
        final int mobs;
        State state = State.WAITING;

        Entry(String chest, long tick, long lag, int mobs) {
            this.chest = chest;
            this.tick = tick;
            this.lag = lag;
            this.mobs = mobs;
        }
    }

    /** Room name -> its first chest grabbed under Auto Clear / Auto Secret this run. */
    private static final Map<String, Entry> rooms = new LinkedHashMap<>();
    /** Rooms whose come-back fell due and that Auto Secret has not been told about yet ({@link #drainReturns}). */
    private static final List<String> returnsDue = new ArrayList<>();
    private static Object level;
    private static int generation = Integer.MIN_VALUE;

    private ChestClearRule() {
    }

    private static void check() {
        Minecraft client = Minecraft.getInstance();
        int gen = DungeonModel.resetGeneration();
        if (client.level != level || gen != generation) {
            if (!rooms.isEmpty()) {
                LOGGER.info("[AutoClear] chest rule: new run - forgetting {} room(s)", rooms.size());
            }
            rooms.clear();
            returnsDue.clear();
            comeBacksTaken.clear();
            level = client.level;
            generation = gen;
        }
    }

    /** For the testkit: forget the run. */
    public static void reset() {
        rooms.clear();
        returnsDue.clear();
        comeBacksTaken.clear();
        level = Minecraft.getInstance().level;
        generation = DungeonModel.resetGeneration();
    }

    /**
     * A chest of his was just remembered this run ({@code RouteRunMemory.gotSecret}, once per chest). Starts the room's
     * clock when Auto Clear or Auto Secret is running and it is a mob room the map does not show cleared yet.
     */
    public static void noteChest(Vec3 pos, String what) {
        check();
        if (pos == null) {
            return;
        }
        boolean clear = ClearHooks.clearBusy.getAsBoolean();
        boolean secret = Activities.isRunning("autosecret");
        if (!clear && !secret) {
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int room = layout.roomAtWorld(pos.x, pos.z);
        String name = room < 0 ? null : layout.name(room);
        if (name == null || !AutoClearTargets.isMobRoom(layout, room)) {
            LOGGER.info("[AutoClear] chest rule: {} is not in a mob room ({}) - nothing to decide", what,
                    name == null ? "no room" : name);
            return;
        }
        if (AutoClearTargets.isClearedOnMap(layout, room)) {
            LOGGER.info("[AutoClear] chest rule: {} in {} - the map already shows the room cleared", what, name);
            return;
        }
        Entry old = rooms.get(name);
        if (old != null && old.state != State.MOBS_ALIVE) {
            LOGGER.info("[AutoClear] chest rule: {} in {} - its clock already runs from an earlier chest", what, name);
            return;
        }
        int mobs = starredIn(layout, room);
        rooms.put(name, new Entry(what, ClearExecutor.clientTick(), com.killer560.hub.util.ServerLag.mark(), mobs));
        LOGGER.info("[AutoClear] chest rule: {} grabbed in {} under {}, {} starred mob(s) in view there - the room counts as cleared"
                        + " in {} s if none is left by then (unless the map says so first); not cleared {} s after it, it may be"
                        + " come back to once", what, name, clear ? "Auto Clear" : "Auto Secret", mobs, LEAVE_TICKS / 20,
                RETURN_TICKS / 20);
    }

    /** Starred mobs alive in {@code room} that the client can see now. */
    private static int starredIn(DungeonLayout layout, int room) {
        if (!com.killer560.hub.modules.Modules.installed("mobesp")) {
            return 0;
        }
        int n = 0;
        for (net.minecraft.world.entity.Entity mob : com.killer560.hub.mobesp.MobEspFeature.starredMobs(Minecraft.getInstance())) {
            n += layout.roomAtWorld(mob.getX(), mob.getZ()) == room ? 1 : 0;
        }
        return n;
    }

    /** Starred mobs {@code e}'s room still has: those in view now, or once he has left it those its chest was taken beside. */
    private static int mobsLeft(DungeonLayout layout, int room, Entry e) {
        int seen = starredIn(layout, room);
        return seen > 0 || layout.currentRoom() == room ? seen : e.mobs;
    }

    /** A chest {@link #noteChest} was given turned out locked: its room's clock, if that chest started it, stops. */
    public static void forgetChest(String what) {
        check();
        if (rooms.values().removeIf(e -> e.chest.equals(what))) {
            LOGGER.info("[AutoClear] chest rule: {} was locked - its room's clock is dropped", what);
        }
    }

    /** {@link #clearedInItsEyes(DungeonLayout, int)} by name. */
    public static boolean clearedInItsEyes(String name) {
        DungeonLayout layout = DungeonLayout.capture();
        int room = AutoClearTargets.roomByName(layout, name);
        return room >= 0 && clearedInItsEyes(layout, room);
    }

    /**
     * Whether Auto Clear and Auto Secret treat {@code room} as cleared because of its chest (the map's own clear is not
     * asked here beyond the come-back): from {@link #LEAVE_TICKS} after the chest until {@link #RETURN_TICKS} after it.
     */
    public static boolean clearedInItsEyes(DungeonLayout layout, int room) {
        check();
        if (rooms.isEmpty() || room < 0) {
            return false;
        }
        String name = layout.name(room);
        Entry e = name == null ? null : rooms.get(name);
        if (e == null) {
            return false;
        }
        evaluate(layout, room, name, e);
        return e.state == State.CLEARED;
    }

    /**
     * Rooms whose come-back fell due since the last call (each at most once a run): Auto Secret drops them from the rooms
     * it has already sent Auto Clear to, so it may send it again. Evaluates every room first, so a come-back is not left
     * waiting for something to ask about that room.
     */
    public static List<String> drainReturns() {
        check();
        if (!rooms.isEmpty()) {
            DungeonLayout layout = DungeonLayout.capture();
            for (Map.Entry<String, Entry> me : rooms.entrySet()) {
                int room = AutoClearTargets.roomByName(layout, me.getKey());
                if (room >= 0) {
                    evaluate(layout, room, me.getKey(), me.getValue());
                }
            }
        }
        if (returnsDue.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(returnsDue);
        returnsDue.clear();
        return out;
    }

    /** Rooms {@link #comeBackNear} has handed back this run (each at most once). */
    private static final java.util.Set<String> comeBacksTaken = new java.util.HashSet<>();

    /**
     * Hands back a room this rule holds that the map does not show cleared, within one room of {@code here}, when the next
     * pick ({@code next}, -1 for none) is not it: past {@link #LEAVE_TICKS} with the next pick two or more rooms away, or
     * already due and near again. Only rooms {@code allowed} passes (null = any). Null when there is none.
     */
    public static String comeBackNear(DungeonLayout layout, int here, int next, java.util.function.IntPredicate allowed) {
        check();
        if (rooms.isEmpty() || here < 0) {
            return null;
        }
        int[] fromHere = AutoClearTargets.bfsDistances(layout, here);
        int[] fromNext = next < 0 ? null : AutoClearTargets.bfsDistances(layout, next);
        for (Map.Entry<String, Entry> me : rooms.entrySet()) {
            String name = me.getKey();
            Entry e = me.getValue();
            int room = AutoClearTargets.roomByName(layout, name);
            if (room < 0 || room == next || comeBacksTaken.contains(name) || fromHere[room] > 1
                    || (allowed != null && !allowed.test(room))) {
                continue;
            }
            evaluate(layout, room, name, e);
            if (AutoClearTargets.isClearedOnMap(layout, room)) {
                continue;
            }
            long since = ClearExecutor.clientTick() - e.tick;
            if (e.state == State.CLEARED) {
                if (fromNext != null && fromNext[room] < 2) {
                    continue;   // the next pick is next door to it: still near, it may yet clear on the map
                }
                e.state = State.RETURNED;
                returnsDue.add(name);
                comeBacksTaken.add(name);
                LOGGER.info("[AutoClear] chest rule: {} still not cleared {} s after its chest ({}) and the next pick ({}) "
                                + "leaves it behind - coming back to it now, from {} room(s) away (once this run)", name,
                        String.format(Locale.ROOT, "%.1f", since / 20.0), e.chest, next < 0 ? "none" : layout.name(next),
                        fromHere[room]);
                return name;
            }
            if (e.state == State.RETURNED) {
                comeBacksTaken.add(name);
                LOGGER.info("[AutoClear] chest rule: {} is due a come-back ({} s after its chest) and is {} room(s) away - "
                                + "going to it first, ahead of {}", name, String.format(Locale.ROOT, "%.1f", since / 20.0),
                        fromHere[room], next < 0 ? "nothing" : layout.name(next));
                return name;
            }
        }
        return null;
    }

    /**
     * Rooms this rule counts as cleared that the map does not show cleared yet: the ones a come-back may still be due for.
     * Their trip back is part of what is left (Auto Clear's time-left estimate counts it).
     */
    public static List<String> pendingUncleared(DungeonLayout layout) {
        check();
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Entry> me : rooms.entrySet()) {
            int room = AutoClearTargets.roomByName(layout, me.getKey());
            if (room >= 0 && me.getValue().state == State.CLEARED && !comeBacksTaken.contains(me.getKey())
                    && !AutoClearTargets.isClearedOnMap(layout, room)) {
                out.add(me.getKey());
            }
        }
        return out;
    }

    private static void evaluate(DungeonLayout layout, int room, String name, Entry e) {
        if (e.state == State.RETURNED || e.state == State.MOBS_ALIVE) {
            return;
        }
        long lag = com.killer560.hub.util.ServerLag.ticksSince(e.lag);
        long since = ClearExecutor.clientTick() - e.tick;
        if (since >= RETURN_TICKS + lag) {
            if (AutoClearTargets.isClearedOnMap(layout, room)
                    || com.killer560.hub.modules.Modules.installed("autoclear") && AutoClearFeature.awaitsClear(name)) {
                return;   // the map says it now, or has the time after the room's last death to say it
            }
            e.state = State.RETURNED;
            returnsDue.add(name);
            LOGGER.info("[AutoClear] chest rule: {} still not cleared {} s after its chest ({}) - it no longer counts as "
                    + "cleared; Auto Clear / Auto Secret may come back to it (once this run)", name,
                    String.format(Locale.ROOT, "%.1f", since / 20.0), e.chest);
            return;
        }
        if (e.state == State.WAITING && since >= LEAVE_TICKS + lag) {
            int mobs = AutoClearTargets.isClearedOnMap(layout, room) ? 0 : mobsLeft(layout, room, e);
            if (mobs > 0) {
                e.state = State.MOBS_ALIVE;
                LOGGER.info("[AutoClear] chest rule: {} does not count as cleared {} s after its chest ({}) - {} starred mob(s)"
                        + " still alive in it", name, String.format(Locale.ROOT, "%.1f", since / 20.0), e.chest, mobs);
                return;
            }
            e.state = State.CLEARED;
            LOGGER.info("[AutoClear] chest rule: {} counts as cleared now, {} s after its chest ({}) - map {}", name,
                    String.format(Locale.ROOT, "%.1f", since / 20.0), e.chest,
                    AutoClearTargets.isClearedOnMap(layout, room) ? "cleared" : "not cleared yet");
        }
    }

    /**
     * Makes the come-back due now: {@code name} holds the key to a shut door nobody has a key for, and it drops only at
     * the room's last starred death. Once a run.
     * @return true when the room was counted as cleared for its chest and is not any more
     */
    public static boolean returnNow(String name, String why) {
        check();
        Entry e = name == null ? null : rooms.get(name);
        if (e == null || e.state != State.CLEARED) {
            return false;
        }
        e.state = State.RETURNED;
        returnsDue.add(name);
        LOGGER.info("[AutoClear] chest rule: {} no longer counts as cleared - {}; Auto Clear / Auto Secret may come back to"
                + " it (once this run)", name, why);
        return true;
    }

    /** Whether {@code name} counted as cleared for its chest and is due its come-back: the Blood Rush leaves it for later. */
    public static boolean comeBackDue(String name) {
        Entry e = name == null ? null : rooms.get(name);
        return e != null && e.state == State.RETURNED;
    }

    /**
     * When nothing else is left, every room counted as cleared for its chest that the map does not show cleared is due its
     * come-back now (once a run).
     * @return the rooms handed back, in order; empty when none
     */
    public static List<String> releaseHeld(DungeonLayout layout) {
        check();
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Entry> me : rooms.entrySet()) {
            int room = AutoClearTargets.roomByName(layout, me.getKey());
            Entry e = me.getValue();
            if (room >= 0) {
                evaluate(layout, room, me.getKey(), e);
            }
            if (room >= 0 && e.state == State.CLEARED && !comeBacksTaken.contains(me.getKey())
                    && !AutoClearTargets.isClearedOnMap(layout, room)) {
                e.state = State.RETURNED;
                returnsDue.add(me.getKey());
                comeBacksTaken.add(me.getKey());
                out.add(me.getKey());
                LOGGER.info("[AutoClear] chest rule: {} is still not cleared on the map and nothing else is left - its "
                        + "come-back is due now, not {} s after its chest (once this run)", me.getKey(), RETURN_TICKS / 20);
            }
        }
        return out;
    }

    /** One line for the floor dump: every room the rule holds and its state. */
    public static String describe() {
        check();
        StringBuilder sb = new StringBuilder();
        long now = ClearExecutor.clientTick();
        for (Map.Entry<String, Entry> me : rooms.entrySet()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(me.getKey()).append(' ').append(me.getValue().state).append(' ')
                    .append(String.format(Locale.ROOT, "%.1fs", (now - me.getValue().tick) / 20.0));
        }
        return sb.length() == 0 ? "none" : sb.toString();
    }
}
