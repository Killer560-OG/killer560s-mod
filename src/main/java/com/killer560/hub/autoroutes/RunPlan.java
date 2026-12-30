package com.killer560.hub.autoroutes;

import com.killer560.hub.livemap.autoclear.TripPrice;

import java.util.List;

/**
 * The rooms an automation run is going to do, in order, as its planner decided them. Auto Clear, Auto Secret and
 * Dungeon Autopilot each publish their own queue when they pick and withdraw it when the run ends.
 * {@link AutoRoutesProgressHud} draws the highest-priority live one: Autopilot, Auto Secret, then Auto Clear.
 * <p>
 * Client thread only.
 */
public final class RunPlan {

    private static final double RISE = 2.0;
    private static final double FALL = 3.0;
    private static final double ROOM_AT_LEAST = 0.2;

    /** Who is running. Priority order: the first live one wins. */
    public enum Source {
        AUTOPILOT("Autopilot"), AUTO_SECRET("Auto Secret"), AUTO_CLEAR("Auto Clear");

        private final String label;

        Source(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /**
     * @param rooms rooms still to do, in the order they will be done; the first is the one under way (or next)
     * @param tags  what is done in each room ("Clear", "Secret"...) where a planner mixes kinds, else "" - same size as rooms
     * @param done  rooms (for Autopilot, actions) finished this run
     */
    public record Snapshot(Source source, List<String> rooms, List<String> tags, int done, double etaSeconds, long atMs,
                           double shownSeconds) {

        public Snapshot(Source source, List<String> rooms, List<String> tags, int done) {
            this(source, rooms, tags, done, Double.NaN, 0L, Double.NaN);
        }

        /**
         * Seconds until the whole plan is done. Counts down from what was showing at the last pick, closing on that pick's
         * estimate by a share of the time gone by, so it never leaps: a longer estimate holds the number until it is
         * reached ({@link #RISE}), a shorter one runs it down faster ({@link #FALL}). Never under one warp per room left; NaN for no estimate.
         */
        public double secondsLeft(long nowMs) {
            if (Double.isNaN(etaSeconds)) {
                return Double.NaN;
            }
            double gone = Math.max(0L, nowMs - atMs) / 1000.0;
            double from = Double.isNaN(shownSeconds) ? etaSeconds : shownSeconds;
            double closing = Math.clamp(etaSeconds - from, -FALL * gone, RISE * gone);
            return Math.max(Math.min(etaSeconds, rooms.size() * ROOM_AT_LEAST), from - gone + closing);
        }

        /** Rooms finished plus rooms left. */
        public int total() {
            return done + rooms.size();
        }

        /** Whole-run progress, 0 to 100: finished rooms over all rooms the plan holds. */
        public int percent() {
            int t = total();
            return t <= 0 ? 100 : Math.max(0, Math.min(100, Math.round(done * 100f / t)));
        }
    }

    private static final Snapshot[] LIVE = new Snapshot[Source.values().length];
    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autoroutes");

    private RunPlan() {
    }

    /** A planner picked: this is what is left, in order, and how many it has done. */
    public static void publish(Source source, List<String> rooms, int done) {
        publish(source, rooms, null, done);
    }

    /** As above, with what is done in each room ({@code tags} may be null). */
    public static void publish(Source source, List<String> rooms, List<String> tags, int done) {
        publish(source, rooms, tags, done, Double.NaN);
    }

    /** As above, with the planner's estimate of the seconds the whole plan still takes (NaN for none). */
    public static void publish(Source source, List<String> rooms, List<String> tags, int done, double etaSeconds) {
        List<String> t = new java.util.ArrayList<>(rooms.size());
        for (int i = 0; i < rooms.size(); i++) {
            t.add(tags != null && i < tags.size() && tags.get(i) != null ? tags.get(i) : "");
        }
        double eta = Double.isFinite(etaSeconds) && etaSeconds >= 0 ? etaSeconds : Double.NaN;
        Snapshot before = LIVE[source.ordinal()];
        if (before == null || before.done() != Math.max(0, done) || !before.rooms().equals(rooms)) {
            LOGGER.info("[AutoRoutes] run plan from {}: {} done, {} left {}{}", source.label(), Math.max(0, done),
                    rooms.size(), rooms, Double.isNaN(eta) ? "" : String.format(java.util.Locale.ROOT, ", eta %.0fs", eta));
        }
        long now = System.currentTimeMillis();
        LIVE[source.ordinal()] = new Snapshot(source, List.copyOf(rooms), List.copyOf(t), Math.max(0, done), eta, now,
                before == null ? Double.NaN : before.secondsLeft(now));
    }

    /** "1:23" (or "12:05", "0:07") for a count of seconds, rounded up so it never reads 0:00 while work is left. */
    public static String clock(double seconds) {
        long s = (long) Math.ceil(Math.max(0.0, seconds));
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    /** An etherwarp trip's seconds over {@code blocks} straight and {@code roomSteps} rooms (TripPrice); zero for no distance. */
    public static double tripSeconds(double blocks, int roomSteps) {
        if (blocks <= 0.0) {
            return 0.0;
        }
        return TripPrice.away(TripPrice.awayWarps(blocks), roomSteps) / 20.0;
    }

    /**
     * The seconds the shut wither doors on the way add to a plan: {@code perDoorSeconds} each, and for each door beyond
     * {@code keysHeld} a key pickup, the cheapest {@code lyingKeySeconds} first, then {@code unseenKeySeconds}.
     */
    public static double witherDoorSeconds(int doors, int keysHeld, double[] lyingKeySeconds, double perDoorSeconds,
                                           double unseenKeySeconds) {
        if (doors <= 0) {
            return 0.0;
        }
        double total = doors * perDoorSeconds;
        int pickups = doors - Math.max(0, keysHeld);
        double[] lying = lyingKeySeconds == null ? new double[0] : lyingKeySeconds.clone();
        java.util.Arrays.sort(lying);
        for (int i = 0; i < pickups; i++) {
            total += i < lying.length ? lying[i] : unseenKeySeconds;
        }
        return total;
    }

    /** The run ended (or never began): nothing of {@code source}'s is planned. */
    public static void clear(Source source) {
        if (LIVE[source.ordinal()] != null) {
            LOGGER.info("[AutoRoutes] run plan from {} withdrawn ({} done)", source.label(), LIVE[source.ordinal()].done());
        }
        LIVE[source.ordinal()] = null;
    }

    /** The live plan with the highest priority, or null while no planner is running. */
    public static Snapshot active() {
        for (Snapshot s : LIVE) {
            if (s != null) {
                return s;
            }
        }
        return null;
    }

    /** One source's plan, or null. For the testkit. */
    public static Snapshot of(Source source) {
        return LIVE[source.ordinal()];
    }
}
