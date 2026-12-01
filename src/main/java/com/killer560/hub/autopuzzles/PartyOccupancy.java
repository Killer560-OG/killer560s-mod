package com.killer560.hub.autopuzzles;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Never steal a puzzle (party-inner-loop-1129, killer560 2026-11-29: "if someone in my party is already in Waterboard, I
 * don't want to come in and have my auto Waterboard start going and mess up the puzzle ... That should not be a setting").
 * Built in, no switch, for every teammate on the map, with or without the mod: a teammate who entered a puzzle room
 * BEFORE him and is still in it holds that puzzle. While it is held its auto is handed no room (it never starts there)
 * and Auto Secret / the Autopilot leave it out. If he was there first, the teammate came to him and nothing changes, and
 * an auto already working is never stopped.
 * <p>
 * Taken over anyway: Higher and Lower Blaze, where a wrong shot never fails the puzzle and the auto is far faster than a
 * person, so taking it over can only save time. Ice Fill (killer560 2026-11-29: "leave ice fill in that instance until it
 * is the last thing left for 300. then go and steal it unless they are more than 75% done with the last section"): kept by
 * the teammate until the Autopilot finds it the last thing between the run and 300 ({@link #setIceFillLast}), then taken
 * over unless the fill's last section is more than {@link #ICE_FILL_KEEP} walked. Every other puzzle can fail, or be
 * blocked, with two players on it.
 * <p>
 * Pure bookkeeping ({@link #observe}, {@link #heldByOther}) fed once a tick by {@link AutoPuzzlesFeature}: at most four
 * players against puzzle rooms only, cleared on a world change.
 */
public final class PartyOccupancy {

    /** Out of a room this long before a fresh entry counts: a marker's jitter on the wall, or a step out and back in. */
    static final int REENTRY_TICKS = 100;
    private static final Set<String> TAKE_OVER = Set.of("higher blaze", "lower blaze");
    static final double ICE_FILL_KEEP = 0.75;
    /** Set by the Autopilot each decide: Ice Fill is the last thing left for 300. */
    private static boolean iceFillLast;
    /** How much of Ice Fill's last section is walked, -1 unknown (a field so the testkit can stand in for the room). */
    static java.util.function.DoubleSupplier iceFillWalked =
            () -> AutoIceFill.lastSectionWalked(net.minecraft.client.Minecraft.getInstance());

    /** One player in one room: name (lower case, "" is him), entered tick, last seen tick. */
    private static final class Seat {
        final String player;
        int in;
        int last;

        Seat(String player, int tick) {
            this.player = player;
            this.in = tick;
            this.last = tick;
        }
    }

    /** room (lower case) -> its seats. Lists, read by index, so the per-tick check allocates nothing. */
    private static final Map<String, java.util.ArrayList<Seat>> SEEN = new HashMap<>();
    private static int now;
    private static final Set<String> SAID = new java.util.HashSet<>();

    private PartyOccupancy() {
    }

    static void reset() {
        iceFillLast = false;
        SEEN.clear();
        SAID.clear();
    }

    /** One player seen in {@code room} this tick ({@code player} "" for him). Only puzzle rooms are passed in. */
    static void observe(String room, String player, int tick) {
        if (room == null || SEEN.size() > 16) {
            return;
        }
        now = tick;
        String rk = lower(room);
        java.util.ArrayList<Seat> in = SEEN.get(rk);
        if (in == null) {
            SEEN.put(rk, in = new java.util.ArrayList<>(4));   // once per room per run
        }
        String pk = lower(player);
        Seat t = seat(in, pk);
        if (t == null) {
            if (in.size() < 8) {
                in.add(new Seat(pk, tick));   // once per player per room
            }
            return;
        }
        if (tick - t.last > REENTRY_TICKS) {
            t.in = tick;
        }
        t.last = tick;
    }

    private static Seat seat(java.util.ArrayList<Seat> in, String player) {
        for (int i = 0; i < in.size(); i++) {
            if (in.get(i).player.equals(player)) {
                return in.get(i);
            }
        }
        return null;
    }

    /** Lower-case keys, cached so the per-tick sighting allocates nothing (room and player names; bounded). */
    private static final Map<String, String> LOWER = new HashMap<>();

    private static String lower(String s) {
        String l = LOWER.get(s);
        if (l == null) {
            l = s.toLowerCase(Locale.ROOT);
            if (LOWER.size() < 64) {
                LOWER.put(s, l);
            }
        }
        return l;
    }

    /** Sets the clock without a sighting (a tick with nobody in a puzzle room). */
    static void clock(int tick) {
        now = tick;
    }

    public static void setIceFillLast(boolean v) {
        iceFillLast = v;
    }

    public static boolean iceFillLast() {
        return iceFillLast;
    }

    /** @return the teammate who holds {@code room} against him, or null */
    public static String heldByOther(String room) {
        String who = firstIn(room);
        if (who != null && "ice fill".equalsIgnoreCase(room) && iceFillLast
                && iceFillWalked.getAsDouble() <= ICE_FILL_KEEP) {
            return null;   // the last thing left for 300, and their last section not past 75%: taken over
        }
        return who;
    }

    /** @return the teammate who was in {@code room} before him and still is (no take-over rule applied), or null */
    public static String firstIn(String room) {
        if (room == null) {
            return null;
        }
        String key = lower(room);
        java.util.ArrayList<Seat> in = SEEN.get(key);
        if (in == null || TAKE_OVER.contains(key)) {
            return null;
        }
        Seat me = seat(in, "");
        int mine = me != null && me.last >= now - 1 ? me.in : Integer.MAX_VALUE;
        String holder = null;
        int first = Integer.MAX_VALUE;
        for (int i = 0; i < in.size(); i++) {
            Seat t = in.get(i);
            if (t.player.isEmpty() || t.last < now - 1) {
                continue;   // him, or not in it now
            }
            if (t.in < mine && (t.in < first || t.in == first && t.player.compareTo(holder) < 0)) {
                holder = t.player;
                first = t.in;
            }
        }
        return holder;
    }

    /** {@link #heldByOther}, logging the first tick of each hold (the testkit reads it). */
    static boolean holds(String room, org.slf4j.Logger log) {
        String who = heldByOther(room);
        if (who == null) {
            SAID.remove(room);
            return false;
        }
        if (SAID.add(room)) {
            log.info("[AutoPuzzles] {}: {} was in it first - its auto is not started (no stealing a puzzle)", room, who);
        }
        return true;
    }
}
